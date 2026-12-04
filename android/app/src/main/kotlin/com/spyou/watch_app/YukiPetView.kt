package com.spyou.watch_app

import android.content.Context
import android.graphics.Canvas
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.spyou.watch_app.pet.*
import kotlin.math.*

/** Draws the original GPL AntiGem pet art into the existing native Yuki overlay. */
internal class YukiPetView(ctx:Context):View(ctx) {
    companion object { val kinds=YukiPetFallbackView.kinds }
    private val fallback=YukiPetFallbackView(ctx)
    private val power=ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val scope=CanvasDrawScope()
    private var sim=PetSim(1f)
    private var kind="gemmy"
    private var palette=0
    private var previous=0L
    private var stopped=false
    private var failed=false
    private var phaseName="idle"
    private var dragX=0f
    private var dragY=0f
    private var walking=false
    private var rest=false
    private val wake=Runnable { if(!stopped&&isAttachedToWindow)invalidate() }
    private fun art(d:Float):PetArt=when(kind){
        "kitsu"->KitsuArt(d,palette,3)
        "frost"->FrostArt(d,palette,true)
        "beep"->BeepArt(d,palette)
        "mochi"->MochiArt(d,palette,true)
        "cinder"->CinderArt(d,palette)
        "mist"->MistArt(d,palette)
        "lotl"->LotlArt(d,palette)
        else->GemmyArt(d,palette)
    }
    private fun reset(){
        val d=max(.1f,min(width/105f,height/135f))
        sim=PetSim(d).apply{
            art=this@YukiPetView.art(d)
            boundsW=width.toFloat();boundsH=height.toFloat()
            x=width/2f;y=height/2f;greet=false
            tuning=PetTuning(wander=false,speech=false)
            hapticLight={performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)}
        }
        rest=false;previous=0;invalidate()
    }
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){super.onSizeChanged(w,h,ow,oh);fallback.layout(0,0,w,h);reset();phase(phaseName)}
    private fun active(){if(rest){sim.endRest();rest=false};previous=0;sim.poke();removeCallbacks(wake);invalidate()}
    fun select(id:String){if(!kinds.containsKey(id))return;kind=id;palette=0;fallback.select(id);reset();contentDescription=kinds[id]}
    fun recolor(){palette=(palette+1)%4;sim.art=art(sim.d);active()}
    fun special(){sim.special();active();fallback.reaction("excited",.8)}
    fun dance(){sim.dance();active();fallback.reaction("dance",.8)}
    fun phase(value:String){phaseName=value;fallback.phase(value);active();sim.setAgentWorking(value=="thinking"||value=="searching"||value=="speaking");if(value=="listening")sim.setMood(Mood.SURPRISED,1.4f)}
    fun reaction(value:String,strength:Double){
        fallback.reaction(value,strength);active()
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
    fun poke(){fallback.poke();active();sim.onPress();sim.onTap()}
    fun treat(){fallback.treat();active();sim.treat()}
    fun walk(on:Boolean,direction:Int){fallback.walk(on,direction);active();walking=on;if(on){sim.legs.vel=direction*8f;sim.tilt.vel=direction*8f}}
    fun bonk(){fallback.bonk();active();sim.dizzy()}
    fun drag(on:Boolean,x:Float,y:Float){
        fallback.drag(on,x,y);active()
        if(on&&!sim.held){sim.onDragStart();dragX=0f;dragY=0f}
        if(on){
            sim.onDrag((x-dragX)*sim.d*15f,(y-dragY)*sim.d*15f);dragX=x;dragY=y
            sim.tilt.v=x*15f
        }else if(sim.held)sim.onDragEnd(0f,0f)
    }
    fun stop(){stopped=true;fallback.stop();removeCallbacks(wake)}
    override fun onAttachedToWindow(){super.onAttachedToWindow();stopped=false;active()}
    override fun onDetachedFromWindow(){removeCallbacks(wake);super.onDetachedFromWindow()}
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
            removeCallbacks(wake)
            val saver=power.isPowerSaveMode||(android.os.Build.VERSION.SDK_INT>=29&&power.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE)
            if(sim.canDeepRest()&&!walking&&phaseName=="idle"){
                sim.beginRest();rest=true;postDelayed(wake,sim.msUntilNextWake().coerceIn(100L,5000L))
            }else postDelayed(wake,if(saver)250L else if(sim.held||walking)16L else 33L)
        }catch(e:Exception){failed=true;android.util.Log.w("YukiPetView","Original renderer failed; using local fallback",e);invalidate()}
    }
}
