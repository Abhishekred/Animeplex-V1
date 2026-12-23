package com.spyou.watch_app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Optional pinned model; model download never contains any user text. */
internal object YukiTinyVocaNative {
    const val SIZE = 11141472L
    private const val HASH = "649259b3bc566e978c7b37c4cb3ce5744b2dadfb9dbeaa61697096250e3fda39"
    private const val URL_MODEL = "https://animeplex-voice-models.ttest.workers.dev/v1.0.0/tts_hi_q8_0.gguf"
    val available: Boolean by lazy { runCatching { System.loadLibrary("yuki_tiny_voca"); true }.getOrDefault(false) }
    val executor = Executors.newSingleThreadExecutor()
    private val downloads = Executors.newSingleThreadExecutor()
    val seed = AtomicLong()
    val threads: Int get() = Runtime.getRuntime().availableProcessors().coerceIn(1,4)
    val styles = linkedMapOf("Conversational" to "conv", "Neutral" to "neutral", "Happy" to "happy", "Sad" to "sad", "Angry" to "anger", "Afraid" to "fear", "Surprised" to "surprise", "Disgusted" to "disgust")
    fun style(mood: String): String = when(mood) {
        "happy", "excited", "laugh", "dance" -> "happy"
        "sad", "cry" -> "sad"
        "angry" -> "anger"
        "scared" -> "fear"
        "surprised", "confused" -> "surprise"
        "disgusted" -> "disgust"
        "neutral", "thinking" -> "neutral"
        else -> "conv"
    }
    fun file(context: Context) = File(context.filesDir, "yuki-tiny-$HASH.gguf")
    private fun partialFile(context: Context) = File(context.filesDir, "yuki-tiny-$HASH.part")
    fun partialBytes(context: Context): Long = partialFile(context).length().coerceIn(0L, SIZE)
    fun installed(context: Context) = file(context).let { it.isFile && it.length()==SIZE }
    external fun nativeWarm(path: String, threads: Int): Boolean
    external fun nativeRender(path: String, threads: Int, text: ByteArray, style: String, seed: Long, speed: Float): ByteArray?
    fun warm(context: Context) {
        if (available && installed(context)) {
            val path=file(context).absolutePath
            executor.execute { runCatching { nativeWarm(path,threads) } }
        }
    }
    fun download(context: Context, active: ()->Boolean, progress: (Int)->Unit, done: (Boolean)->Unit) {
        val app=context.applicationContext
        downloads.execute {
            if(installed(app)){done(true);return@execute}
            val tmp=partialFile(app)
            var conn:HttpURLConnection?=null
            val ok=runCatching {
                check(available && active())
                if(tmp.length()>SIZE)check(tmp.delete())
                var count=tmp.length()
                if(count<SIZE) {
                    val c=(URL(URL_MODEL).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects=false;connectTimeout=15000;readTimeout=30000
                        setRequestProperty("Accept-Encoding","identity")
                        if(count>0)setRequestProperty("Range","bytes=$count-")
                    }
                    conn=c
                    when(c.responseCode) {
                        206 -> {
                            check(count>0 && c.getHeaderField("Content-Range")=="bytes $count-${SIZE-1}/$SIZE")
                            check(c.getHeaderField("Content-Length")?.toLongOrNull()==SIZE-count)
                        }
                        200 -> {
                            check(c.getHeaderField("Content-Length")?.toLongOrNull()==SIZE)
                            // A server may ignore Range. Only a validated full response can reset the checkpoint.
                            count=0L
                        }
                        else -> error("Voice pack unavailable")
                    }
                    var previous=(count*100/SIZE).toInt();progress(previous)
                    c.inputStream.use { input -> FileOutputStream(tmp,count>0).use { out ->
                        val bytes=ByteArray(64*1024)
                        try {
                            while(true) {
                                check(active());val n=input.read(bytes);if(n<0)break
                                check(count+n<=SIZE);out.write(bytes,0,n);count+=n
                                val pct=(count*100/SIZE).toInt();if(pct!=previous){previous=pct;progress(pct)}
                            }
                        } finally {out.flush();out.fd.sync()}
                    } }
                }
                check(active() && count==SIZE && tmp.length()==SIZE)
                val digest=MessageDigest.getInstance("SHA-256")
                tmp.inputStream().use { input ->
                    val bytes=ByteArray(64*1024)
                    while(true){check(active());val n=input.read(bytes);if(n<0)break;digest.update(bytes,0,n)}
                }
                val hash=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
                if(hash!=HASH){tmp.delete();error("Checksum mismatch")}
                check(active() && tmp.renameTo(file(app)))
                true
            }.getOrDefault(false)
            conn?.disconnect();done(ok)
        }
    }
}
