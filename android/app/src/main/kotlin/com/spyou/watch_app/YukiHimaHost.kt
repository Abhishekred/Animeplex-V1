package com.spyou.watch_app

import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import fi.iki.elonen.NanoHTTPD

/** Shared loopback origin preserves the lab's already downloaded IndexedDB pack. Main thread only. */
internal object YukiHimaHost {
    const val PORT = 18792
    const val ORIGIN = "http://127.0.0.1:18792"
    private var server: NanoHTTPD? = null
    private var users = 0
    private val files = mapOf(
        "/" to ("index.html" to "text/html; charset=utf-8"),
        "/index.html" to ("index.html" to "text/html; charset=utf-8"),
        "/lab.js" to ("lab.js" to "application/javascript"),
        "/auto.html" to ("auto.html" to "text/html; charset=utf-8"),
        "/auto.js" to ("auto.js" to "application/javascript"),
        "/worker.js" to ("worker.js" to "application/javascript"),
        "/hima.js" to ("hima.js" to "application/javascript"),
        "/hima.wasm" to ("hima.wasm" to "application/wasm"),
        "/models/manifest.json" to ("models/manifest.json" to "application/json")
    )
    fun acquire(context: Context) {
        if (server != null) { users++; return }
        val app = context.applicationContext
        check(YukiRuntimePacks.available(app,"hima")){"Anaya runtime not downloaded"}
        val local = object : NanoHTTPD("127.0.0.1", PORT) {
            override fun serve(session: IHTTPSession): Response {
                if (session.method != Method.GET || session.headers["host"] != "127.0.0.1:$PORT")
                    return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Forbidden")
                val item = files[session.uri] ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
                return try {
                    val data=if(item.first in setOf("hima.js","hima.wasm","worker.js")) YukiRuntimePacks.open(app,"hima",item.first)
                    else app.assets.open("yuki_hima/" + item.first)
                    newChunkedResponse(Response.Status.OK, item.second, data).apply {
                        addHeader("Cache-Control", "no-store")
                        addHeader("Cross-Origin-Opener-Policy", "same-origin")
                        addHeader("Cross-Origin-Embedder-Policy", "require-corp")
                        addHeader("Cross-Origin-Resource-Policy", "same-origin")
                        addHeader("X-Content-Type-Options", "nosniff")
                        addHeader("Referrer-Policy", "no-referrer")
                        val connect = if (session.uri == "/auto.html") "'self'" else "'self' https://animeplex-voice-models.ttest.workers.dev"
                        addHeader("Content-Security-Policy", "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self' blob:; style-src 'self' 'unsafe-inline'; connect-src $connect; media-src 'self' blob:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'")
                    }
                } catch (_: Exception) { newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found") }
            }
        }
        try { local.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true) }
        catch (e: Exception) { local.stop(); throw e }
        server = local; users = 1
    }
    fun release() {
        if (users > 0) users--
        if (users == 0) { server?.stop(); server = null }
    }
    fun configure(view: WebView, page: String, offlineOnly: Boolean = false, failed: (() -> Unit)? = null) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean =
                !r.isForMainFrame || r.url.toString() != ORIGIN + page
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val u = r.url
                if (offlineOnly && (u.scheme != "http" || u.host != "127.0.0.1" || u.port != PORT))
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                return null
            }
            override fun onRenderProcessGone(v: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                failed?.invoke()
                return failed != null
            }
        }
    }
}
internal object YukiHimaChoice {
    val voices = linkedMapOf("Aarohi" to "Meera", "Ira" to "Sneha", "Kavya" to "Nandini", "Meera" to "Meera", "Sneha" to "Sneha")
    const val PHONE = "Phone TTS"
    const val TINY = "Tiny Voca Hindi"
    fun get(context: Context, profile: String): String =
        context.getSharedPreferences("yuki", Context.MODE_PRIVATE).getString("himaVoice/" + profile, "Aarohi")?.takeIf { it == PHONE || it == TINY || it in voices || YukiExtraVoicePacks.byChoice(it)!=null } ?: "Aarohi"
    fun set(context: Context, profile: String, voice: String) {
        if (voice == PHONE || voice == TINY || voice in voices || YukiExtraVoicePacks.byChoice(voice)!=null)
            context.getSharedPreferences("yuki", Context.MODE_PRIVATE).edit().putString("himaVoice/" + profile, voice).apply()
    }
}
