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
    private const val URL_MODEL = "https://huggingface.co/RL10x/tiny-voca-hindi/resolve/e8acd1f7bd063c898f7c4bd9f6f939f256a22597/tts_hi_q8_0.gguf"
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
            var tmp:File?=null
            var conn:HttpURLConnection?=null
            val ok=runCatching {
                check(available && active())
                tmp=File.createTempFile("yuki-tiny-", ".part", app.filesDir)
                val digest=MessageDigest.getInstance("SHA-256")
                // Follow only HTTPS redirects; the final bytes must match the pinned hash.
                var url=URL(URL_MODEL)
                repeat(6) {
                    if(conn==null) {
                        check(url.protocol=="https" && active())
                        val c=url.openConnection() as HttpURLConnection
                        c.instanceFollowRedirects=false;c.connectTimeout=15000;c.readTimeout=30000
                        if(c.responseCode in 300..399) {
                            val target=c.getHeaderField("Location");c.disconnect();url=URL(url,requireNotNull(target))
                        } else { conn=c }
                    }
                }
                val c=checkNotNull(conn);check(c.responseCode==200)
                var count=0L;var previous=-1
                c.inputStream.use { input -> FileOutputStream(checkNotNull(tmp)).use { out ->
                    val bytes=ByteArray(64*1024)
                    while(true) {
                        check(active());val n=input.read(bytes);if(n<0)break
                        count+=n;check(count<=SIZE);digest.update(bytes,0,n);out.write(bytes,0,n)
                        val pct=(count*100/SIZE).toInt();if(pct!=previous){previous=pct;progress(pct)}
                    }
                    out.flush();out.fd.sync()
                } }
                val hash=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
                check(active() && count==SIZE && hash==HASH)
                check(checkNotNull(tmp).renameTo(file(app)))
                true
            }.getOrDefault(false)
            conn?.disconnect();tmp?.delete();done(ok)
        }
    }
}
