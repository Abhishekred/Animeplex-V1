package com.spyou.watch_app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File

/** Local text normalization and C++ synthesis; nothing from an utterance reaches the network. */
internal class YukiTinyVocaSpeech(context: Context, private val indic:Boolean=false) {
    private val app=context.applicationContext
    private val ui=Handler(Looper.getMainLooper())
    private var web:WebView?=null
    private var ready=false
    private var closed=false
    private var sequence=0L
    private var player:MediaPlayer?=null
    private var audioFile:File?=null
    private var current:Request?=null
    private val timeout=Runnable{fail("Tiny Voca took too long")}
    private data class Request(val id:Long,val text:String,val style:String,val start:()->Unit,val done:()->Unit,val failure:(String)->Unit,
        var pieces:List<String> = emptyList(),var index:Int=0,var started:Boolean=false,var normalizing:Boolean=false)
    private fun touch(){ui.removeCallbacks(timeout);ui.postDelayed(timeout,120000)}
    fun speak(text:String,style:String,start:()->Unit,done:()->Unit,failure:(String)->Unit){
        cancel()
        if(closed || !(if(indic) YukiIndicNative.available && YukiExtraVoicePacks.installed(app,YukiExtraVoicePacks.packs.first()) else YukiTinyVocaNative.available && YukiTinyVocaNative.installed(app))){failure("Tiny Voca pack unavailable");return}
        if(text.isBlank()||text.length>2500){failure("Speech text unavailable or too long");return}
        current=Request(++sequence,text,style,start,done,failure);touch()
        try{ensureNormalizer();normalize()}catch(_:Exception){fail("Local normalizer unavailable")}
    }
    private fun ensureNormalizer(){
        if(web!=null)return
        val script=app.assets.open("yuki_tiny_voca/hindi_norm.js").bufferedReader().use{it.readText()}
        val view=WebView(app)
        web=view
        view.settings.apply{
            javaScriptEnabled=true;blockNetworkLoads=true;allowFileAccess=false;allowContentAccess=false
            javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false)
        }
        view.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=true
            override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? =
                WebResourceResponse("text/plain","UTF-8",403,"Forbidden",emptyMap(),ByteArrayInputStream(ByteArray(0)))
            override fun onPageFinished(v:WebView,url:String){
                if(web!==v||closed||ready)return
                v.evaluateJavascript(script+"\n;typeof normalizeHi === 'function';"){result->
                    if(web!==v||closed)return@evaluateJavascript
                    if(result=="true"){ready=true;normalize()}else fail("Tiny Voca normalizer unavailable")
                }
            }
        }
        view.loadDataWithBaseURL(null,"<!doctype html><meta charset=utf-8>","text/html","UTF-8",null)
    }
    private fun normalize(){
        val r=current?:return
        if(!ready||r.normalizing)return
        r.normalizing=true
        web?.evaluateJavascript("normalizeHi("+JSONObject.quote(r.text)+",{english:true})"){result->
            if(current!==r)return@evaluateJavascript
            try{
                val normalized=JSONArray("[$result]").getString(0).trim()
                val value=adaptHindi(normalized)
                // If letters still cannot be respelled, fail before playback rather than silently dropping them.
                if(value.isBlank()||Regex("[A-Za-z0-9]").containsMatchIn(value)||!Regex("[\\u0900-\\u097f]").containsMatchIn(value)){
                    fail("Tiny Voca cannot pronounce this text");return@evaluateJavascript
                }
                r.pieces=YukiHimaNative.split(value)
                if(r.pieces.isEmpty()){fail("Empty voice text");return@evaluateJavascript}
                render(r)
            }catch(_:Exception){fail("Could not normalize voice text")}
        }
    }
    private fun adaptHindi(text:String):String {
        // The upstream Hindi dictionary handles common English words itself.
        // Add Yuki-specific spellings and use the platform transliterator on newer devices for remaining mixed words.
        val common=mapOf("yuki" to "यूकी", "animeplex" to "एनीमेप्लेक्स", "anime" to "एनीमे",
            "hey" to "हे", "hi" to "हाय", "hello" to "हेलो", "movie" to "मूवी", "play" to "प्ले",
            "charger" to "चार्जर", "watt" to "वॉट", "update" to "अपडेट", "app" to "ऐप",
            "offline" to "ऑफ़लाइन", "online" to "ऑनलाइन", "aaj" to "आज", "tum" to "तुम",
            "kaisa" to "कैसा", "kaise" to "कैसे", "hai" to "है", "hain" to "हैं", "ho" to "हो",
            "kya" to "क्या", "main" to "मैं", "mein" to "में", "mujhe" to "मुझे", "nahi" to "नहीं",
            "haan" to "हाँ", "chalo" to "चलो", "theek" to "ठीक", "batao" to "बताओ", "suno" to "सुनो",
            "aap" to "आप", "aur" to "और", "kar" to "कर", "raha" to "रहा", "rahi" to "रही")
        var result=Regex("[A-Za-z]+").replace(text){common[it.value.lowercase()] ?: it.value}
        // Prefer the system voice for wholly English input; mixed Hindi can be respelled locally.
        if(!Regex("[\\u0900-\\u097f]").containsMatchIn(result))return result
        if(Build.VERSION.SDK_INT>=29 && Regex("[A-Za-z]").containsMatchIn(result)) {
            result=runCatching {
                val transliterator=android.icu.text.Transliterator.getInstance("Latin-Devanagari")
                Regex("[A-Za-z]+").replace(result){transliterator.transliterate(it.value.lowercase())}
            }.getOrDefault(result)
        }
        return result
    }
    private fun render(r:Request){
        if(current!==r)return
        if(r.index>=r.pieces.size){current=null;ui.removeCallbacks(timeout);r.done();return}
        val text=r.pieces[r.index]; val path=if(indic) File(YukiExtraVoicePacks.root(app,YukiExtraVoicePacks.packs.first()),"models/tts_indic_30m_q8_0.gguf").absolutePath else YukiTinyVocaNative.file(app).absolutePath
        val id=r.id;touch()
        YukiTinyVocaNative.executor.execute {
            val wav=runCatching{if(indic) YukiIndicNative.nativeRender(path,YukiTinyVocaNative.threads,text.toByteArray(Charsets.UTF_8),r.style,YukiTinyVocaNative.seed.incrementAndGet(),1f) else YukiTinyVocaNative.nativeRender(path,YukiTinyVocaNative.threads,text.toByteArray(Charsets.UTF_8),r.style,YukiTinyVocaNative.seed.incrementAndGet(),1f)}.getOrNull()
            ui.post {
                if(current?.id!=id)return@post
                if(wav==null||wav.size<46||String(wav,0,4,Charsets.US_ASCII)!="RIFF"){fail("Tiny Voca rendering failed");return@post}
                play(r,wav)
            }
        }
    }
    private fun play(r:Request,wav:ByteArray){
        try{
            releaseAudio();val file=File.createTempFile("yuki-tiny-",".wav",app.cacheDir);audioFile=file;file.writeBytes(wav)
            val p=MediaPlayer();player=p
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(file.absolutePath)
            p.setOnPreparedListener{
                if(current!==r||player!==p)return@setOnPreparedListener
                try{p.start();if(!r.started){r.started=true;r.start()};touch()}catch(_:Exception){fail("Tiny Voca playback failed")}
            }
            p.setOnCompletionListener { if(current===r&&player===p){releaseAudio();r.index++;render(r)} }
            p.setOnErrorListener { _,_,_->if(current===r&&player===p)fail("Tiny Voca playback failed");true }
            p.prepareAsync()
        }catch(_:Exception){fail("Tiny Voca playback unavailable")}
    }
    private fun releaseAudio(){player?.let{runCatching{it.release()}};player=null;audioFile?.delete();audioFile=null}
    private fun fail(message:String){val r=current?:return;cancel();if(r.started)r.done() else r.failure(message)}
    fun cancel(){current=null;ui.removeCallbacks(timeout);releaseAudio()}
    fun close(){closed=true;cancel();ready=false;web?.let{runCatching{it.destroy()}};web=null}
}
