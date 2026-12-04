package com.spyou.watch_app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import kotlin.math.*

/**
 * Independent lightweight Canvas adaptation of the interactive pet concept in
 * AntiGem (SantoshKurmi and contributors, GPL-3.0). No coding-agent, networking,
 * external assets or Compose dependency. Uses the existing Yuki event stream.
 */
internal class YukiPetFallbackView(ctx:Context):View(ctx) {
    companion object {
        val kinds=linkedMapOf("gemmy" to "Gemmy (gem)", "kitsu" to "Kitsu (fox)",
            "frost" to "Frost (bear)", "beep" to "Beep (robot)", "mochi" to "Mochi (cat)",
            "cinder" to "Cinder (dragon)", "mist" to "Mist (ghost)", "lotl" to "Lotl (axolotl)")
    }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val path=Path()
    private val power=ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private var kind="gemmy"
    private var phase="idle"
    private var mood="neutral"
    private var intensity=.75
    private var moodEnd=0L
    private var touched=SystemClock.uptimeMillis()
    private var birth=touched
    private var trickAt=touched+18000
    private var trickEnd=0L
    private var treatEnd=0L
    private var walking=false
    private var dir=1
    private var held=false
    private var leanX=0f
    private var leanY=0f
    private var lastDrag=0L
    private var turns=0
    private var lastDx=0f
    private var lastDy=0f
    private var stopped=false
    private var blinkAt=touched+2800
    private var blinkEnd=0L
    private val wake=Runnable { if(!stopped && isAttachedToWindow) invalidate() }

    fun select(id:String) {
        if(!kinds.containsKey(id))return
        kind=id; mood="neutral";moodEnd=0;phase="idle";walking=false;held=false
        leanX=0f;leanY=0f;trickEnd=0;treatEnd=0;poke()
        contentDescription=kinds[id]
    }
    fun phase(value:String){phase=value;pokeClock();invalidate()}
    fun reaction(value:String,strength:Double) {
        mood=value; intensity=strength.coerceIn(0.0,1.0); val now=SystemClock.uptimeMillis()
        moodEnd=now+when(value){"neutral"->0L;"dance"->16000L;"sleep"->18000L;"sad","cry","sleepy"->8000L;else->6000L}
        pokeClock();invalidate()
    }
    fun poke(){pokeClock(); if(phase=="idle")reaction("happy",.55) else invalidate()}
    private fun pokeClock(){touched=SystemClock.uptimeMillis();trickAt=touched+18000;removeCallbacks(wake)}
    fun treat(){treatEnd=SystemClock.uptimeMillis()+3200;reaction("love",.9)}
    fun walk(on:Boolean,direction:Int){walking=on;if(direction!=0)dir=direction;invalidate()}
    fun bonk(){reaction("dizzy",.7)}
    fun drag(on:Boolean,x:Float,y:Float){
        val now=SystemClock.uptimeMillis()
        if(on&&!held){turns=0;lastDrag=now;lastDx=0f;lastDy=0f}
        if(on){
            val dx=x-lastDx;val dy=y-lastDy
            if(now-lastDrag<140 && (abs(dx)+abs(dy))>.28f && (dx*leanX+dy*leanY)<0)turns++
            lastDx=x;lastDy=y;lastDrag=now
        } else if(turns>=3)reaction("dizzy",.9)
        held=on;leanX=x;leanY=y;pokeClock();invalidate()
    }
    fun stop(){stopped=true;removeCallbacks(wake)}
    override fun onAttachedToWindow(){super.onAttachedToWindow();stopped=false;invalidate()}
    override fun onDetachedFromWindow(){removeCallbacks(wake);super.onDetachedFromWindow()}

