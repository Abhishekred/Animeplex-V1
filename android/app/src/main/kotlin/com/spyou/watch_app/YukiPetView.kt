package com.spyou.watch_app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.spyou.watch_app.pet.*
import com.spyou.watch_app.pet.pack.*
import kotlin.math.*

/** Draws the original GPL AntiGem pet art into the existing native Yuki overlay. */
internal class YukiPetView(ctx:Context,private val preview:Boolean=false):View(ctx) {
    companion object { val kinds=YukiPetFallbackView.kinds }
    private val fallback=YukiPetFallbackView(ctx)
    private val power=ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val scope=CanvasDrawScope()
    private var sim=PetSim(1f)
    private var kind="gemmy"
    private var config=YukiPetConfig()
    private var pack:LoadedPack?=null
    private val density=resources.displayMetrics.density
    private val textPaint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color=0xfffaf5ff.toInt();textSize=12f*density }
    private val bubblePaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0xeb342445.toInt() }
    private var bubbleText=""
    private var bubbleWidth=0
    private var bubbleInput=""
    private var bubbleLayout:StaticLayout?=null
    init { PackPower.start(ctx) }
    private var previous=0L
    private var stopped=false
    private var failed=false
    private var phaseName="idle"
    private var dragX=0f
    private var dragY=0f
    private var walking=false
    private var walkDirection=0
    private var rest=false
    private val wake=Runnable { if(!stopped&&isAttachedToWindow)invalidate() }
    private fun art(d:Float):PetArt=pack?.let { SpritePetArt(d,it,config.packLook(),config.workAnimation,live=!preview,activity={phaseName},roamDirection={walkDirection},onWake={if(!stopped && isAttachedToWindow)invalidate()}) } ?: when(kind){
        "kitsu"->KitsuArt(d,config.palette.coerceIn(0,3),config.option.takeIf { it in listOf(1,3,5,7,9) } ?: 9)
        "frost"->FrostArt(d,config.palette.coerceIn(0,3),config.option!=0)
        "beep"->BeepArt(d,config.palette.coerceIn(0,3))
        "mochi"->MochiArt(d,config.palette.coerceIn(0,3),config.option!=0)
        "cinder"->CinderArt(d,config.palette.coerceIn(0,3))
        "mist"->MistArt(d,config.palette.coerceIn(0,3))
        "lotl"->LotlArt(d,config.palette.coerceIn(0,3))
        else->GemmyArt(d,config.palette.coerceIn(0,3))
    }
    private fun reset(){
        sim.art=null
        val d=max(.1f,min(width/105f,height/135f))*(config.size/100f)
        sim=PetSim(d).apply{
            art=this@YukiPetView.art(d)
            boundsW=width.toFloat();boundsH=height.toFloat()
            x=width/2f;y=height/2f;greet=false
            tuning=config.tuning()
            lines=PetLines(config.nickname.ifBlank { pack?.manifest?.name ?: kinds[kind].orEmpty() },pack?.manifest?.ext?.lines.orEmpty(),kind,config.option!=0,pack?.manifest?.ext?.specialLine.orEmpty())
            hapticLight={performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)}
            hapticStrong={performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)}
        }
        alpha=config.opacity/100f
        rest=false;previous=0;invalidate()
    }
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){super.onSizeChanged(w,h,ow,oh);fallback.layout(0,0,w,h);reset();phase(phaseName)}
    private fun active(){if(rest){sim.endRest();rest=false};previous=0;sim.poke();removeCallbacks(wake);invalidate()}
    fun select(id:String, settings:YukiPetConfig){
        if(!YukiPetPrefs.validId(id) || id=="vrm")return
        kind=id
        config=settings
        pack=if(id.startsWith(YukiPetPrefs.PACK)) PetPacks.load(id.removePrefix(YukiPetPrefs.PACK)) else null
        failed=false
        fallback.select(if(id in kinds) id else "gemmy")
        reset()
        phase(phaseName)
        contentDescription=settings.nickname.ifBlank { pack?.manifest?.name ?: kinds[id] ?: "Pet" }
    }
    fun speakName(){active();sim.sayName()}
    fun special(){sim.special();active();fallback.reaction("excited",.8)}
    fun dance(){sim.dance();active();fallback.reaction("dance",.8)}
    fun phase(value:String){phaseName=value;fallback.phase(value);active();sim.setAgentWorking(value=="thinking"||value=="searching"||value=="speaking");if(value=="listening")sim.setMood(Mood.SURPRISED,1.4f)}
    fun reaction(value:String,strength:Double){
        fallback.reaction(value,strength);active()
        if(!config.reactions)return
        val dur=if(value=="sleep")18f else if(value=="dance")16f else 6f
        when(value){
            "dance"->sim.dance()
            "sleep","sleepy"->sim.nap()
            "greeting","goodbye"->sim.waveHello()
            "angry"->sim.angry()
            "dizzy","confused"->sim.dizzy()
            "love","caring","shy"->{sim.setMood(Mood.LOVE,dur);sim.burst(P_HEART,5)}
            "happy","laugh","excited"->{sim.setMood(Mood.HAPPY,dur);sim.jump(200f);sim.burst(P_SPARKLE,4)}
            "sad","cry","scared","surprised"->sim.setMood(Mood.SURPRISED,dur)
            "thinking","bored"->sim.setMood(Mood.THINKING,dur)
            else->sim.setMood(Mood.NORMAL,0f)
        }
    }
    fun poke(localX:Float=width/2f){fallback.poke();active();sim.onPress(if(localX<width/2f) -1 else 1);sim.onTap()}
    fun treat(){fallback.treat();active();sim.treat()}
    fun walk(on:Boolean,direction:Int){fallback.walk(on,direction);active();walking=on;walkDirection=if(on) direction else 0;if(on){sim.legs.vel=direction*8f;sim.tilt.vel=direction*8f}}
    fun bonk(){fallback.bonk();active();sim.dizzy()}
    fun drag(on:Boolean,x:Float,y:Float){
        fallback.drag(on,x,y);active()
        if(on&&!sim.held){sim.onDragStart();dragX=0f;dragY=0f}
        if(on){
            sim.onDrag((x-dragX)*sim.d*15f,(y-dragY)*sim.d*15f);dragX=x;dragY=y
            sim.tilt.v=x*15f
        }else if(sim.held)sim.onDragEnd(0f,0f)
    }
    fun stop(){stopped=true;fallback.stop();sim.art=null;removeCallbacks(wake)}
    override fun onAttachedToWindow(){super.onAttachedToWindow();stopped=false;if(sim.art==null)reset();active()}
    override fun onDetachedFromWindow(){removeCallbacks(wake);sim.art=null;super.onDetachedFromWindow()}
    private fun drawSpeech(canvas:Canvas) {
        if(!sim.speechVisible)return
        if(sim.speechText!=bubbleInput){
            bubbleInput=sim.speechText
            bubbleText=bubbleInput.replace(Regex("[\\p{Cc}]+")," ").take(84).trim()
            bubbleLayout=null
        }
        val v=bubbleText
        if(v.isEmpty())return
        val pad=7f*density
        val maxW=(width-pad*4).toInt().coerceAtLeast(1)
        val tw=kotlin.math.ceil(textPaint.measureText(v)).toInt().coerceIn(1,maxW)
        if(bubbleLayout==null || tw!=bubbleWidth){
            bubbleWidth=tw
            bubbleLayout=StaticLayout.Builder.obtain(v,0,v.length,textPaint,tw)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END).build()
        }
        val l=bubbleLayout?:return
        val x=(width-tw)/2f
        val top=max(pad,min(height*.09f,height-l.height-pad*2))
        canvas.drawRoundRect(x-pad,top-pad/2,x+tw+pad,top+l.height+pad/2,pad,pad,bubblePaint)
        canvas.save();canvas.translate(x,top);l.draw(canvas);canvas.restore()
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(stopped||width<=0||height<=0)return
        if(failed){fallback.draw(canvas);postInvalidateDelayed(60);return}
        try{
            val now=SystemClock.uptimeMillis()
            if(rest){sim.endRest();rest=false;previous=0}
            var dt=if(previous==0L)1f/60f else ((now-previous)/1000f).coerceIn(0f,.1f)
            previous=now
            // Window movement remains owned by YukiOverlay, not the original fullscreen pet host.
            sim.x=width/2f;sim.y=height/2f;sim.vx=0f;sim.vy=0f
            while(dt>.0005f){val h=min(dt,1f/60f);sim.step(h);dt-=h}
            if(phaseName=="speaking")sim.mouthOpen=.2f+abs(sin(sim.time*13f))*.65f
            if(walking)sim.hop=-abs(sin(sim.time*9f))*sim.d*3f
            sim.x=width/2f;sim.y=height/2f
            val a=sim.art?:return
            scope.draw(Density(resources.displayMetrics.density),LayoutDirection.Ltr,androidx.compose.ui.graphics.Canvas(canvas),Size(width.toFloat(),height.toFloat())){drawPet(sim,a)}
            drawSpeech(canvas)
            removeCallbacks(wake)
            val saver=power.isPowerSaveMode||(android.os.Build.VERSION.SDK_INT>=29&&power.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE)
            if(sim.canDeepRest()&&!walking&&phaseName=="idle"){
                sim.beginRest();rest=true;postDelayed(wake,sim.msUntilNextWake().coerceIn(if(saver) 250L else if(pack!=null) 16L else 100L,5000L))
            }else {
                val fps=if(sim.held||walking||phaseName!="idle")sim.tuning.moveFps else sim.tuning.idleFps
                postDelayed(wake,if(saver) 250L else (1000L/fps.coerceAtLeast(1)))
            }
        }catch(e:Exception){failed=true;android.util.Log.w("YukiPetView","Original renderer failed; using local fallback",e);invalidate()}
    }
}
