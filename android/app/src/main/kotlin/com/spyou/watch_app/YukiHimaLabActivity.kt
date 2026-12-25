package com.spyou.watch_app

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.JavascriptInterface
import android.widget.TextView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean
import android.content.Context

class YukiHimaLabActivity : Activity() {
    private var browser: WebView? = null
    private var acquired = false
    private var runtimeTransfer:AtomicBoolean?=null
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
        if(YukiRuntimePacks.available(this,"hima")) openLab() else runtimeScreen()
    }
    private fun runtimeScreen(){
        val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,24,24,24)}
        val runtime=YukiRuntimePacks.missing(this,"hima").firstOrNull()
        val status=TextView(this).apply{textSize=18f;text=if(runtime==null)"Anaya runtime metadata unavailable." else "Anaya · Hima\nDownload runtime once (${"%.1f".format(runtime.pack.size/1_000_000.0)} MB). Existing model files stay saved."}
        body.addView(status)
        if(runtime!=null){
            val action=Button(this).apply{text="Download / Resume runtime"}
            body.addView(action)
            action.setOnClickListener{
                runtimeTransfer?.let{it.set(false);action.isEnabled=false;return@setOnClickListener}
                val flag=AtomicBoolean(true);runtimeTransfer=flag;action.text="Pause";status.text="Preparing runtime…"
                YukiExtraVoicePacks.download(this,runtime.pack,{flag.get()},{pct->runOnUiThread{if(!isFinishing)status.text="Runtime: $pct%"}},{err->runOnUiThread{
                    runtimeTransfer=null
                    if(!isFinishing&&!isDestroyed){
                        if(YukiRuntimePacks.available(this,"hima"))openLab()
                        else{runtimeScreen();Toast.makeText(this,if(!flag.get())"Paused" else err?:"Download failed",Toast.LENGTH_LONG).show()}
                    }
                }})
            }
        }
        body.addView(Button(this).apply{text="Back";setOnClickListener{finish()}})
        setContentView(body)
    }
    private fun openLab(){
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
        runtimeTransfer?.set(false)
        browser?.stopLoading(); browser?.destroy(); browser = null
        if (acquired) YukiHimaHost.release()
        open = false
        super.onDestroy()
    }
}