    private fun color(hex:String)=Color.parseColor(hex)
    private fun fill(c:Int){paint.color=c;paint.style=Paint.Style.FILL}
    private fun oval(c:Canvas,x:Float,y:Float,rx:Float,ry:Float,col:Int){
        fill(col);c.drawOval(x-rx,y-ry,x+rx,y+ry,paint)
    }
    private fun line(c:Canvas,x:Float,y:Float,x2:Float,y2:Float,col:Int,width:Float=3f){
        paint.color=col;paint.style=Paint.Style.STROKE;paint.strokeWidth=width;paint.strokeCap=Paint.Cap.ROUND
        c.drawLine(x,y,x2,y2,paint);paint.style=Paint.Style.FILL
    }
    private fun poly(c:Canvas,col:Int,vararg points:Float){
        path.reset();path.moveTo(points[0],points[1]);var i=2
        while(i+1<points.size){path.lineTo(points[i],points[i+1]);i+=2}
        path.close();fill(col);c.drawPath(path,paint)
    }
    private fun heart(c:Canvas,x:Float,y:Float,scale:Float,col:Int){
        c.save();c.translate(x,y);c.scale(scale,scale)
        path.reset();path.moveTo(0f,8f);path.cubicTo(-20f,-5f,-9f,-16f,0f,-7f);path.cubicTo(9f,-16f,20f,-5f,0f,8f);path.close()
        fill(col);c.drawPath(path,paint);c.restore()
    }
    private fun round(c:Canvas,l:Float,t:Float,r:Float,b:Float,radius:Float,col:Int){fill(col);c.drawRoundRect(l,t,r,b,radius,radius,paint)}
    override fun onDraw(c:Canvas){
        super.onDraw(c)
        if(stopped||width<=0||height<=0)return
        val now=SystemClock.uptimeMillis()
        val saver=power.isPowerSaveMode || (android.os.Build.VERSION.SDK_INT>=29 && power.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE)
        if(now>=moodEnd)mood="neutral"
        if(now>=blinkAt){blinkEnd=now+140;blinkAt=now+2800+(now%1800)}
        if(now>=trickAt&&phase=="idle"&&!held&&!walking&&now-touched<50000){trickEnd=now+1900;trickAt=now+22000}
        val sleeping=(mood=="sleep"||mood=="sleepy"||(phase=="idle"&&now-touched>50000))&&!held&&!walking
        val lively=!saver&&(held||walking||phase!="idle"||mood!="neutral"||now<trickEnd||now<treatEnd||now-touched<5000)
        val t=(now-birth)/1000f
        val bounce=if(!lively)0f else if(walking)abs(sin(t*9))*7 else if(now<trickEnd||mood=="dance"||mood=="excited")abs(sin(t*7))*12 else sin(t*3)*2.2f
        val scale=min(width/132f,height/174f)
        c.save();c.translate(width/2f,height/2f);c.scale(scale,scale)
        oval(c,0f,55f,36f,7f,0x33333344)
        c.translate(0f,-bounce)
        val tilt=when{held->leanX*19f;mood=="dizzy"&&lively->sin(t*12)*14f;walking->dir*3f;else->0f}
        c.rotate(tilt)
        val body=when(kind){"kitsu"->0xffffad65.toInt();"frost"->0xffe7f4ff.toInt();"beep"->0xff91b9d9.toInt();"mochi"->0xffffd5a4.toInt();"cinder"->0xff83d6a6.toInt();"mist"->0xffc0b5ff.toInt();"lotl"->0xffffa5c8.toInt();else->0xffad92f7.toInt()}
        val edge=0xff343047.toInt();val light=0xfffdf4ff.toInt()
        when(kind){
            "gemmy"->{poly(c,body,-38f,-12f,-21f,-40f,21f,-40f,38f,-12f,0f,43f);poly(c,0xffd7c7ff.toInt(),-38f,-12f,-21f,-40f,0f,-12f,0f,43f);poly(c,0xff8470c8.toInt(),38f,-12f,21f,-40f,0f,-12f,0f,43f);poly(c,0xffeee3ff.toInt(),-21f,-40f,21f,-40f,0f,-12f)}
            "beep"->{line(c,0f,-37f,0f,-51f,edge);oval(c,0f,-53f,5f,5f,0xff78e8f5.toInt());round(c,-34f,-38f,34f,25f,13f,body);round(c,-26f,-25f,26f,15f,9f,0xffd9f6ff.toInt());round(c,-25f,24f,25f,43f,8f,body);oval(c,-41f,-8f,7f,13f,body);oval(c,41f,-8f,7f,13f,body)}
            "mist"->{path.reset();path.moveTo(-36f,32f);path.cubicTo(-47f,-50f,47f,-50f,36f,32f);path.quadTo(27f,45f,18f,33f);path.quadTo(7f,47f,-3f,34f);path.quadTo(-18f,47f,-36f,32f);path.close();fill(body);c.drawPath(path,paint)}
            else->{
                when(kind){
                    "kitsu","mochi"->{poly(c,body,-34f,-16f,-34f,-49f,-10f,-32f);poly(c,body,34f,-16f,34f,-49f,10f,-32f);poly(c,0xffffc2cc.toInt(),-29f,-24f,-29f,-40f,-16f,-31f);poly(c,0xffffc2cc.toInt(),29f,-24f,29f,-40f,16f,-31f);oval(c,37f,28f,13f,22f,body)}
                    "frost"->{oval(c,-24f,-34f,13f,13f,body);oval(c,24f,-34f,13f,13f,body);oval(c,-24f,-34f,6f,6f,0xffa4c7e4.toInt());oval(c,24f,-34f,6f,6f,0xffa4c7e4.toInt())}
                    "cinder"->{poly(c,0xff539a79.toInt(),-23f,-24f,-29f,-49f,-5f,-33f);poly(c,0xff539a79.toInt(),23f,-24f,29f,-49f,5f,-33f);poly(c,0xff65b98c.toInt(),-27f,8f,-51f,-5f,-40f,27f,-22f,28f);poly(c,0xff65b98c.toInt(),27f,8f,51f,-5f,40f,27f,22f,28f)}
                    "lotl"->{for(i in 0..2){val yy=-26f+i*14f;line(c,-28f,yy,-48f,yy-9f,0xffed78b6.toInt(),6f);line(c,28f,yy,48f,yy-9f,0xffed78b6.toInt(),6f)}}
                }
                oval(c,0f,22f,29f,24f,body);oval(c,0f,-6f,37f,33f,body)
                oval(c,0f,17f,22f,15f,light)
                oval(c,-17f,42f,12f,7f,body);oval(c,17f,42f,12f,7f,body)
            }
        }
        val eyeY=-9f
        val closed=sleeping||now<blinkEnd||mood=="laugh"
        for(side in listOf(-1f,1f)){
            val ex=side*13f
            if(mood=="love"||mood=="caring")heart(c,ex,eyeY,.48f,0xffe94f91.toInt())
            else if(closed)line(c,ex-5,eyeY,ex+5,eyeY,edge)
            else if(mood=="dizzy"){line(c,ex-4,eyeY-4,ex+4,eyeY+4,edge);line(c,ex+4,eyeY-4,ex-4,eyeY+4,edge)}
            else {oval(c,ex,eyeY,4.8f,if(mood=="surprised")8f else 6.4f,edge);oval(c,ex-1.5f,eyeY-2,1.3f,1.3f,Color.WHITE)}
            if(mood=="angry")line(c,ex-5,eyeY-11-side*3,ex+5,eyeY-11+side*3,edge)
            if(mood=="sad"||mood=="cry")oval(c,ex,eyeY+9f,2.6f,5f,0xff75c9ff.toInt())
            if(mood in listOf("love","happy","caring","shy"))oval(c,side*22f,3f,6f,3f,0x99ff83ad.toInt())
        }
        if(phase=="speaking"||mood=="surprised"||mood=="laugh")oval(c,0f,9f,5f,if(lively)3f+abs(sin(t*13))*4f else 4f,edge)
        else{
            paint.color=edge;paint.style=Paint.Style.STROKE;paint.strokeWidth=2.7f;paint.strokeCap=Paint.Cap.ROUND
            if(mood=="sad"||mood=="angry"||mood=="cry")c.drawArc(-6f,8f,6f,18f,200f,140f,false,paint)
            else c.drawArc(-6f,1f,6f,12f,15f,150f,false,paint)
            paint.style=Paint.Style.FILL
        }
        c.restore()
        c.save();c.translate(width/2f,height/2f);c.scale(scale,scale)
        when{
            sleeping->{fill(0xffc4bbff.toInt());paint.textSize=15f;c.drawText("z Z",25f,-48f,paint)}
            mood=="love"||mood=="caring"->{for(i in 0..2){val a=i*2.1f+t*1.6f;heart(c,cos(a)*43,-41f+sin(a)*13,.48f,0xffff79af.toInt())}}
            mood=="dizzy"->{for(i in 0..2){val a=t*5+i*2.1f;oval(c,cos(a)*34,-46f+sin(a)*8,3f,3f,0xffffd76a.toInt())}}
            phase=="thinking"||phase=="searching"->{for(i in 0..2)oval(c,-10f+i*10f,-49f,2.5f+(if(lively)abs(sin(t*5+i)) else 0f),2.5f,0xffa8d8ff.toInt())}
            mood=="angry"->{line(c,25f,-42f,35f,-33f,0xffff5b69.toInt());line(c,35f,-42f,25f,-33f,0xffff5b69.toInt())}
        }
        if(now<treatEnd){heart(c,0f,-56f,.75f,0xffffb368.toInt())}
        c.restore()
        removeCallbacks(wake)
        if(lively)postInvalidateDelayed(if(held||walking)16 else 33)
        else {
            val nextTrick=if(!sleeping&&phase=="idle"&&trickAt>now)trickAt-now else 5000L
            val nextBlink=if(now<blinkEnd)blinkEnd-now else blinkAt-now
            postDelayed(wake,minOf(5000L,maxOf(140L,nextBlink),maxOf(140L,nextTrick)))
        }
    }
}
