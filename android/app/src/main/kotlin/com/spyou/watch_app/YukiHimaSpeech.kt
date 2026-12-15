package com.spyou.watch_app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.AudioTrack
import android.media.AudioFormat
import android.os.Build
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
        @Volatile var streamTrack: AudioTrack? = null,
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
            var track: AudioTrack?=null
            var written=0L
            var started=false
            var ok=false
            try {
                if(r.cancelled)return@execute
                val min=AudioTrack.getMinBufferSize(24000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
                require(min>0)
                val t=AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(min,7680*2))
                    .build()
                track=t; r.streamTrack=t
                require(t.state==AudioTrack.STATE_INITIALIZED)
                if(Build.VERSION.SDK_INT>=31)runCatching { t.setStartThresholdInFrames(minOf(t.bufferSizeInFrames,1920)) }
                val sink=object:YukiHimaNative.PcmSink {
                    override fun isActive()= !r.cancelled
                    override fun onPcm(samples:ShortArray):Boolean {
                        if(r.cancelled || samples.isEmpty())return false
                        if(!started) {
                            t.play();started=true
                        }
                        var offset=0
                        var deadline=SystemClock.elapsedRealtime()+10000
                        while(offset<samples.size && !r.cancelled) {
                            val n=t.write(samples,offset,samples.size-offset,AudioTrack.WRITE_NON_BLOCKING)
                            if(n<0)return false
                            if(n==0) {
                                if(SystemClock.elapsedRealtime()>deadline)return false
                                Thread.sleep(5)
                            }else {
                                offset+=n;written+=n
                                deadline=SystemClock.elapsedRealtime()+10000
                                if(written==n.toLong())ui.post {
                                    if(request===r&&!r.cancelled) {
                                        r.started=true
                                        android.util.Log.i("YukiVoice","native PCM first audio queued ms="+(SystemClock.elapsedRealtime()-r.startedAt))
                                        refreshTimeout();r.start()
                                    }
                                }
                            }
                        }
                        ui.post { if(request===r&&!r.cancelled)refreshTimeout() }
                        return offset==samples.size && !r.cancelled
                    }
                }
                ok=true
                for(phrase in phrases) {
                    if(r.cancelled){ok=false;break}
                    val count=phrase.codePointCount(0,phrase.length)
                    val frames=kotlin.math.ceil((0.184*count+1.0)*12.5).toInt()
                    if(!YukiHimaNative.nativeStream(path,YukiHimaNative.threads,phrase.toByteArray(Charsets.UTF_8),r.voice,
                        YukiHimaNative.sequence.incrementAndGet(),frames,sink)){ok=false;break}
                }
                // Drain hardware buffer before declaring the reply finished.
                if(ok&&written>0&&!r.cancelled) {
                    val deadline=SystemClock.elapsedRealtime()+10000
                    while(!r.cancelled && (t.playbackHeadPosition.toLong() and 0xffffffffL)<written) {
                        if(SystemClock.elapsedRealtime()>deadline){ok=false;break}
                        Thread.sleep(10)
                    }
                    android.util.Log.i("YukiVoice","native PCM underruns="+t.underrunCount)
                }
            }catch(_:Exception){ok=false}
            finally {
                r.streamTrack=null
                track?.let { t -> runCatching{t.pause()};runCatching{t.flush()};runCatching{t.release()} }
            }
            ui.post {
                if(request!==r||r.cancelled)return@post
                if(ok&&written>0) {
                    request=null;ui.removeCallbacks(timeout);r.done()
                }else if(written==0L) {
                    r.dispatched=false;r.native=false;nativeUnavailable()
                }else fail("Native streaming interrupted")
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
        old?.streamTrack?.let { t -> runCatching { t.pause() }; runCatching { t.flush() } }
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
