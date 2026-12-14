package com.spyou.watch_app

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.JavascriptInterface
import android.widget.TextView
import android.content.Context

class YukiHimaLabActivity : Activity() {
    private var browser: WebView? = null
    private var acquired = false
    private val profile by lazy { intent.getStringExtra(YukiPetSettingsActivity.PROFILE) ?: getSharedPreferences("yuki", Context.MODE_PRIVATE).getString("profile", "").orEmpty() }
    companion object { var open = false; private set }
    inner class ChoiceBridge {
        @JavascriptInterface fun selected(): String = YukiHimaChoice.get(this@YukiHimaLabActivity, profile)
        @JavascriptInterface fun select(voice: String) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    YukiHimaChoice.set(this@YukiHimaLabActivity, profile, voice)
                    YukiService.instance?.releaseHimaForLab()
                }
            }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open = true
        YukiService.instance?.releaseHimaForLab()
        try {
            YukiHimaHost.acquire(this); acquired = true
            browser = WebView(this).apply {
                YukiHimaHost.configure(this, "/", failed = { finish() })
                webChromeClient = WebChromeClient()
                addJavascriptInterface(ChoiceBridge(), "YukiVoiceChoice")
                setContentView(this)
                loadUrl(YukiHimaHost.ORIGIN + "/")
            }
        } catch (_: Exception) {
            setContentView(TextView(this).apply { text = "Offline Voice Lab could not start."; setPadding(24,24,24,24) })
        }
    }
    override fun onPause() {
        browser?.evaluateJavascript("window.pauseVoiceLab && window.pauseVoiceLab()", null)
        browser?.onPause(); super.onPause()
    }
    override fun onResume() { super.onResume(); browser?.onResume(); browser?.evaluateJavascript("window.resumeVoiceLab && window.resumeVoiceLab()", null) }
    override fun onDestroy() {
        browser?.stopLoading(); browser?.destroy(); browser = null
        if (acquired) YukiHimaHost.release()
        open = false
        super.onDestroy()
    }
}
