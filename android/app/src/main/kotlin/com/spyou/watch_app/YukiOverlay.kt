package com.spyou.watch_app

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import com.spyou.watch_app.pet.pack.PetPacks
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect

/** One model surface moves between the floating companion and its chat header. */
internal class YukiOverlay(
    private val ctx: Context, private val originalAvatar: View, private val name: String,
    private val scope: String, private val onTap: () -> Unit,
    private val onSend: (String) -> Boolean, private val stageOnly:Boolean=false
) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("yuki", Context.MODE_PRIVATE)
    private val root = FrameLayout(ctx)
    private val w get() = ctx.resources.displayMetrics.widthPixels
    private val h get() = ctx.resources.displayMetrics.heightPixels
    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).roundToInt()
    private val params = WindowManager.LayoutParams(dp(132),dp(208),
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE }
    private fun clampX(x: Int) = x.coerceIn(0,(w-dp(132)).coerceAtLeast(0))
    private fun clampY(y: Int) = y.coerceIn(0,(h-dp(208)-dp(32)).coerceAtLeast(0))
    private var x = clampX(prefs.getInt("x/$scope", w-dp(140)))
    private var y = clampY(prefs.getInt("y/$scope", dp(105)))
    private var roam = prefs.getBoolean("roam/$scope",true)
    private var anim: ValueAnimator? = null
    private var chip: View? = null
    private var expanded = false
    private var stageOpen=false
    private var column: LinearLayout? = null
    private var scroll: ScrollView? = null
    private var rememberChat = prefs.getBoolean("remember/$scope",false)
    private val entries = mutableListOf<Pair<Boolean,String>>().apply {
        if(rememberChat) runCatching {
            val saved=org.json.JSONArray(prefs.getString("history/$scope","[]"))
            for(i in maxOf(0,saved.length()-60) until saved.length()) {
                val row=saved.optJSONObject(i)?:continue
                add(row.optBoolean("user") to row.optString("text").take(4000))
            }
        }
    }
    private var chatInput:EditText?=null
    fun isChatOpen()=expanded
    private fun persistHistory() {
        if(!rememberChat)return
        val rows=org.json.JSONArray()
        entries.takeLast(60).forEach { (user,text)->rows.put(org.json.JSONObject().put("user",user).put("text",text.take(4000))) }
        prefs.edit().putString("history/$scope",rows.toString()).apply()
    }
    private fun focusComposer(showKeyboard:Boolean=false) {
        val input=chatInput?:return
        if(!expanded||closed||!input.isAttachedToWindow)return
        input.requestFocus()
        if(showKeyboard)(ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(input,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }
    private var closed = false
    private val petPrefs = YukiPetPrefs(ctx,scope).also { PetPacks.init(ctx) }
    private val pet = YukiPetView(ctx)
    private var petKind = petPrefs.selection()
    private var petConfig = petPrefs.config(petKind)
    private var avatar: View = if(petKind=="vrm") originalAvatar else pet.apply { select(petKind,petConfig) }
    private val petUi = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var characterChip:TextView?=null
    private val petListener = SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(!closed) when {
            key==petPrefs.selectionKey -> switchAvatar(petPrefs.selection())
            petPrefs.isConfig(key,petKind) -> applyPetConfig()
        }
    }
    private var lastMood="neutral"
    private var lastIntensity=.75
    private var touchHandler: View.OnTouchListener?=null
    private var petFling: ValueAnimator?=null
    private var characterDialog:android.app.AlertDialog?=null
    private fun trackRaw(tracker:VelocityTracker?,e:MotionEvent) {
        if(tracker==null)return
        val raw=MotionEvent.obtain(e);raw.setLocation(e.rawX,e.rawY);tracker.addMovement(raw);raw.recycle()
    }
    private fun js(code: String) { (avatar as? WebView)?.evaluateJavascript(code,null) }
    private fun petName(kind:String):String = if(kind=="vrm") "3D Yuki" else petPrefs.config(kind).nickname.ifBlank {
        YukiPetView.kinds[kind] ?: PetPacks.info(kind.removePrefix(YukiPetPrefs.PACK))?.name ?: "Picture pet"
    }
    private fun applyPetConfig() {
        petConfig=petPrefs.config(petKind)
        if(avatar===pet) {
            if(!petConfig.idleRoam)pause()
            pet.select(petKind,petConfig)
            if(reactionUntil>android.os.SystemClock.elapsedRealtime())pet.reaction(lastMood,lastIntensity)
            if(!expanded && petConfig.idleRoam)later(12000)
        }
        characterChip?.text="Character: "+petName(petKind)
    }
    private fun applySettingsVisibility(open:Boolean) {
        if(closed||stageOnly)return
        val hidden=open||stageOpen
        // A full-screen overlay would otherwise cover the native settings Activity
        // and picker. Keep the view tree intact so the composer draft survives.
        val normal=WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        params.flags=normal or (if(hidden || !expanded) WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE else 0) or
            (if(hidden) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0)
        root.visibility=if(hidden) View.INVISIBLE else View.VISIBLE
        runCatching { wm.updateViewLayout(root,params) }
        if(hidden)pause() else if(!expanded)later(12000)
    }
    fun setStageOpen(open:Boolean) {
        stageOpen=open
        if(stageOnly)return
        applySettingsVisibility(YukiPetSettingsActivity.onTop.value)
        if(open){handler.removeCallbacks(careCheck);(originalAvatar as? WebView)?.onPause()} else {if(avatar===originalAvatar)(originalAvatar as? WebView)?.onResume();scheduleCare()}
    }
    private fun openPetSettings() {
        val intent=Intent(ctx,YukiPetSettingsActivity::class.java)
            .putExtra(YukiPetSettingsActivity.PROFILE,scope)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching{ctx.startActivity(intent)}.onFailure { Toast.makeText(ctx,"Could not open Pet settings",Toast.LENGTH_SHORT).show() }
    }
    private fun chooseAvatar() {
        if(closed || characterDialog?.isShowing==true)return
        val ids=listOf("vrm")+YukiPetView.kinds.keys+PetPacks.packs.value.map { YukiPetPrefs.PACK+it.id }
        val labels=ids.map(::petName)
        val menu=LinearLayout(ctx).apply { orientation=LinearLayout.VERTICAL }
        val scroller=ScrollView(ctx).apply { addView(menu) }
        val dialog=android.app.AlertDialog.Builder(ctx).setTitle("Assistant character").setView(scroller)
            .setNegativeButton("Cancel",null).create()
        for(i in ids.indices) menu.addView(pill((if(ids[i]==petKind) "✓ " else "")+labels[i]) {
            switchAvatar(ids[i]); dialog.dismiss(); focusComposer()
        })
        if(petKind!="vrm") {
            menu.addView(pill("Give treat") { pet.treat(); dialog.dismiss(); focusComposer() })
            menu.addView(pill("Change color") {
                val count=if(petKind in YukiPetView.kinds) 4 else
                    (PetPacks.info(petKind.removePrefix(YukiPetPrefs.PACK))?.looks?.size ?: 0)+1
                petPrefs.put(petKind,petConfig.copy(palette=(petConfig.palette+1)%count))
                dialog.dismiss();focusComposer()
            })
            menu.addView(pill("Special move") { pet.special(); dialog.dismiss(); focusComposer() })
            menu.addView(pill("Dance") { pet.dance(); dialog.dismiss(); focusComposer() })
        }
        menu.addView(pill("Pet settings & custom packs") { dialog.dismiss();openPetSettings() })
        dialog.window?.setType(if(Build.VERSION.SDK_INT>=26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE)
        characterDialog=dialog
        dialog.setOnDismissListener { if(characterDialog===dialog)characterDialog=null }
        runCatching { dialog.show() }.onFailure { characterDialog=null }
    }
    private fun switchAvatar(kind:String) {
        if(closed || kind==petKind || !YukiPetPrefs.validId(kind))return
        pause()
        val parent=avatar.parent as? ViewGroup ?: return
        val index=parent.indexOfChild(avatar)
        val lp=avatar.layoutParams
        parent.removeView(avatar)
        (avatar as? WebView)?.onPause()
        petKind=kind
        petPrefs.selectPet(kind)
        petConfig=petPrefs.config(kind)
        avatar=if(kind=="vrm") originalAvatar else pet.apply { select(kind,petConfig) }
        characterChip?.text="Character: "+petName(kind)
        avatar.setOnTouchListener(touchHandler)
        parent.addView(avatar,index,lp)
        (avatar as? WebView)?.onResume()
        if(avatar===pet) { pet.phase(phaseName); if(reactionUntil>android.os.SystemClock.elapsedRealtime()) pet.reaction(lastMood,lastIntensity) }
        else { js("window.yukiPhase?.('$phaseName')"); if(reactionUntil>android.os.SystemClock.elapsedRealtime()) js("window.yukiReaction?.('$lastMood',$lastIntensity)") }
        if(!expanded)later(12000)
    }
    private var phaseName = "idle"
    private var careEnabled = prefs.getBoolean("care/$scope",true)
    private var lastCare = 0L
    private var careIndex = 0
    private val careCheck = object : Runnable {
        override fun run() {
            if(closed || stageOpen || !expanded || !careEnabled) return
            val now=android.os.SystemClock.elapsedRealtime()
            if(phaseName=="idle" && now-lastCare>=300000L) {
                val notes=listOf("आज खाना समय पर खाया? 😊","थोड़ा पानी पी लेना 💧","आज का दिन कैसा चल रहा है?","अगर थक गए हो तो थोड़ा आराम कर लो।")
                add(false,notes[careIndex++ % notes.size]); reaction("caring"); lastCare=now
            }
            handler.postDelayed(this,60000L)
        }
    }
    private fun scheduleCare() { handler.removeCallbacks(careCheck); if(careEnabled && expanded && !closed) handler.postDelayed(careCheck,300000L) }
    private var reactionUntil = 0L
    private val indicator = label("",12f).apply { background=bg("#B032293B",12); setPadding(dp(8),dp(4),dp(8),dp(4)); visibility=View.GONE }
    fun phase(value: String) {
        if (closed || value !in listOf("idle","listening","thinking","speaking","searching")) return
        val changed = phaseName != value
        phaseName=value
        YukiStageActivity.phase(scope,value)
        if(changed) { js("window.yukiPhase?.('$value')"); if(avatar===pet) pet.phase(value) }
        indicator.text=when(value){"listening"->"सुन रही हूँ";"thinking"->"सोच रही हूँ";"speaking"->"बोल रही हूँ";"searching"->"फ़िल्म ढूँढ रही हूँ…";else->""}
        indicator.visibility=if(value=="idle") View.GONE else View.VISIBLE
        // Idle recognition errors can repeat every few seconds. Do not keep
        // postponing the stroll while the phase is already idle.
        if(changed) { if(value=="idle") later(6500) else pause() }
    }
    fun talk(on:Boolean) = phase(if(on) "speaking" else "idle")
    fun reaction(value:String,intensity:Double=.75) {
        if(closed || value !in listOf("neutral","happy","sad","angry","love","caring","sleepy","sleep","surprised","laugh","cry","confused","shy","scared","thinking","bored","excited","dance","greeting","goodbye")) return
        pause()
        val duration = when(value) { "dance" -> 16000L; "sleep" -> 18000L; "sleepy","cry","sad" -> 8000L; "neutral" -> 0L; else -> 6000L }
        reactionUntil = android.os.SystemClock.elapsedRealtime()+duration
        lastMood=value; lastIntensity=intensity.takeIf{it.isFinite()}?.coerceIn(0.0,1.0)?:.75
        YukiStageActivity.reaction(scope,value,lastIntensity)
        if(avatar===pet) pet.reaction(value,lastIntensity)
        js("window.yukiReaction?.('$value',${intensity.takeIf{it.isFinite()}?.coerceIn(0.0,1.0)?:.75})")
        if(phaseName=="idle") later(6500)
    }
    private fun label(value: String, size: Float) = TextView(ctx).apply {
        text = value; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
    }
    private fun bg(color: String, radius: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color)); cornerRadius = dp(radius).toFloat()
    }
    private fun pill(value: String, action: () -> Unit) = label(value,14f).apply {
        background = bg("#573F78",18); setPadding(dp(15),dp(7),dp(15),dp(7))
        setOnClickListener { action() }
    }
    private val stroll = Runnable { walk() }
    init {
        root.addView(avatar, FrameLayout.LayoutParams(-1,-1))
        root.addView(indicator,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        params.x=x; params.y=y; if(!stageOnly)wm.addView(root,params)
        prefs.registerOnSharedPreferenceChangeListener(petListener)
        petUi.launch { YukiPetSettingsActivity.onTop.collect(::applySettingsVisibility) }
        petUi.launch {
            PetPacks.version.drop(1).collect {
                val id=petKind.removePrefix(YukiPetPrefs.PACK)
                if(!closed && petKind.startsWith(YukiPetPrefs.PACK) && PetPacks.info(id)!=null) applyPetConfig()
            }
        }
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        val taps = GestureDetector(ctx,object: GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!expanded && !closed) { onTap() }; return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean { if (!closed) bubble(); return true }
            override fun onLongPress(e:MotionEvent) { if(!closed&&!expanded)chooseAvatar() }
        })
        var downX=0f; var downY=0f; var startX=0; var startY=0; var drag=false
        var tracker:VelocityTracker?=null
        touchHandler = View.OnTouchListener { _,e ->
            if (expanded) return@OnTouchListener false
            when(e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pause(); tracker?.recycle(); tracker=VelocityTracker.obtain(); trackRaw(tracker,e); if(avatar===pet) pet.poke(e.x); downX=e.rawX; downY=e.rawY; startX=x; startY=y; drag=false; taps.onTouchEvent(e)
                }
                MotionEvent.ACTION_MOVE -> {
                    trackRaw(tracker,e)
                    val dx=e.rawX-downX; val dy=e.rawY-downY
                    if (!drag && (abs(dx)>slop || abs(dy)>slop)) {
                        drag=true; hideChip(); js("window.yukiDrag?.(true,0,0)"); if(avatar===pet)pet.drag(true,0f,0f)
                        val cancel=MotionEvent.obtain(e); cancel.action=MotionEvent.ACTION_CANCEL; taps.onTouchEvent(cancel); cancel.recycle()
                    }
                    if (drag) {
                        move(startX+dx.toInt(),startY+dy.toInt())
                        val leanX=(dx/dp(100).toFloat()).coerceIn(-1f,1f)
                        val leanY=(dy/dp(100).toFloat()).coerceIn(-1f,1f)
                        js("window.yukiDrag?.(true,$leanX,$leanY)"); if(avatar===pet)pet.drag(true,leanX,leanY)
                    } else taps.onTouchEvent(e)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (drag) {
                        js("window.yukiDrag?.(false,0,0)")
                        if(avatar===pet) {
                            pet.drag(false,0f,0f)
                            if(e.actionMasked==MotionEvent.ACTION_UP) {
                                trackRaw(tracker,e); tracker?.computeCurrentVelocity(1000)
                                flingPet(tracker?.xVelocity?:0f,tracker?.yVelocity?:0f)
                            }
                        }
                        prefs.edit().putInt("x/$scope",x).putInt("y/$scope",y).apply()
                    } else taps.onTouchEvent(e)
                    tracker?.recycle(); tracker=null
                    later(20000)
                }
            }
            true
        }
        avatar.setOnTouchListener(touchHandler)
        if(avatar!==originalAvatar) (originalAvatar as? WebView)?.onPause()
        later(12000)
    }
    private fun flingPet(vx:Float,vy:Float) {
        if(kotlin.math.hypot(vx,vy)<dp(650))return
        val limit=dp(2500).toFloat()
        var dx=vx.coerceIn(-limit,limit); var dy=vy.coerceIn(-limit,limit)
        var px=x.toFloat(); var py=y.toFloat(); var last=0L
        pet.reaction("excited",.8)
        petFling?.cancel()
        petFling=ValueAnimator.ofFloat(0f,1f).apply {
            duration=850
            interpolator=android.view.animation.LinearInterpolator()
            addUpdateListener { a ->
                val time=a.currentPlayTime; val dt=((time-last)/1000f).coerceIn(0f,.05f); last=time
                px+=dx*dt;py+=dy*dt
                val cx=clampX(px.roundToInt());val cy=clampY(py.roundToInt())
                if(cx!=px.roundToInt()){dx=-dx*.58f;px=cx.toFloat();pet.bonk()}
                if(cy!=py.roundToInt()){dy=-dy*.58f;py=cy.toFloat();pet.bonk()}
                val friction=kotlin.math.exp(-4.5f*dt);dx*=friction;dy*=friction
                if(!closed&&!expanded)move(cx,cy)
                if(a.animatedFraction>=1f){prefs.edit().putInt("x/$scope",x).putInt("y/$scope",y).apply();petFling=null}
            };start()
        }
    }
    private fun move(nx:Int,ny:Int) {
        x=clampX(nx); y=clampY(ny); params.x=x; params.y=y; wm.updateViewLayout(root,params)
    }
    private fun later(delay:Long) {
        handler.removeCallbacks(stroll)
        if (!stageOnly && !stageOpen && roam && !YukiPetSettingsActivity.onTop.value && (avatar!==pet || petConfig.idleRoam) && !expanded && chip==null && !closed && phaseName=="idle") {
            val remaining=(reactionUntil-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            handler.postDelayed(stroll,maxOf(delay,remaining+800L))
        }
    }
    private fun pause() { handler.removeCallbacks(stroll); anim?.cancel(); anim=null; petFling?.cancel();petFling=null; js("window.walk?.(false,0)"); if(avatar===pet)pet.walk(false,0) }
    private fun walk() {
        if (stageOnly || stageOpen || closed || expanded || !roam || (avatar===pet && !petConfig.idleRoam) || !root.isShown || phaseName!="idle") { later(12000); return }
        val fromX=x; val fromY=y
        val toX=clampX(x + (if (x<w/2) 1 else -1)*dp(Random.nextInt(55,145)))
        val toY=fromY
        if(abs(toX-fromX)<dp(8)) { later(9000); return }
        val distanceDp=abs(toX-fromX).toDouble()/ctx.resources.displayMetrics.density
        val travelMs=(distanceDp/58.0*1000).toLong().coerceIn(950L,4500L)
        val speed=(distanceDp*1000/travelMs).roundToInt()
        val direction=if(toX>=x) 1 else -1
        js("window.walk?.(true,$direction,$speed)"); if(avatar===pet)pet.walk(true,direction)
        // Give the model time to turn before translating its overlay.
        anim=ValueAnimator.ofFloat(0f,1f).apply {
            startDelay=300L
            duration=travelMs
            interpolator=android.view.animation.LinearInterpolator()
            addUpdateListener {
                val t=it.animatedValue as Float
                move(fromX+((toX-fromX)*t).toInt(),fromY)
                if(t>=1f){ js("window.walk?.(false,0)"); if(avatar===pet)pet.walk(false,0); later(Random.nextLong(7500L,14500L)) }
            }; start()
        }
    }
    private val dismissChip=Runnable { hideChip(); later(12000) }
    private fun hideChip(){ handler.removeCallbacks(dismissChip); chip?.let(root::removeView); chip=null }
    private fun bubble() {
        pause(); hideChip()
        chip=pill("बातचीत  ↗") { openChat() }.also {
            root.addView(it,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END))
        }; handler.postDelayed(dismissChip,8000)
    }
    private fun openChat() {
        hideChip(); pause(); expanded=true; root.removeAllViews()
        params.width=-1; params.height=-1; params.x=0; params.y=0
        applySettingsVisibility(YukiPetSettingsActivity.onTop.value)
        val panel=LinearLayout(ctx).apply {
            orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(12),dp(16),dp(12))
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0xff342445.toInt(),0xff14121b.toInt()))
        }; root.addView(panel)
        val bar=LinearLayout(ctx).apply { gravity=Gravity.CENTER_VERTICAL }
        panel.addView(bar)
        bar.addView(label(name,22f).apply { typeface=Typeface.DEFAULT_BOLD; gravity=Gravity.START },LinearLayout.LayoutParams(0,-2,1f))
        val toggle=pill(if(roam) "घूमना चालू" else "घूमना बंद") {}
        toggle.setOnClickListener { roam=!roam; toggle.text=if(roam) "घूमना चालू" else "घूमना बंद"; prefs.edit().putBoolean("roam/$scope",roam).apply() }
        bar.addView(toggle); bar.addView(pill("बंद करें") { collapse() })
        val careBar=LinearLayout(ctx).apply { gravity=Gravity.CENTER_VERTICAL }
        panel.addView(careBar)
        val care=pill(if(careEnabled) "Care: ON" else "Care: OFF") {}
        care.setOnClickListener { careEnabled=!careEnabled; prefs.edit().putBoolean("care/$scope",careEnabled).apply(); care.text=if(careEnabled) "Care: ON" else "Care: OFF"; scheduleCare() }
        careBar.addView(care)
        val memory=pill(if(rememberChat) "Memory ON" else "Memory OFF") {}
        memory.setOnClickListener {
            rememberChat=!rememberChat
            prefs.edit().putBoolean("remember/$scope",rememberChat).apply()
            if(rememberChat) persistHistory() else prefs.edit().remove("history/$scope").apply()
            memory.text=if(rememberChat) "Memory ON" else "Memory OFF"
            focusComposer()
        }
        careBar.addView(memory)
        panel.addView(pill("Privacy & memory help") {
            android.app.AlertDialog.Builder(ctx).setTitle("Yuki privacy").setMessage("Online chat uses cloud AI processing. Avoid sharing passwords, tokens or sensitive details. Local chat history and account memory are separate. Type show memory, memory off, or clear memory to manage account memory. Optional automatic preferences: memory auto on / off. Optional security counts: diagnostics info / on / off. Diagnostics do not store chat text or audio. To explicitly share a selected problematic reply with authorized support admins, type report info. Use share report: followed by a short non-sensitive excerpt. Use report delete to remove your reports.").setPositiveButton("OK",null).create().apply {
                window?.setType(if(android.os.Build.VERSION.SDK_INT>=26) android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else android.view.WindowManager.LayoutParams.TYPE_PHONE)
                show()
            }
        })
        careBar.addView(pill("Clear chat") { entries.clear(); prefs.edit().remove("history/$scope").apply(); column?.removeAllViews(); focusComposer() })
        val character=pill("Character: "+petName(petKind)) { chooseAvatar() }
        characterChip=character
        panel.addView(character)
        scheduleCare()
        panel.addView(avatar,LinearLayout.LayoutParams(-1,dp(174)))
        panel.addView(indicator,LinearLayout.LayoutParams(-1,-2))
        val list=LinearLayout(ctx).apply { orientation=LinearLayout.VERTICAL }
        val feed=ScrollView(ctx).apply { isFocusable=false; isFocusableInTouchMode=false; descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS; addView(list) }; column=list; scroll=feed
        panel.addView(feed,LinearLayout.LayoutParams(-1,0,1f))
        entries.forEach { draw(it.first,it.second) }
        if(entries.isEmpty()) draw(false,"Hey! मैं $name हूँ 😊 आज तुम्हारा दिन कैसा रहा?")
        val input=EditText(ctx).apply {
            hint="$name से बात करें"; setTextColor(Color.WHITE); setHintTextColor(0xffb7aabd.toInt())
            background=bg("#32293B",20); setPadding(dp(12),dp(8),dp(12),dp(8))
            setSingleLine(false); maxLines=4; inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; imeOptions=EditorInfo.IME_ACTION_SEND
            filters=arrayOf(android.text.InputFilter.LengthFilter(4000))
        }
        val compose=LinearLayout(ctx).apply { gravity=Gravity.CENTER_VERTICAL }
        panel.addView(compose); compose.addView(input,LinearLayout.LayoutParams(0,-2,1f))
        chatInput=input
        fun send(){ val message=input.text.toString().trim(); if(message.isNotEmpty()){ if(onSend(message)) input.setText("") else Toast.makeText(ctx,"Yuki is replying — your draft is kept.",Toast.LENGTH_SHORT).show(); focusComposer(true) } }
        compose.addView(pill("बोलें") { onTap() })
        compose.addView(pill("भेजें") { send() }.apply { isFocusable=false; isFocusableInTouchMode=false })
        input.setOnEditorActionListener { _,a,_ -> if(a==EditorInfo.IME_ACTION_SEND){send();true}else false }
        root.isFocusableInTouchMode=false
        input.isFocusableInTouchMode=true
        input.requestFocus()
        input.postDelayed({
            if(expanded && !closed && input.isAttachedToWindow) {
                input.requestFocus()
                (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .showSoftInput(input,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        },180)
        root.setOnKeyListener { _,key,e -> if(key==KeyEvent.KEYCODE_BACK && e.action==KeyEvent.ACTION_UP){collapse();true}else false }
    }
    fun history() = entries.takeLast(24).toList()
    fun forgetLastUser() { if(entries.lastOrNull()?.first == true) entries.removeAt(entries.lastIndex) }
    fun localReply(text:String) { YukiStageActivity.message(scope,false,text); if(expanded) draw(false,text) }
    fun add(user:Boolean,text:String) { YukiStageActivity.message(scope,user,text); if(user) lastCare=android.os.SystemClock.elapsedRealtime(); entries.add(user to text); if(entries.size>60) entries.removeAt(0); if(!user) persistHistory(); if(expanded) draw(user,text) }
    private fun draw(user:Boolean,text:String){
        column?.addView(label(text,16f).apply {
            gravity=Gravity.START; background=bg(if(user) "#624875" else "#332D3F",13)
            setPadding(dp(12),dp(9),dp(12),dp(9)); setTextIsSelectable(false); isFocusable=false; isFocusableInTouchMode=false
        },LinearLayout.LayoutParams(-2,-2).apply { gravity=if(user) Gravity.END else Gravity.START; bottomMargin=dp(7) })
        scroll?.post { scroll?.let { feed -> feed.scrollTo(0,(column?.height?:0).coerceAtLeast(0)) } }
    }
    fun collapse() {
        if(!expanded) return
        handler.removeCallbacks(careCheck)
        root.findFocus()?.let { focused -> (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(focused.windowToken,0) }
        (avatar.parent as? ViewGroup)?.removeView(avatar)
        root.removeAllViews(); root.setOnKeyListener(null); expanded=false; column=null; scroll=null; chatInput=null; characterChip=null
        applySettingsVisibility(YukiPetSettingsActivity.onTop.value)
        params.width=dp(132); params.height=dp(208); root.addView(avatar,FrameLayout.LayoutParams(-1,-1))
        (indicator.parent as? ViewGroup)?.removeView(indicator)
        root.addView(indicator,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        move(x,y); later(12000)
    }
    fun close(){closed=true; prefs.unregisterOnSharedPreferenceChangeListener(petListener); petUi.cancel(); characterChip=null; characterDialog?.dismiss();characterDialog=null; pause(); handler.removeCallbacksAndMessages(null); if(!stageOnly)runCatching{wm.removeView(root)}; (avatar.parent as? ViewGroup)?.removeView(avatar); (originalAvatar as? WebView)?.destroy(); pet.stop()}
}
