package com.spyou.watch_app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.webkit.*
import android.util.Base64
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** A private, ephemeral loopback origin: model paths never leave the device. */
internal class YukiExtraWebSpeech(context:Context) {
    private val app=context.applicationContext
    private val ui=Handler(Looper.getMainLooper())
    private var host:NanoHTTPD?=null
    private var web:WebView?=null
    private var origin=""
    private var base=""
    private var loaded:YukiExtraVoicePacks.Pack?=null
    private var ready=false
    private var id=0L
    private var current:Request?=null
    private var player:MediaPlayer?=null
    private var file:File?=null
    private val timer=Runnable{fail("Local voice timed out")}
    private data class Request(val id:Long,val pack:YukiExtraVoicePacks.Pack,val voice:String,val text:String,val mood:String,
        val start:()->Unit,val done:()->Unit,val failure:(String)->Unit,val pieces:List<String>,
        var index:Int=0,var sent:Boolean=false,var started:Boolean=false,val bytes:ByteArrayOutputStream=ByteArrayOutputStream())
    private fun touch(){ui.removeCallbacks(timer);ui.postDelayed(timer,180000)}
    fun speak(p:YukiExtraVoicePacks.Pack,voice:String,text:String,mood:String,start:()->Unit,done:()->Unit,failure:(String)->Unit){
        cancel()
        if(!YukiExtraVoicePacks.installed(app,p)||!YukiRuntimePacks.available(app,p.id)||text.isBlank()||text.length>2500){failure("Voice pack missing");return}
        val parts=YukiHimaNative.split(text)
        if(parts.isEmpty()){failure("Empty speech");return}
        current=Request(++id,p,voice,text,mood,start,done,failure,parts)
        touch()
        try{if(web==null||loaded!=p)open(p);send()}catch(_:Exception){fail("Local engine could not start")}
    }
    private fun mime(path:String)=when(path.substringAfterLast('.')){
        "html"->"text/html; charset=utf-8";"js","mjs"->"application/javascript";"wasm"->"application/wasm";"json"->"application/json";else->"application/octet-stream"
    }
    private fun open(p:YukiExtraVoicePacks.Pack){
        teardown()
        val prefix="/"+UUID.randomUUID().toString()+"/"
        val local=object:NanoHTTPD("127.0.0.1",0){
            override fun serve(s:IHTTPSession):Response{
                val path=s.uri
                if(s.method!=Method.GET || s.headers["host"]!="127.0.0.1:$listeningPort" || !path.startsWith(prefix))
                    return newFixedLengthResponse(Response.Status.FORBIDDEN,MIME_PLAINTEXT,"Forbidden")
                val rel=path.removePrefix(prefix)
                if(rel.split('/').any{it.isEmpty()||it=="."||it==".."}||rel.contains('\\'))
                    return newFixedLengthResponse(Response.Status.NOT_FOUND,MIME_PLAINTEXT,"Missing")
                return try {
                    val src=if(rel.startsWith("model/")){
                        val name=rel.removePrefix("model/");check(name in p.files)
                        File(YukiExtraVoicePacks.root(app,p),name).inputStream()
                    }else if(rel in setOf("index.html","voice.mjs","laghu.mjs")) app.assets.open("yuki_extra/"+rel)
                    else YukiRuntimePacks.open(app,p.id,rel)
                    newChunkedResponse(Response.Status.OK,mime(rel),src).apply {
                        addHeader("Cache-Control","no-store")
                        addHeader("Cross-Origin-Opener-Policy","same-origin")
                        addHeader("Cross-Origin-Embedder-Policy","require-corp")
                        addHeader("Cross-Origin-Resource-Policy","same-origin")
                        addHeader("X-Content-Type-Options","nosniff")
                        addHeader("Referrer-Policy","no-referrer")
                        addHeader("Content-Security-Policy","default-src 'self'; script-src 'self' 'wasm-unsafe-eval' 'unsafe-eval'; worker-src 'self' blob:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'")
                    }
                }catch(_:Exception){newFixedLengthResponse(Response.Status.NOT_FOUND,MIME_PLAINTEXT,"Missing")}
            }
        }
        local.start(NanoHTTPD.SOCKET_READ_TIMEOUT,true);host=local
        origin="http://127.0.0.1:${local.listeningPort}";base=origin+prefix
        loaded=p;ready=false
        val instance=++viewGeneration
        val v=WebView(app);web=v
        v.settings.apply {
            javaScriptEnabled=true;domStorageEnabled=false;allowFileAccess=false;allowContentAccess=false
            javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false)
        }
        v.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(w:WebView,r:WebResourceRequest)=true
            override fun shouldInterceptRequest(w:WebView,r:WebResourceRequest):WebResourceResponse? =
                if(r.url.toString().startsWith(base))null else WebResourceResponse("text/plain","UTF-8",403,"Forbidden",emptyMap(),ByteArrayInputStream(ByteArray(0)))
            override fun onRenderProcessGone(w:WebView,detail:RenderProcessGoneDetail):Boolean{if(web===w)fail("Voice engine renderer stopped");return true}
        }
        v.addJavascriptInterface(object {
            @JavascriptInterface fun ready(){ui.post{if(instance==viewGeneration){ready=true;send()}}}
            @JavascriptInterface fun part(request:String,chunk:String){ui.post{
                val r=current?:return@post
                if(instance!=viewGeneration||request!=r.id.toString())return@post
                try{check(chunk.length<=60000);val data=Base64.decode(chunk,Base64.DEFAULT);check(r.bytes.size()+data.size<=24000*2*45+44);r.bytes.write(data);touch()}catch(_:Exception){fail("Invalid voice output")}
            }}
            @JavascriptInterface fun finished(request:String){ui.post{
                val r=current?:return@post
                if(instance==viewGeneration&&request==r.id.toString()){val wav=r.bytes.toByteArray();r.bytes.reset();play(r,wav)}
            }}
            @JavascriptInterface fun error(request:String){ui.post{if(instance==viewGeneration&&(request=="init"||request==current?.id.toString()))fail("Local model inference failed")}}
        },"YukiVoice")
        v.loadUrl(base+"index.html?engine="+p.id)
    }
    private var viewGeneration=0L
    private fun send(){
        val r=current?:return
        if(!ready||r.sent||r.index>=r.pieces.size)return
        r.sent=true;touch()
        web?.evaluateJavascript("window.yukiSpeak("+JSONObject.quote(r.id.toString())+","+JSONObject.quote(r.pieces[r.index])+","+JSONObject.quote(r.mood)+","+JSONObject.quote(r.voice)+")",null)
    }
    private fun play(r:Request,wav:ByteArray){
        if(wav.size<46||String(wav,0,4,Charsets.US_ASCII)!="RIFF"){fail("Empty voice output");return}
        try{
            releaseAudio();val f=File.createTempFile("yuki-extra-",".wav",app.cacheDir);file=f;f.writeBytes(wav)
            val p=MediaPlayer();player=p;p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(f.absolutePath)
            p.setOnPreparedListener{if(current===r&&player===p){p.start();if(!r.started){r.started=true;r.start()};touch()}}
            p.setOnCompletionListener{if(current===r&&player===p){releaseAudio();r.index++;r.sent=false;if(r.index>=r.pieces.size){current=null;ui.removeCallbacks(timer);r.done()}else send()}}
            p.setOnErrorListener{_,_,_->if(current===r)fail("Voice playback failed");true};p.prepareAsync()
        }catch(_:Exception){fail("Voice playback unavailable")}
    }
    private fun releaseAudio(){runCatching{player?.release()};player=null;file?.delete();file=null}
    private fun fail(msg:String){val r=current;cancel();teardown();if(r!=null){if(r.started)r.done() else r.failure(msg)}}
    private fun teardown(){viewGeneration++;ready=false;loaded=null;web?.let{runCatching{it.removeJavascriptInterface("YukiVoice");it.destroy()}};web=null;host?.stop();host=null}
    fun cancel(){val busy=current!=null;current=null;ui.removeCallbacks(timer);releaseAudio();if(busy)teardown()}
    fun close(){cancel();teardown()}
}
