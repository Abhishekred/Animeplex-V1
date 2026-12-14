package com.spyou.watch_app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.ArrayDeque

/** Local, phrase-pipelined model speech. Native playback begins as soon as the first phrase is ready. */
internal class YukiHimaSpeech(private val context: Context) {
    private val ui = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var acquired = false
    private var ready = false
    private var warmRequested = false
    private var nativeDisabled = false
    private var exporting = false
    private var nativeWarmed = false
    private val installer = YukiHimaNative.Installer(context)
    private var sequence = 0L
    private var request: Request? = null
    private var player: MediaPlayer? = null
    private var audioFile: File? = null
    private val timeout = Runnable { fail("Voice model timed out") }
    private var closed = false
    private data class Request(val id: String, val text: String, val voice: String,
        val start: () -> Unit, val done: () -> Unit, val failure: (String) -> Unit,
        var audio: ByteArrayOutputStream = ByteArrayOutputStream(), var dispatched: Boolean = false,
        val parts: ArrayDeque<ByteArray> = ArrayDeque(), var finalReceived: Boolean = false,
        var started: Boolean = false, var bytes: Int = 0,
        @Volatile var cancelled: Boolean = false, var native: Boolean = false,
        val startedAt: Long = SystemClock.elapsedRealtime())

    inner class Bridge {
        @JavascriptInterface fun packBegin(size: Long): Boolean = installer.begin(size)
        @JavascriptInterface fun packChunk(data: String): Boolean = installer.chunk(data)
        @JavascriptInterface fun packFinish(): Boolean {
            val ok=installer.finish()
            ui.post { if(!closed) { exporting=false; if(ok) { destroyWeb(); if(request!=null)dispatch() else warm() } else nativeUnavailable() } }
            return ok
        }
        @JavascriptInterface fun packError(message: String) {
            installer.abort()
            ui.post { if(!closed && exporting) { android.util.Log.w("YukiVoice",message.take(120)); exporting=false; nativeUnavailable() } }
        }
        @JavascriptInterface fun ready() { ui.post { if (!closed) { ready = true; dispatch(); dispatchWarm() } } }
        @JavascriptInterface fun chunk(id: String, data: String) {
            if (data.length > 45000) return
            ui.post {
                val r = request?.takeIf { it.id == id && !it.finalReceived } ?: return@post
                try {
                    val bytes = Base64.decode(data, Base64.NO_WRAP)
                    if (r.bytes + bytes.size > 12 * 1024 * 1024) fail("Voice reply too long")
                    else { r.bytes += bytes.size; r.audio.write(bytes) }
                } catch (_: Exception) { fail("Invalid voice audio") }
            }
        }
        @JavascriptInterface fun partReady(id: String, last: Boolean) {
            ui.post {
                val r = request?.takeIf { it.id == id && !it.finalReceived } ?: return@post
                val bytes = r.audio.toByteArray()
                r.audio = ByteArrayOutputStream()
                if (bytes.size < 46 || String(bytes,0,4,Charsets.US_ASCII) != "RIFF") { fail("No valid voice audio"); return@post }
                r.parts.addLast(bytes); r.finalReceived = last
                refreshTimeout()
                playNext()
            }
        }
        @JavascriptInterface fun error(id: String, message: String) {
            ui.post { if (request?.id == id) fail(message.take(140)) }
        }
    }
    private fun refreshTimeout() { ui.removeCallbacks(timeout); ui.postDelayed(timeout, 180000) }
    fun warm() {
        if (closed || request != null) return
        warmRequested = true
        if (canNative() && YukiHimaNative.installed(context)) { warmNative(); return }
        try { ensureWeb(); dispatchWarm() }
        catch (_: Exception) { destroyWeb() }
    }
    private fun ensureWeb() {
        if (web != null) return
        YukiHimaHost.acquire(context); acquired = true
        val view = WebView(context)
        web = view
        YukiHimaHost.configure(view, "/auto.html", offlineOnly = true, failed = { fail("Voice renderer stopped"); destroyWeb() })
        view.addJavascriptInterface(Bridge(), "YukiAudio")
        view.loadUrl(YukiHimaHost.ORIGIN + "/auto.html")
    }
    private fun dispatchWarm() {
        if (!ready || !warmRequested || request != null) return
        warmRequested = false
        if(canNative()) { if(YukiHimaNative.installed(context)) warmNative() else exportPack(); return }
        web?.evaluateJavascript("window.warmLocal()", null)
    }
    fun speak(text: String, voice: String, start: () -> Unit, done: () -> Unit, failure: (String) -> Unit) {
        cancel()
        if (closed) { failure("Voice engine closed"); return }
        warmRequested = false
        request = Request((++sequence).toString(), text, voice, start, done, failure)
        refreshTimeout()
        try { if(!canNative() || !YukiHimaNative.installed(context))ensureWeb(); dispatch() }
        catch (_: Exception) { fail("Voice runtime unavailable"); destroyWeb() }
    }
    private fun dispatch() {
        val r = request ?: return
        if (r.dispatched) return
        if(canNative()) {
            if(YukiHimaNative.installed(context)) { dispatchNative(r); return }
            if(ready)exportPack();return
        }
        if(!ready)return
        r.dispatched = true
        val args = JSONObject().put("id",r.id).put("text",r.text).put("voice",r.voice).toString()
        web?.evaluateJavascript("window.speakLocal($args)", null)
    }
    private fun canNative(): Boolean = !nativeDisabled && YukiHimaNative.available
    private fun exportPack() {
        if(exporting || !ready)return
        exporting=true
        web?.evaluateJavascript("window.exportNativePack()",null)
    }
    private fun nativeUnavailable() {
        nativeDisabled=true; exporting=false
        installer.abort()
        try {
            ensureWeb()
            if(request!=null)dispatch() else { warmRequested=true; dispatchWarm() }
        }catch(_:Exception){fail("Voice runtime unavailable");destroyWeb()}
    }
    private fun warmNative() {
        if(nativeWarmed)return
        nativeWarmed=true;warmRequested=false
        val path=YukiHimaNative.file(context).absolutePath
        YukiHimaNative.executor.execute {
            val ok=runCatching { YukiHimaNative.nativeWarm(path,YukiHimaNative.threads) }.getOrDefault(false)
            if(!ok)ui.post{if(!closed && request==null)nativeUnavailable()}
        }
    }
    private fun dispatchNative(r:Request) {
        r.dispatched=true;r.native=true
        val phrases=YukiHimaNative.split(r.text)
        if(phrases.isEmpty()){fail("Empty speech");return}
        val path=YukiHimaNative.file(context).absolutePath
        YukiHimaNative.executor.execute {
            for((index,phrase) in phrases.withIndex()){
                if(r.cancelled)return@execute
                val count=phrase.codePointCount(0,phrase.length)
                val frames=kotlin.math.ceil((0.184*count+1.0)*12.5).toInt()
                val bytes=runCatching{
                    YukiHimaNative.nativeRender(path,YukiHimaNative.threads,phrase.toByteArray(Charsets.UTF_8),r.voice,
                        YukiHimaNative.sequence.incrementAndGet(),frames)
                }.getOrNull()
                if(r.cancelled)return@execute
                if(bytes==null || bytes.size<46) {
                    ui.post {
                        if(request!==r)return@post
                        // Only retry before any phrase was produced; avoid repeating speech.
                        if(index==0){r.dispatched=false;r.native=false;nativeUnavailable()}
                        else fail("Native voice generation failed")
                    }
                    return@execute
                }
                val last=index==phrases.lastIndex
                ui.post {
                    if(request!==r || r.cancelled)return@post
                    r.parts.addLast(bytes);r.finalReceived=last
                    refreshTimeout();playNext()
                }
            }
        }
    }
    private fun playNext() {
        val r = request ?: return
        if (player != null) return
        val bytes = r.parts.pollFirst()
        if (bytes == null) {
            if (r.finalReceived) { request = null; ui.removeCallbacks(timeout); r.done() }
            return
        }
        try {
            val file = File.createTempFile("yuki-hima-", ".wav", context.cacheDir)
            audioFile = file; file.writeBytes(bytes)
            val p = MediaPlayer()
            player = p
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(file.absolutePath)
            p.setOnPreparedListener {
                if (request !== r || player !== p) return@setOnPreparedListener
                try {
                    p.start()
                    if (!r.started) {
                        r.started = true
                        android.util.Log.i("YukiVoice", (if(r.native) "native" else "wasm") + " first audio ms=" + (SystemClock.elapsedRealtime() - r.startedAt))
                        r.start()
                    }
                } catch (_: Exception) { fail("Voice playback failed") }
            }
            p.setOnCompletionListener {
                if (request === r && player === p) { releaseAudio(); refreshTimeout(); playNext() }
            }
            p.setOnErrorListener { _,_,_ -> if (request === r && player === p) fail("Voice playback failed"); true }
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
        old?.cancelled=true
        request = null; ui.removeCallbacks(timeout); releaseAudio()
        if (old != null && !old.native && ready) web?.evaluateJavascript("window.cancelLocal()", null)
    }
    private fun destroyWeb() {
        ready = false; warmRequested = false
        web?.let { runCatching { it.destroy() } }; web = null
        if (acquired) { acquired = false; YukiHimaHost.release() }
    }
    fun close() { closed = true; cancel(); installer.abort(); destroyWeb() }
}
