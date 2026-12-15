package com.spyou.watch_app

import android.content.Context
import android.util.Base64
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Native acceleration for the same pinned Hima pack; never downloads from the network. */
internal object YukiHimaNative {
    const val SIZE = 123750407L
    private const val HASH = "8272d24c6e504fbb9f08a8cd6452234b50bd613183c2e5aaf5fc8e7a84c67ecd"
    val available: Boolean by lazy { runCatching { System.loadLibrary("yuki_hima_native"); true }.getOrDefault(false) }
    val executor = Executors.newSingleThreadExecutor()
    val sequence = AtomicLong()
    val threads: Int get() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    fun file(context: Context): File = File(context.filesDir, "yuki-hima-$HASH.bin")
    fun installed(context: Context): Boolean = file(context).let { it.isFile && it.length() == SIZE }
    external fun nativeWarm(path: String, threads: Int): Boolean
    interface PcmSink {
        fun isActive(): Boolean
        fun onPcm(samples: ShortArray): Boolean
    }
    external fun nativeStream(path: String, threads: Int, text: ByteArray, voice: String, seed: Long, maxFrames: Int, sink: PcmSink): Boolean
    external fun nativeRender(path: String, threads: Int, text: ByteArray, voice: String, seed: Long, maxFrames: Int): ByteArray?

    fun split(text: String): List<String> {
        val words = Regex("\\S+\\s*").findAll(text.trim()).map { it.value }
        val out = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() { if(current.isNotBlank()) out.add(current.toString().trim()); current.setLength(0) }
        for(word in words) {
            val limit = if(out.isEmpty()) 42 else 100
            if(current.isNotBlank() && current.length+word.trim().length>limit) flush()
            current.append(word)
            if(current.trim().length>=12 && current.trim().last() in "।.!?…") flush()
        }
        flush()
        return out
    }
    /** Bridge receives only a locally read, pinned pack; verifies again before committing. */
    class Installer(private val context: Context) {
        private var output: FileOutputStream? = null
        private var temporary: File? = null
        private var digest: MessageDigest? = null
        private var written = 0L
        @Synchronized fun begin(size: Long): Boolean {
            abort()
            if(size != SIZE) return false
            return try {
                temporary = File.createTempFile("yuki-native-", ".part", context.filesDir)
                output = FileOutputStream(temporary!!)
                digest = MessageDigest.getInstance("SHA-256"); written=0L; true
            } catch(_: Exception) { abort(); false }
        }
        @Synchronized fun chunk(base64: String): Boolean {
            if(output==null || base64.length>350000) return false
            return try {
                val b=Base64.decode(base64,Base64.NO_WRAP)
                if(written+b.size>SIZE) { abort(); false }
                else { output!!.write(b); digest!!.update(b); written+=b.size; true }
            }catch(_: Exception){abort();false}
        }
        @Synchronized fun finish(): Boolean {
            val tmp=temporary ?: return false
            return try {
                output?.flush(); output?.fd?.sync(); output?.close(); output=null
                val sum=digest?.digest()?.joinToString(""){"%02x".format(it.toInt() and 255)}
                val ok=written==SIZE && sum==HASH && tmp.renameTo(file(context))
                if(!ok)tmp.delete()
                temporary=null; digest=null; written=0L; ok
            }catch(_:Exception){abort();false}
        }
        @Synchronized fun abort() {
            runCatching { output?.close() }; output=null
            temporary?.delete(); temporary=null; digest=null; written=0L
        }
    }
}
