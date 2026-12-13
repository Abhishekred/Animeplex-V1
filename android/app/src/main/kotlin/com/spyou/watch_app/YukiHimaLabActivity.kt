package com.spyou.watch_app

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebChromeClient
import android.widget.TextView
import fi.iki.elonen.NanoHTTPD

/** Isolated local preview; does not replace the assistant's existing speech engine. */
class YukiHimaLabActivity : Activity() {
    private var server: NanoHTTPD? = null
    private var browser: WebView? = null
    private val port = 18792
    private val origin = "http://127.0.0.1:$port"
    private val assetNames = mapOf(
        "/" to ("index.html" to "text/html; charset=utf-8"),
        "/index.html" to ("index.html" to "text/html; charset=utf-8"),
        "/lab.js" to ("lab.js" to "application/javascript"),
        "/worker.js" to ("worker.js" to "application/javascript"),
        "/hima.js" to ("hima.js" to "application/javascript"),
        "/hima.wasm" to ("hima.wasm" to "application/wasm"),
        "/models/manifest.json" to ("models/manifest.json" to "application/json")
    )
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            assets.open("yuki_hima/hima.wasm").close()
            val local = object : NanoHTTPD("127.0.0.1", port) {
                override fun serve(session: IHTTPSession): Response {
                    if (session.method != Method.GET || session.headers["host"] != "127.0.0.1:$port")
                        return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Forbidden")
                    val item = assetNames[session.uri]
                        ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
                    return try {
                        newChunkedResponse(Response.Status.OK, item.second, assets.open("yuki_hima/" + item.first)).apply {
                            addHeader("Cross-Origin-Opener-Policy", "same-origin")
                            addHeader("Cross-Origin-Embedder-Policy", "require-corp")
                            addHeader("Cross-Origin-Resource-Policy", "same-origin")
                            addHeader("X-Content-Type-Options", "nosniff")
                            addHeader("Referrer-Policy", "no-referrer")
                            addHeader("Content-Security-Policy", "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self' blob:; style-src 'self' 'unsafe-inline'; connect-src 'self' https://huggingface.co https://*.huggingface.co https://*.hf.co; media-src 'self' blob:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'")
                        }
                    } catch (_: Exception) {
                        newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Asset not found")
                    }
                }
            }
            server = local
            local.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
            browser = WebView(this).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mediaPlaybackRequiresUserGesture = true
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.isForMainFrame && request.url.toString() != "$origin/"
                }
                setContentView(this)
                loadUrl("$origin/")
            }
        } catch (_: Exception) {
            server?.stop(); server = null
            setContentView(TextView(this).apply { text = "Offline Voice Lab could not start. Use the experimental ARM64 build or close other active voice lab windows."; setPadding(24,24,24,24) })
        }
    }
    override fun onPause() {
        browser?.evaluateJavascript("document.getElementById('stop')?.click()", null)
        browser?.onPause()
        super.onPause()
    }
    override fun onResume() { super.onResume(); browser?.onResume() }
    override fun onDestroy() {
        browser?.stopLoading(); browser?.destroy(); browser = null
        server?.stop(); server = null
        super.onDestroy()
    }
}
