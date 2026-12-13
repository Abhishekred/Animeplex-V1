package com.spyou.watch_app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** Local model generation on a trusted loopback WebView, native audio playback. Main thread only. */
internal class YukiHimaSpeech(private val context: Context) {
    private val ui = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var acquired = false
    private var ready = false
    private var sequence = 0L
    private var request: Request? = null
    private var player: MediaPlayer? = null
    private var audioFile: File? = null
    private val timeout = Runnable { fail("Voice model timed out") }
    private var closed = false
    private data class Request(val id: String, val text: String, val voice: String,
        val start: () -> Unit, val done: () -> Unit, val failure: (String) -> Unit,
        val audio: ByteArrayOutputStream = ByteArrayOutputStream(), var dispatched: Boolean = false)

    private inner class Bridge {
        @JavascriptInterface fun ready() { ui.post { if (!closed) { ready = true; dispatch() } } }
        @JavascriptInterface fun chunk(id: String, data: String) {
            if (data.length > 45000) return
            ui.post {
                val r = request?.takeIf { it.id == id } ?: return@post
                try {
                    val bytes = Base64.decode(data, Base64.NO_WRAP)
                    if (r.audio.size() + bytes.size > 12 * 1024 * 1024) fail("Voice reply too long")
                    else r.audio.write(bytes)
                } catch (_: Exception) { fail("Invalid voice audio") }
            }
        }
        @JavascriptInterface fun complete(id: String) { ui.post { if (request?.id == id) play() } }
        @JavascriptInterface fun error(id: String, message: String) {
            ui.post { if (request?.id == id) fail(message.take(140)) }
        }
    }
    fun speak(text: String, voice: String, start: () -> Unit, done: () -> Unit, failure: (String) -> Unit) {
        cancel()
        if (closed) { failure("Voice engine closed"); return }
        request = Request((++sequence).toString(), text, voice, start, done, failure)
        ui.postDelayed(timeout, 180000)
        try {
            if (web == null) {
                YukiHimaHost.acquire(context); acquired = true
                val view = WebView(context)
                web = view
                YukiHimaHost.configure(view, "/auto.html", offlineOnly = true, failed = { fail("Voice renderer stopped"); destroyWeb() })
                view.addJavascriptInterface(Bridge(), "YukiAudio")
                view.loadUrl(YukiHimaHost.ORIGIN + "/auto.html")
            } else dispatch()
        } catch (_: Exception) { fail("Voice runtime unavailable"); destroyWeb() }
    }
    private fun dispatch() {
        val r = request ?: return
        if (!ready || r.dispatched) return
        r.dispatched = true
        val args = JSONObject().put("id",r.id).put("text",r.text).put("voice",r.voice).toString()
        web?.evaluateJavascript("window.speakLocal($args)", null)
    }
    private fun play() {
        val r = request ?: return
        val bytes = r.audio.toByteArray()
        if (bytes.size < 46 || String(bytes,0,4,Charsets.US_ASCII) != "RIFF") { fail("No valid voice audio"); return }
        try {
            val file = File.createTempFile("yuki-hima-", ".wav", context.cacheDir)
            audioFile = file; file.writeBytes(bytes)
            val p = MediaPlayer()
            player = p
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(file.absolutePath)
            p.setOnPreparedListener {
                if (request !== r || player !== p) return@setOnPreparedListener
                try { p.start(); r.start() } catch (_: Exception) { fail("Voice playback failed") }
            }
            p.setOnCompletionListener {
                if (request === r) { request = null; ui.removeCallbacks(timeout); releaseAudio(); r.done() }
            }
            p.setOnErrorListener { _,_,_ -> if (request === r) fail("Voice playback failed"); true }
            p.prepareAsync()
        } catch (_: Exception) { fail("Voice playback unavailable") }
    }
    private fun releaseAudio() {
        player?.let { runCatching { it.release() } }; player = null
        audioFile?.delete(); audioFile = null
    }
    private fun fail(message: String) {
        val r = request ?: return
        cancel()
        r.failure(message)
    }
    fun cancel() {
        val old = request
        request = null; ui.removeCallbacks(timeout); releaseAudio()
        if (old != null && ready) web?.evaluateJavascript("window.cancelLocal()", null)
    }
    private fun destroyWeb() {
        ready = false; web?.let { runCatching { it.destroy() } }; web = null
        if (acquired) { acquired = false; YukiHimaHost.release() }
    }
    fun close() { closed = true; cancel(); destroyWeb() }
}
