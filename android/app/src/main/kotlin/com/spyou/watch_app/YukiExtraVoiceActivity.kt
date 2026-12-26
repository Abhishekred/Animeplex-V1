package com.spyou.watch_app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.MethodChannel
import android.net.Uri
import android.widget.*
import java.util.concurrent.atomic.AtomicBoolean

/** Optional experimental engines. Existing voices remain available and the default is never changed. */
class YukiExtraVoiceActivity:Activity() {
    private lateinit var body:LinearLayout
    private var profile=""
    private var active:AtomicBoolean?=null
    private var selected:YukiExtraVoicePacks.Pack?=null
    private var webSpeech:YukiExtraWebSpeech?=null
    private var indicSpeech:YukiTinyVocaSpeech?=null
    private val sample="नमस्ते अभिषेक! आज तुम कैसे हो? मैं तुम्हारी मदद करने के लिए तैयार हूँ।"
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState);profile=intent.getStringExtra(YukiPetSettingsActivity.PROFILE).orEmpty()
        body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,24,24,24);setBackgroundColor(Color.rgb(19,20,29))}
        setContentView(ScrollView(this).apply{addView(body)});render()
    }
    private fun label(s:String,size:Float=16f)=TextView(this).apply{text=s;textSize=size;setTextColor(Color.WHITE);setPadding(0,12,0,8)}
    private fun button(s:String,click:()->Unit)=Button(this).apply{text=s;setOnClickListener{click()}}
    private fun render(){
        if(isFinishing)return
        body.removeAllViews();body.addView(label("More offline voices",24f))
        body.addView(label("Experimental • download once, generate on device. Preview before selecting. Model and runtime downloads are separate. Existing Hima and Tiny Voca stay available."))
        for(p in YukiExtraVoicePacks.packs){
            val installed=YukiExtraVoicePacks.installed(this,p)
            val runtime=YukiRuntimePacks.available(this,p.id)
            val missing=YukiRuntimePacks.missing(this,p.id)
            body.addView(label(p.title.substringBefore(" · "),21f))
            body.addView(label(p.title.substringAfter(" · "),14f))
            if(p.id=="indic")body.addView(label("Signed native engine included · model separately downloaded",14f))
            else {
                val bytes=missing.sumOf{it.pack.size}
                body.addView(label(if(runtime)"Runtime installed" else "Runtime required · ${"%.1f".format(bytes/1_000_000.0)} MB still to download",14f))
                for(r in missing)body.addView(button("Download / Resume ${r.pack.title} (${"%.1f".format(r.pack.size/1_000_000.0)} MB)"){transfer(r.pack,null)})
            }
            body.addView(label("${"%.1f".format(p.size/1_000_000.0)} MB archive • ${p.license}"+if(installed)" • Model installed" else ""))
            if(installed && runtime){
                for(voice in YukiExtraVoicePacks.voices(p)){
                    body.addView(button("Preview $voice"){preview(p,voice)})
                    body.addView(button(if(YukiHimaChoice.get(this,profile)==YukiExtraVoicePacks.choice(p,voice))"$voice · Active" else "Use $voice"){
                        YukiHimaChoice.set(this,profile,YukiExtraVoicePacks.choice(p,voice));YukiService.instance?.releaseHimaForLab();render()
                    })
                }
            }else if(!installed){
                body.addView(button(if(p.privateDownload)"Download / Resume Siya (private)" else "Download / Resume"){transfer(p,null)})
                if(p.privateDownload)body.addView(label("Sign in to your authorized AnimePlex account. Model is for personal, non-commercial use only.",14f))
                body.addView(button("Import verified ZIP"){
                    selected=p;startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="*/*"},710)
                })
                if(p.privateDownload)body.addView(button("Open private model release"){
                    startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/Abhishekred/AnimePlex-Voice-Models/releases/tag/v1.1.0-preview")))
                })
            }
        }
        body.addView(button("Back"){finish()})
    }
    private fun transfer(p:YukiExtraVoicePacks.Pack,uri:Uri?){
        if(active!=null)return
        val flag=AtomicBoolean(true);active=flag
        body.removeAllViews();val status=label("Preparing "+p.title,20f);body.addView(status)
        body.addView(button("Pause"){flag.set(false);status.text="Pausing safely…" })
        val progress:(Int)->Unit={n->runOnUiThread{if(!isFinishing)status.text="${p.title}: $n%"}}
        val done:(String?)->Unit={error->runOnUiThread{
            active=null;if(!isFinishing&&!isDestroyed){render();Toast.makeText(this,if(YukiExtraVoicePacks.installed(this,p))"Pack verified and installed" else if(!flag.get())"Paused" else error?:"Installation failed",Toast.LENGTH_LONG).show()}
        }}
        if(uri!=null){
            YukiExtraVoicePacks.importZip(this,p,uri,{flag.get()},progress,done)
        }else if(!p.privateDownload){
            YukiExtraVoicePacks.download(this,p,{flag.get()},progress,done)
        }else{
            status.text="Verifying your current AnimePlex session…"
            val bridge=YukiService.privateDownloadBridge
            if(bridge==null){done("Open the AnimePlex app, then retry Siya.");return}
            val submitted=AtomicBoolean(false)
            val ui=Handler(Looper.getMainLooper())
            fun finishAuth(token:String?,message:String?){
                if(!submitted.compareAndSet(false,true))return
                if(!flag.get()||isFinishing||isDestroyed){done("Paused");return}
                if(token.isNullOrBlank()){done(message?:"Your signed-in account session is unavailable. Open AnimePlex, check your account, and retry.");return}
                YukiExtraVoicePacks.download(this,p,{flag.get()},progress,done,token)
            }
            ui.postDelayed({finishAuth(null,"Could not reach the app session. Open AnimePlex and retry.")},12000)
            runCatching { bridge.invokeMethod("sessionForVoice",profile,object:MethodChannel.Result{
                override fun success(result:Any?){finishAuth(result as? String,null)}
                override fun error(errorCode:String,errorMessage:String?,errorDetails:Any?){finishAuth(null,"Could not verify the app session. Open AnimePlex and retry.")}
                override fun notImplemented(){finishAuth(null,"Open the AnimePlex app, then retry Siya.")}
            }) }.onFailure { finishAuth(null,"Open the AnimePlex app, then retry Siya.") }
        }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==710&&resultCode==RESULT_OK){val p=selected;val u=data?.data;if(p!=null&&u!=null)transfer(p,u)}
    }
    private fun preview(p:YukiExtraVoicePacks.Pack,name:String){
        YukiService.instance?.releaseHimaForLab()
        webSpeech?.close();indicSpeech?.close();webSpeech=null;indicSpeech=null
        val dialog=AlertDialog.Builder(this).setTitle(p.title).setMessage("Generating speech on this device…").setNegativeButton("Stop"){_,_->webSpeech?.cancel();indicSpeech?.cancel()}.create()
        dialog.setOnDismissListener{webSpeech?.cancel();indicSpeech?.cancel()};dialog.show()
        val start={dialog.setMessage("Playing offline voice…")}
        val done={dialog.setMessage("Preview complete")}
        val failed:(String)->Unit={dialog.setMessage("Preview failed: $it")}
        if(p.id=="indic"){val voice=YukiTinyVocaSpeech(this,true);indicSpeech=voice;voice.speak(sample,"happy",start,done,failed)}
        else{val voice=YukiExtraWebSpeech(this);webSpeech=voice;voice.speak(p,name,sample,"happy",start,done,failed)}
    }
    override fun onDestroy(){active?.set(false);webSpeech?.close();indicSpeech?.close();super.onDestroy()}
}
