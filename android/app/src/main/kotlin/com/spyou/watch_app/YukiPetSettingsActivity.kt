package com.spyou.watch_app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.spyou.watch_app.pet.pack.LocalGifPack
import com.spyou.watch_app.pet.pack.PackInfo
import com.spyou.watch_app.pet.pack.PetPacks
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow

/** Ordinary Android window so the document picker, keyboard and accessibility work normally. */
class YukiPetSettingsActivity : Activity() {
    private lateinit var store:YukiPetPrefs
    private lateinit var body:LinearLayout
    private val ui=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var preview:YukiPetView?=null
    private var id="vrm"
    private var busy=false
    private var exportId:String?=null
    private var pickerOpen=false
    private val accent=0xffc39ce6.toInt()
    private fun dp(v:Int)=(v*resources.displayMetrics.density+.5f).toInt()
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        store=YukiPetPrefs(this,intent.getStringExtra(PROFILE).orEmpty().take(160))
        PetPacks.init(this)
        id=(state?.getString("editing") ?: store.selection()).takeIf { YukiPetPrefs.validId(it) } ?: "vrm"
        exportId=state?.getString("exportId")
        pickerOpen=state?.getBoolean("pickerOpen") ?: false
        body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(14),dp(18),dp(28))
            setBackgroundColor(0xff181322.toInt())
            isFocusableInTouchMode=true
        }
        val scroll=ScrollView(this).apply {
            isFillViewport=true;addView(body,android.view.ViewGroup.LayoutParams(-1,-2))
        }
        setContentView(scroll)
        render()
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        ui.launch { PetPacks.packs.collect { if(!busy && !isFinishing) render() } }
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putString("editing",id);outState.putString("exportId",exportId);outState.putBoolean("pickerOpen",pickerOpen);super.onSaveInstanceState(outState)
    }
    override fun onStart(){super.onStart();onTop.value=true}
    override fun onStop(){if(!pickerOpen)onTop.value=false;super.onStop()}
    override fun onPause(){preview?.stop();super.onPause()}
    override fun onResume(){super.onResume();if(!busy)render()}
    override fun onDestroy(){if(!isChangingConfigurations)onTop.value=false;preview?.stop();ui.cancel();super.onDestroy()}
    private fun line(text:String,size:Float=16f):TextView=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(Color.WHITE);setPadding(dp(4),dp(8),dp(4),dp(4))
    }
    private fun button(text:String,action:()->Unit):Button=Button(this).apply {
        this.text=text;isAllCaps=false;setOnClickListener { if(!busy)action() }
    }
    private fun pack():PackInfo?=if(id.startsWith(YukiPetPrefs.PACK))PetPacks.info(id.removePrefix(YukiPetPrefs.PACK))else null
    private fun title(key:String):String=store.config(key).nickname.ifBlank {
        when {
            key=="vrm" -> "3D Yuki"
            key.startsWith(YukiPetPrefs.PACK) -> PetPacks.info(key.removePrefix(YukiPetPrefs.PACK))?.name ?: "Picture pet"
            else -> YukiPetView.kinds[key] ?: "Pet"
        }
    }
    private fun update(f:(YukiPetConfig)->YukiPetConfig) {
        store.put(id,f(store.config(id)))
        preview?.select(id,store.config(id))
    }
    private fun render(){
        preview?.stop();preview=null;body.removeAllViews()
        body.addView(line("Pet settings",26f).apply { setTextColor(accent) })
        body.addView(line("Active: "+title(store.selection())))
        val ids=listOf("vrm")+YukiPetView.kinds.keys+PetPacks.packs.value.map { YukiPetPrefs.PACK+it.id }
        body.addView(button("Choose pet to preview: "+title(id)){
            AlertDialog.Builder(this).setTitle("Choose pet").setItems(ids.map(::title).toTypedArray()) { _,i ->
                id=ids[i];render()
            }.setNegativeButton("Cancel",null).show()
        })
        val info=pack()
        if(id=="vrm" || id in YukiPetView.kinds || info!=null){
            if(id!="vrm"){
                preview=YukiPetView(this,preview=true).apply {
                    select(this@YukiPetSettingsActivity.id,store.config(this@YukiPetSettingsActivity.id));setOnClickListener { speakName() }
                }
                body.addView(preview,LinearLayout.LayoutParams(-1,dp(128)).apply { gravity=Gravity.CENTER })
            }
            body.addView(button(if(id==store.selection()) "Active now" else "Use "+title(id)){
                store.selectPet(id);render()
            })
            if(id!="vrm"){
                if(info!=null) body.addView(line(listOf(info.author,info.license,"${info.frames} frames").filter { it.isNotBlank() }.joinToString(" · "),13f))
                if(info!=null && info.warnings.isNotEmpty()) body.addView(line(info.warnings.take(3).joinToString("\n"),13f))
                controls(info)
                if(info!=null){
                    body.addView(button("Export this pack"){exportId=info.id;pick(EXPORT,Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        type="application/zip";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,info.id+".zip")
                    })})
                    body.addView(button("Remove this pack"){confirmRemove(info)})
                }
            }
        }else body.addView(line("Pack is loading or no longer on this device."))
        body.addView(line("Custom pets",21f))
        body.addView(line("ZIP packs with pack.json or pet.json, or a local animated GIF. Imports stay on this device.",14f))
        body.addView(button("Import ZIP / sprite pack"){document(ZIP,arrayOf("application/zip","application/octet-stream","application/x-zip-compressed"))})
        body.addView(button("Import GIF"){document(GIF,arrayOf("image/gif"))})
        body.addView(button("More offline voices (experimental)"){startActivity(Intent(this,YukiExtraVoiceActivity::class.java).putExtra(PROFILE,intent.getStringExtra(PROFILE)))})
        body.addView(button("Tiny Voca Hindi (offline voice)"){startActivity(Intent(this,YukiTinyVocaActivity::class.java).putExtra(PROFILE,intent.getStringExtra(PROFILE)))})
        body.addView(button("Offline Voice Lab (experimental)"){startActivity(Intent(this,YukiHimaLabActivity::class.java).putExtra(PROFILE,intent.getStringExtra(PROFILE)))})
        body.addView(button("Back to Yuki"){finish()})
    }
    private fun controls(info:PackInfo?){
        val c=store.config(id)
        val name=EditText(this).apply {
            setSingleLine();setTextColor(Color.WHITE);setHintTextColor(accent)
            hint="Pet nickname";filters=arrayOf(InputFilter.LengthFilter(28));setText(c.nickname);contentDescription="Pet nickname"
        }
        body.addView(name)
        body.addView(button("Save nickname"){
            update { it.copy(nickname=name.text.toString()) }
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(name.windowToken,0)
            render()
        })
        slider("Size",65,145,c.size,"%"){ v->update { it.copy(size=v) } }
        slider("Opacity",35,100,c.opacity,"%"){ v->update { it.copy(opacity=v) } }
        val colors=info?.let { listOf("Original")+it.looks } ?: (palettes[id] ?: listOf("Classic","Mint","Sunset","Midnight"))
        choice("Palette",colors,c.palette.coerceIn(colors.indices)){ v->update{it.copy(palette=v)} }
        when(id){
            "kitsu" -> {
                val tails=listOf(1,3,5,7,9)
                choice("Kitsu tails",tails.map(Int::toString),tails.indexOf(c.option).takeIf{it>=0}?:4){v->update{it.copy(option=tails[v])}}
            }
            "frost" -> toggle("Frost axe",c.option!=0){ v->update{it.copy(option=if(v)1 else 0)} }
            "mochi" -> toggle("Mochi bell",c.option!=0){ v->update{it.copy(option=if(v)1 else 0)} }
        }
        if(info!=null){
            slider("Animation speed",50,150,c.speed,"%"){ v->update{it.copy(speed=v)} }
            toggle("Mirror sprite",c.mirror){v->update{it.copy(mirror=v)}}
            choice("While Yuki works",listOf("Full animation","Short bursts","Still image"),c.workAnimation){ v->update{it.copy(workAnimation=v)} }
        }
        toggle("Speech bubbles",c.speech){ v->update{it.copy(speech=v)} }
        slider("Bubble duration",50,200,c.bubbleTime,"%"){v->update{it.copy(bubbleTime=v)}}
        toggle("React to Yuki",c.reactions){ v->update{it.copy(reactions=v)} }
        toggle("Visual effects",c.effects){ v->update{it.copy(effects=v)} }
        toggle("Haptics",c.haptics){ v->update{it.copy(haptics=v)} }
        toggle("Roam when idle",c.idleRoam){ v->update{it.copy(idleRoam=v)} }
        choice("Idle tricks",listOf("Off","Occasional","Normal","Frequent"),c.activity){ v->update{it.copy(activity=v)} }
        val times=listOf(0,25,50,90,180)
        choice("Nap after",listOf("Never","25 seconds","50 seconds","90 seconds","3 minutes"),times.indexOf(c.sleep).takeIf{it>=0}?:2){v->update{it.copy(sleep=times[v])}}
        choice("Power mode",listOf("Battery saver","Balanced","Lively","Always animate"),c.power){v->update{it.copy(power=v)}}
        body.addView(button("Reset this pet"){store.reset(id);render()})
    }
    private fun toggle(title:String,value:Boolean,save:(Boolean)->Unit) {
        body.addView(Switch(this).apply {
            text=title;setTextColor(Color.WHITE);isChecked=value
            setPadding(dp(4),dp(5),dp(4),dp(5));setOnCheckedChangeListener { _,on->if(!busy)save(on) }
        })
    }
    private fun choice(label:String,values:List<String>,selected:Int,save:(Int)->Unit) {
        val control=Button(this).apply {
            text="$label: "+values[selected];isAllCaps=false
            setOnClickListener { if(!busy) AlertDialog.Builder(this@YukiPetSettingsActivity).setTitle(label)
                .setItems(values.toTypedArray()) { _,i->save(i);text="$label: "+values[i] }
                .setNegativeButton("Cancel",null).show() }
        }
        body.addView(control)
    }
    private fun slider(label:String,min:Int,max:Int,value:Int,unit:String,save:(Int)->Unit) {
        val summary=line("$label: $value$unit",14f)
        body.addView(summary)
        body.addView(SeekBar(this).apply {
            this.max=max-min;progress=value-min;progressTintList=ColorStateList.valueOf(accent);contentDescription=label
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar:SeekBar?)=Unit
                override fun onStopTrackingTouch(bar:SeekBar?)=Unit
                override fun onProgressChanged(bar:SeekBar?,p:Int,fromUser:Boolean){
                    summary.text="$label: ${p+min}$unit"
                    if(fromUser && !busy) save(p+min)
                }
            })
        })
    }
    private fun document(request:Int,mimes:Array<String>)=pick(request,Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
        addCategory(Intent.CATEGORY_OPENABLE);type=if(mimes.size==1)mimes[0] else "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES,mimes)
    })
    @Suppress("DEPRECATION")
    private fun pick(request:Int,intent:Intent){
        pickerOpen=true
        try{startActivityForResult(intent,request)}
        catch(_:android.content.ActivityNotFoundException){pickerOpen=false;message("No file picker is installed.")}
    }
    private fun message(value:String)=Toast.makeText(this,value,Toast.LENGTH_LONG).show()
    private fun confirmRemove(info:PackInfo){
        AlertDialog.Builder(this).setTitle("Remove "+info.name+"?")
            .setMessage("This removes the local pack. If it’s active, 3D Yuki will take its place.")
            .setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_-> job("Removing pack…") {
                check(PetPacks.delete(info.id)) { "Could not remove pack" }
                store.removePack(YukiPetPrefs.PACK+info.id)
                id=store.selection()
                "Pack removed"
            }}.show()
    }
    private fun job(title:String,work:suspend ()->String){
        if(busy)return
        busy=true
        val dialog=AlertDialog.Builder(this).setMessage(title).setCancelable(false).show()
        ui.launch {
            try { message(work()) }
            catch(e:CancellationException){throw e}
            catch(e:Exception){message(e.message?.take(160) ?: "Could not finish")}
            finally { busy=false;dialog.dismiss();if(!isFinishing&&!isDestroyed)render() }
        }
    }
    @Deprecated("Uses a native document picker; Activity is not a ComponentActivity")
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        pickerOpen=false
        val uri=data?.data?.takeIf { it.scheme=="content" || it.scheme=="file" } ?: return
        if(result!=RESULT_OK)return
        if(request==EXPORT){
            val pack=exportId?:return
            exportId=null
            job("Exporting pack…"){
                withContext(Dispatchers.IO){
                    val out=contentResolver.openOutputStream(uri) ?: error("Could not open export file")
                    out.use { PetPacks.exportZip(pack,it) }
                }
                "Pack exported"
            }
        } else if(request==ZIP || request==GIF){
            job("Importing pet…"){
                val imported=if(request==ZIP)PetPacks.importUri(this,uri)else {
                    val filename=withContext(Dispatchers.IO){
                        runCatching { contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
                            if(it.moveToFirst())it.getString(0) else null
                        } }.getOrNull()
                    }
                    LocalGifPack.import(this,uri,filename?.substringBeforeLast('.') ?: "GIF Pet")
                }
                id=YukiPetPrefs.PACK+imported.info.id
                "Imported "+imported.info.name+". Choose Use to activate it."
            }
        }
    }
    companion object {
        internal const val PROFILE="petProfile"
        internal val onTop=MutableStateFlow(false)
        private const val ZIP=201
        private const val GIF=202
        private const val EXPORT=203
        private val palettes=mapOf(
            "gemmy" to listOf("Classic","Mint","Sunset","Midnight"),
            "kitsu" to listOf("Amber","Snow","Spirit","Shadow"),
            "frost" to listOf("Polar","Arctic","Honey","Cocoa"),
            "beep" to listOf("Silver","Retro","Rose","Gold"),
            "mochi" to listOf("Snow","Ginger","Tuxedo","Tabby"),
            "cinder" to listOf("Ember","Jade","Sapphire","Amethyst"),
            "mist" to listOf("Classic","Mint","Lilac","Pumpkin"),
            "lotl" to listOf("Pink","Wild","Gold","Blue")
        )
    }
}
