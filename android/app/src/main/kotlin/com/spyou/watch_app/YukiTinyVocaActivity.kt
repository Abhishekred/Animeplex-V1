package com.spyou.watch_app

import android.app.Activity
import android.os.Bundle
import android.widget.*
import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit one-time model install and local voice preview; the Hima lab remains separate. */
class YukiTinyVocaActivity:Activity(){
    private val active=AtomicBoolean(true)
    private var downloading=false
    private val downloadActive=AtomicBoolean(false)
    private lateinit var status:TextView
    private lateinit var download:Button
    private lateinit var preview:Button
    private lateinit var select:Button
    private lateinit var text:EditText
    private lateinit var style:Spinner
    private var speaking=false
    private var speech:YukiTinyVocaSpeech?=null
    private val profile by lazy { intent.getStringExtra(YukiPetSettingsActivity.PROFILE) ?: getSharedPreferences("yuki",Context.MODE_PRIVATE).getString("profile","").orEmpty() }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState);YukiService.instance?.releaseHimaForLab()
        val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,24,24,24)}
        val scroll=ScrollView(this);scroll.addView(body);setContentView(scroll)
        fun label(value:String,size:Float=16f)=TextView(this).apply{setText(value);textSize=size}
        fun button(value:String,action:()->Unit)=Button(this).apply{setText(value);setOnClickListener{action()};body.addView(this)}
        body.addView(label("Avni · Offline voice",24f))
        body.addView(label("Tiny Voca Hindi · Female voice · 11.1 MB model download · 8 moods · signed native runtime"))
        status=label("");body.addView(status)
        download=button("Download voice pack"){if(downloading){downloadActive.set(false);download.isEnabled=false;status.text="Pausing download…"}else install()}
        text=EditText(this).apply{setText("अरे सुनो, आज तुम्हारा दिन कैसा रहा? चलो कुछ अच्छा देखते हैं।");maxLines=6;hint="Hindi text"};body.addView(text)
        style=Spinner(this).apply{adapter=ArrayAdapter(this@YukiTinyVocaActivity,android.R.layout.simple_spinner_dropdown_item,YukiTinyVocaNative.styles.keys.toList())};body.addView(style)
        preview=button("Play voice preview"){startOrStopPreview()}
        select=button("Use Avni for Yuki"){
            if(YukiTinyVocaNative.installed(this)&&YukiTinyVocaNative.available){
                speech?.cancel();speaking=false;preview.text="Play voice preview";YukiHimaChoice.set(this,profile,YukiHimaChoice.TINY);YukiService.instance?.releaseHimaForLab();status.text="Avni selected for this profile. Yuki uses reply emotion automatically."
            }
        }
        button("Back to Yuki"){finish()}
        body.addView(label("Tiny Voca Hindi by RL10x · original tiny-voca by Muhammed Nazeem · Rasa by AI4Bharat. Model CC BY 4.0; runtime Apache 2.0 / ggml MIT." ,12f))
        refresh()
    }
    private fun refresh(){
        val supported=YukiTinyVocaNative.available;val installed=YukiTinyVocaNative.installed(this)
        val saved=YukiTinyVocaNative.partialBytes(this)
        download.isEnabled=supported&&!installed&&(!downloading||downloadActive.get())
        download.text=when{installed->"Voice pack installed";downloading->"Pause download";saved>0->"Resume voice pack";else->"Download voice pack"}
        preview.isEnabled=supported&&installed&&!downloading
        select.isEnabled=supported&&installed&&!downloading
        if(!downloading&&!speaking)status.text=when{!supported->"Native voice not available on this device.";installed->if(YukiHimaChoice.get(this,profile)==YukiHimaChoice.TINY)"Installed · active for Yuki" else "Installed · ready for preview";saved>0->"Download paused · ${saved*100/YukiTinyVocaNative.SIZE}% saved";else->"Download once to use this voice offline."}
    }
    private fun install(){
        downloadActive.set(true);downloading=true;refresh();status.text="Downloading model…"
        YukiTinyVocaNative.download(this,{active.get()&&downloadActive.get()},{pct->runOnUiThread{if(active.get()&&downloadActive.get())status.text="Downloading… $pct%"}}){ok->runOnUiThread{
            if(!active.get())return@runOnUiThread
            val paused=!downloadActive.getAndSet(false);downloading=false;refresh();if(!ok)status.text=if(paused)"Download paused. Tap Resume voice pack." else "Download interrupted or checksum did not match. Saved progress can be resumed."
        }}
    }
    private fun startOrStopPreview(){
        if(speaking){speech?.cancel();speaking=false;preview.text="Play voice preview";refresh();return}
        val input=text.text.toString().trim();if(input.isBlank()){status.text="Enter some Hindi text";return}
        val preset=YukiTinyVocaNative.styles[style.selectedItem.toString()]?:"conv"
        speaking=true;preview.text="Stop preview";status.text="Generating offline…"
        val engine=speech?:YukiTinyVocaSpeech(this).also{speech=it}
        engine.speak(input,preset,{status.text="Playing offline"},{speaking=false;preview.text="Play voice preview";refresh()},{message->speaking=false;preview.text="Play voice preview";refresh();status.text=message})
    }
    override fun onPause(){speech?.cancel();speaking=false;if(::preview.isInitialized)preview.text="Play voice preview";super.onPause()}
    override fun onDestroy(){active.set(false);downloadActive.set(false);speech?.close();speech=null;super.onDestroy()}
}
