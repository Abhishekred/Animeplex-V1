package com.spyou.watch_app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors

/** Profile-local full-screen stage. Never exposes the model URI or session to JavaScript. */
class YukiStageActivity : Activity() {
    companion object {
        const val PROFILE = "profile"
        private const val MODEL_PICK = 29475
        private const val MIC_PERMISSION = 29476
        private const val HOST = "appassets.androidplatform.net"
        private var current: YukiStageActivity? = null
        internal fun activeFor(scope: String) = current?.takeIf { it.scope == scope && it.validScope() }
        internal fun phase(scope:String, phase:String) { activeFor(scope)?.setPhase(phase) }
        internal fun reaction(scope:String, mood:String, intensity:Double) { activeFor(scope)?.react(mood,intensity) }
        internal fun message(scope:String,user:Boolean,text:String) { activeFor(scope)?.message(user,text) }
        internal fun motion(scope:String,motion:String): Boolean = activeFor(scope)?.playMotion(motion) ?: false
    }
    private val prefs by lazy { getSharedPreferences("yuki",MODE_PRIVATE) }
    private val handler=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private lateinit var scope:String
    private lateinit var stage:FrameLayout
    private lateinit var status:TextView
    private lateinit var subtitle:TextView
    private lateinit var voice:TextView
    private lateinit var mic:ImageButton
    private lateinit var mute:ImageButton
    private lateinit var composer:LinearLayout
    private lateinit var chatFeed:ScrollView
    private lateinit var chatRows:LinearLayout
    private lateinit var input:EditText
    private lateinit var modelButton:ImageButton
    private var web:WebView?=null
    private var modelReady=false
    private var vrmReady=false
    private var selectedUri:String?=null
    private var micActive=false
    private var pending: (() -> Unit)?=null
    private var serviceGeneration=0
    private var latestPhase="idle"
    private var lastMood="neutral"
    private var intensity=.75
    private var muted=false
    private var resumed=false
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun validScope():Boolean = ::scope.isInitialized && prefs.getString("profile", "") == scope && !isFinishing && !isDestroyed
    private fun glass(radius:Int=26, prominent:Boolean=false)=YukiStageGlass(dp(radius).toFloat(),prominent,resources.displayMetrics.density)
    private fun glassButton(radius:Int,prominent:Boolean=false)=RippleDrawable(ColorStateList.valueOf(0x30FFFFFF),glass(radius,prominent),glass(radius,prominent))
    private fun text(value:String,size:Float, action:(()->Unit)?=null)=TextView(this).apply {
        text=value; textSize=size;setTextColor(Color.WHITE);gravity=Gravity.CENTER
        if(action!=null){isClickable=true;isFocusable=true;setOnClickListener { action() }}
    }
    private fun pill(value:String,size:Float=14f,prominent:Boolean=false,action:()->Unit)=text(value,size,action).apply {
        background=glassButton(28,prominent);setPadding(dp(16),dp(12),dp(16),dp(12));minHeight=dp(48)
    }
    private fun icon(kind:String,label:String,prominent:Boolean=false,action:()->Unit)=ImageButton(this).apply {
        setImageDrawable(YukiStageGlyph(kind));scaleType=ImageView.ScaleType.FIT_CENTER;background=glassButton(80,prominent)
        val padding=dp(if(prominent)18 else 14);setPadding(padding,padding,padding,padding);contentDescription=label;isFocusable=true;setOnClickListener{action()}
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state);scope=intent.getStringExtra(PROFILE).orEmpty()
        if(!validScope()){finish();return}
        window.statusBarColor=0xFF14101E.toInt();window.navigationBarColor=0xFF14101E.toInt()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        buildUi();loadModel()
    }
    private fun buildUi() {
        val root=FrameLayout(this).apply { background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xFF100D19.toInt(),0xFF2E1A40.toInt(),0xFF21162D.toInt(),0xFF100D19.toInt())) }
        setContentView(root)
        root.addView(ImageView(this).apply { setImageResource(R.drawable.yuki_stage_room);scaleType=ImageView.ScaleType.CENTER_CROP;contentDescription=null;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },FrameLayout.LayoutParams(-1,-1))
        stage=FrameLayout(this);root.addView(stage,FrameLayout.LayoutParams(-1,-1).apply { topMargin=dp(82); bottomMargin=dp(10) })
        val header=FrameLayout(this).apply { setPadding(dp(8),dp(2),dp(8),dp(2)) }
        root.addView(header,FrameLayout.LayoutParams(-1,dp(80),Gravity.TOP).apply { setMargins(dp(14),dp(8),dp(14),0) })
        val back=icon("back","Back"){finish()}; header.addView(back,FrameLayout.LayoutParams(dp(52),dp(52),Gravity.START or Gravity.CENTER_VERTICAL))
        val titles=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER }
        titles.addView(text("AnimePlex",14f).apply {setSingleLine(true);typeface=Typeface.DEFAULT_BOLD;text=android.text.SpannableString("AnimePlex").apply {setSpan(android.text.style.ForegroundColorSpan(Color.WHITE),0,5,0);setSpan(android.text.style.ForegroundColorSpan(0xFFD597FF.toInt()),5,9,0)}},LinearLayout.LayoutParams(-1,-2))
        titles.addView(text(prefs.getString("name/$scope","Yuki")?:"Yuki",26f).apply { typeface=Typeface.DEFAULT_BOLD },LinearLayout.LayoutParams(-2,-2))
        status=text("●  Ready",13f).apply { setTextColor(0xFF72F5AA.toInt()) };titles.addView(status)
        header.addView(titles,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER).apply { leftMargin=dp(62);rightMargin=dp(62) })
        modelButton=icon("avatar","Select avatar"){chooseModel()};header.addView(modelButton,FrameLayout.LayoutParams(dp(52),dp(52),Gravity.END or Gravity.CENTER_VERTICAL))
        val bottom=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(dp(14),0,dp(14),dp(14)) }
        root.addView(bottom,FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels,dp(560)),-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        subtitle=text("Tap Yuki • drag to rotate • pinch to zoom",15f).apply { maxLines=3;setPadding(dp(18),dp(10),dp(18),dp(10));background=glass(30) }
        bottom.addView(subtitle,LinearLayout.LayoutParams(-2,-2).apply { bottomMargin=dp(8) })
        voice=text("♪  ${voiceName()} • Hindi",12f).apply { background=glass(20);setPadding(dp(12),dp(6),dp(12),dp(6)) }
        bottom.addView(voice,LinearLayout.LayoutParams(-2,-2).apply { bottomMargin=dp(10) })
        val controls=LinearLayout(this).apply { gravity=Gravity.CENTER;setPadding(dp(16),dp(8),dp(16),dp(8));background=glass(46) }
        bottom.addView(controls,LinearLayout.LayoutParams(-1,dp(94)))
        val keyboard=icon("keyboard","Open chat"){toggleComposer()};controls.addView(keyboard,LinearLayout.LayoutParams(dp(60),dp(60)))
        controls.addView(Space(this),LinearLayout.LayoutParams(0,1,1f))
        mic=icon("mic","Start microphone",true){toggleMic()};controls.addView(mic,LinearLayout.LayoutParams(dp(76),dp(76)))
        controls.addView(Space(this),LinearLayout.LayoutParams(0,1,1f))
        mute=icon("muted","Mute microphone"){toggleMute()};controls.addView(mute,LinearLayout.LayoutParams(dp(60),dp(60)))
        chatRows=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(8),dp(8),dp(8),dp(8))}
        chatFeed=ScrollView(this).apply {addView(chatRows);background=glass(22);visibility=View.GONE;isFillViewport=true}
        bottom.addView(chatFeed,LinearLayout.LayoutParams(-1,dp(130)).apply{topMargin=dp(8)})
        composer=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;background=glass(22);setPadding(dp(6),dp(4),dp(6),dp(4));visibility=View.GONE }
        input=EditText(this).apply { hint="Talk to Yuki…";setTextColor(Color.WHITE);setHintTextColor(0xFFCBB9DB.toInt());background=null;setSingleLine(true);maxLines=1;imeOptions=EditorInfo.IME_ACTION_SEND;filters=arrayOf(android.text.InputFilter.LengthFilter(4000));setPadding(dp(10),dp(6),dp(10),dp(6)) }
        composer.addView(input,LinearLayout.LayoutParams(0,dp(52),1f));composer.addView(pill("Send",14f){send()})
        bottom.addView(composer,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) })
        input.setOnEditorActionListener { _,a,_ -> if(a==EditorInfo.IME_ACTION_SEND){send();true}else false }
        val reset=icon("reset","Reset camera"){js("window.yukiResetCamera?.()")};root.addView(reset,FrameLayout.LayoutParams(dp(52),dp(52),Gravity.END or Gravity.TOP).apply { topMargin=dp(91);rightMargin=dp(20) })
    }
    private fun voiceName():String = when(val name=YukiHimaChoice.get(this,scope)) {
        YukiHimaChoice.TINY->"Avni";else->name
    }
    private fun loadModel() {
        val uri=prefs.getString("model/$scope",null);selectedUri=uri;modelReady=false;vrmReady=false;disposeWeb();stage.removeAllViews()
        if(uri.isNullOrBlank()) { stage.addView(pill("Select your 3D Yuki\nVRM or GLB",16f){chooseModel()},FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));return }
        val source=Uri.parse(uri)
        val v=WebView(this).apply webView@ {
            setBackgroundColor(Color.TRANSPARENT);settings.javaScriptEnabled=true;settings.allowFileAccess=false;settings.allowContentAccess=false;settings.domStorageEnabled=false;settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            addJavascriptInterface(object { @JavascriptInterface fun event(raw:String) {
                if(raw.length>512)return
                handler.post { if(web!==this@webView || !validScope())return@post
                    val event=runCatching{JSONObject(raw)}.getOrNull()?:return@post
                    when(event.optString("type")){
                        "ready"->{modelReady=true;vrmReady=event.optString("kind")=="vrm";js("window.yukiPhase?.(${JSONObject.quote(latestPhase)})");if(lastMood!="neutral")react(lastMood,intensity);if(!vrmReady)subtitle.text="GLB preview • VRM needed for touch and motion commands"}
                        "touch"->{if(modelReady){stage.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);subtitle.text=when(event.optString("part")){"head"->"Yuki nods and smiles";"face"->"Yuki looks surprised";"hand","arm"->"Yuki waves back";"leg"->"Yuki steps back";else->"Yuki gives a little bow"}}}
                        "error"->{modelReady=false;subtitle.text="Avatar could not load. Select a self-contained VRM or GLB."}
                    }
                }
            }},"StageBridge")
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse {
                    val u=request.url
                    if(u.scheme=="https"&&u.host==HOST&&u.query==null)try{
                        val path=u.path.orEmpty()
                        if(path=="/avatar.vrm")return WebResourceResponse("model/gltf-binary",null,contentResolver.openInputStream(source))
                        if(path=="/stage.html")return WebResourceResponse("text/html","UTF-8",assets.open("yuki/stage.html"))
                        if(path=="/bundle.js")return WebResourceResponse("text/javascript","UTF-8",assets.open("yuki/bundle.js"))
                        if(Regex("^/motions/[a-z0-9-]+[.]vrma$").matches(path))return WebResourceResponse("model/gltf-binary",null,assets.open("yuki$path"))
                    }catch(_:Exception){}
                    return WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
                }
            }
        }
        web=v;stage.addView(v,FrameLayout.LayoutParams(-1,-1));v.loadUrl("https://$HOST/stage.html")
    }
    private fun disposeWeb(){web?.let{it.removeJavascriptInterface("StageBridge");it.stopLoading();stage.removeView(it);it.destroy()};web=null}
    private fun js(code:String,callback:((String)->Unit)?=null){web?.evaluateJavascript(code){value->callback?.invoke(value)}}
    private fun chooseModel(){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type="*/*";addCategory(Intent.CATEGORY_OPENABLE);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) },MODEL_PICK)}
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data); if(requestCode!=MODEL_PICK||resultCode!=RESULT_OK)return;val uri=data?.data?:return
        io.execute{val kind=runCatching{contentResolver.openInputStream(uri)?.use{YukiLocalModel.inspect(it)}}.getOrNull();handler.post{
            if(!validScope())return@post
            if(kind==null){subtitle.text="Select a valid self-contained VRM or GLB under 100 MB";return@post}
            runCatching{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);prefs.edit().putString("model/$scope",uri.toString()).putString("modelKind/$scope",kind).apply();loadModel();YukiService.instance?.reloadModel()}.onFailure{subtitle.text="Unable to save avatar access"}
        }}
    }
    internal fun setPhase(phase:String){latestPhase=phase;if(!::status.isInitialized)return;status.text=when(phase){"listening"->"●  Listening";"speaking"->"●  Speaking";"thinking","searching"->"●  Thinking";else->"●  Ready"};if(phase=="listening")subtitle.text="I’m listening…";js("window.yukiPhase?.(${JSONObject.quote(phase)})")}
    private fun react(mood:String,value:Double){lastMood=mood;intensity=value.coerceIn(0.0,1.0);js("window.yukiReaction?.(${JSONObject.quote(mood)},$intensity)")}
    private fun message(user:Boolean,value:String){
        if(::chatRows.isInitialized){val row=text(value.take(4000),14f).apply{gravity=if(user)Gravity.END else Gravity.START;setPadding(dp(10),dp(8),dp(10),dp(8));background=glass(16,user);setTextIsSelectable(true)};chatRows.addView(row,LinearLayout.LayoutParams(-2,-2).apply{gravity=if(user)Gravity.END else Gravity.START;bottomMargin=dp(5)});if(chatRows.childCount>24)chatRows.removeViewAt(0);chatFeed.post{chatFeed.fullScroll(View.FOCUS_DOWN)}}
        if(!user){subtitle.text=value.take(4000);subtitle.setOnClickListener { android.app.AlertDialog.Builder(this).setTitle("Yuki").setMessage(value.take(4000)).setPositiveButton("Close",null).show() }}}
    private fun playMotion(motion:String):Boolean { if(!vrmReady||!modelReady)return false;js("window.yukiStageMotion?.(${JSONObject.quote(motion)})");return true }
    private fun toggleComposer(){composer.visibility=if(composer.visibility==View.VISIBLE)View.GONE else View.VISIBLE;chatFeed.visibility=composer.visibility;val keyboard=getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager;if(composer.visibility==View.VISIBLE){input.requestFocus();keyboard.showSoftInput(input,InputMethodManager.SHOW_IMPLICIT)}else keyboard.hideSoftInputFromWindow(input.windowToken,0)}
    private fun send(){val value=input.text.toString().trim();if(value.isBlank())return;val command=YukiStageMotion.parse(value)
        if(command!=null){if(playMotion(command)){message(true,value);input.text.clear();message(false,"Yuki • $command")}else subtitle.text="Choose a VRM avatar first";return}
        withService{if(YukiService.instance?.stageSend(scope,value)==true){input.text.clear()}else subtitle.text="Yuki is busy. Your draft is kept."}
    }
    private fun toggleMic(){if(micActive){setMic(false);return};muted=false;withService{setMic(true)}}
    private fun toggleMute(){muted=!muted;if(muted)setMic(false);mute.setImageDrawable(YukiStageGlyph(if(muted)"mic" else "muted"));mute.contentDescription=if(muted)"Unmute microphone" else "Mute microphone"}
    private fun setMic(active:Boolean){micActive=active;mic.setImageDrawable(YukiStageGlyph(if(active)"end" else "mic"));mic.contentDescription=if(active)"End microphone" else "Start microphone";YukiService.instance?.stageMic(scope,active);if(!active)setPhase("idle")}
    private fun withService(action:()->Unit){if(!validScope()||!resumed)return
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){pending=action;requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),MIC_PERMISSION);return}
        if(YukiService.instance?.stageAvailable(scope)==true){action();return}
        val attempt=++serviceGeneration;subtitle.text="Starting Yuki…"
        runCatching{val i=Intent(this,YukiService::class.java);if(Build.VERSION.SDK_INT>=26)startForegroundService(i)else startService(i)}.onFailure{subtitle.text="Unable to start Yuki voice service";return}
        fun waitReady(count:Int){if(!resumed||attempt!=serviceGeneration||!validScope())return;if(YukiService.instance?.stageAvailable(scope)==true){action();return};if(count<35)handler.postDelayed({waitReady(count+1)},150)else subtitle.text="Voice service unavailable. Try again."};waitReady(0)
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){super.onRequestPermissionsResult(requestCode,permissions,grantResults);if(requestCode==MIC_PERMISSION){val task=pending;pending=null;if(grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED&&task!=null)handler.post{withService(task)}else subtitle.text="Microphone permission is needed for voice chat."}}
    override fun onResume(){super.onResume();if(!::stage.isInitialized||!validScope()){finish();return};resumed=true;current=this;web?.onResume();YukiService.instance?.stageEnter(scope);if(prefs.getString("model/$scope",null)!=selectedUri)loadModel()}
    override fun onStop(){resumed=false;serviceGeneration++;pending=null;if(current===this){current=null;YukiService.instance?.stageExit(scope)};micActive=false;if(::mic.isInitialized)mic.setImageDrawable(YukiStageGlyph("mic"));web?.onPause();super.onStop()}
    override fun onDestroy(){handler.removeCallbacksAndMessages(null);io.shutdownNow();if(::stage.isInitialized)disposeWeb();super.onDestroy()}
}
