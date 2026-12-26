package com.spyou.watch_app

import android.graphics.*
import android.graphics.drawable.Drawable

/** Static translucent optical-glass treatment: cached shaders, no live bitmap blur. */
internal class YukiStageGlass(private val radius:Float,private val prominent:Boolean,private val density:Float):Drawable(){
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    private val outer=RectF();private val inner=RectF()
    private var fill:Shader?=null;private var rim:Shader?=null;private var sheen:Shader?=null
    override fun onBoundsChange(bounds:Rect){
        super.onBoundsChange(bounds);outer.set(bounds);outer.inset(.75f*density,.75f*density);inner.set(outer);inner.inset(1.65f*density,1.65f*density)
        val x=outer.left;val y=outer.top;val endY=outer.bottom.coerceAtLeast(y+1)
        fill=LinearGradient(x,y,outer.right,endY,if(prominent)intArrayOf(0xD6E4C9FA.toInt(),0x996A45B1.toInt(),0xB0845BCB.toInt(),0xD5C5AEEB.toInt())else intArrayOf(0x805D4675.toInt(),0x39372846,0x35221737,0x765D456F),floatArrayOf(0f,.27f,.65f,1f),Shader.TileMode.CLAMP)
        rim=LinearGradient(x,y,outer.right,endY,intArrayOf(0xF5FFF6FF.toInt(),0x88DBC1EF.toInt(),0x45C8B4DD,0xECD9C9F7.toInt()),floatArrayOf(0f,.23f,.55f,1f),Shader.TileMode.CLAMP)
        sheen=LinearGradient(x,y,x,endY,intArrayOf(0x36FFFFFF,0x09FFFFFF,0x00FFFFFF,0x1FC6A6F6),floatArrayOf(0f,.21f,.57f,1f),Shader.TileMode.CLAMP)
    }
    override fun draw(canvas:Canvas){
        if(outer.isEmpty)return
        val r=minOf(radius,outer.width()/2,outer.height()/2)
        pen.style=Paint.Style.FILL;pen.shader=fill;canvas.drawRoundRect(outer,r,r,pen)
        pen.shader=sheen;canvas.drawRoundRect(inner,(r-1.5f*density).coerceAtLeast(0f),(r-1.5f*density).coerceAtLeast(0f),pen)
        pen.style=Paint.Style.STROKE;pen.strokeWidth=1.1f*density;pen.shader=rim;canvas.drawRoundRect(outer,r,r,pen)
        pen.strokeWidth=.55f*density;pen.shader=null;pen.color=0x32FFFFFF;canvas.drawRoundRect(inner,(r-1.5f*density).coerceAtLeast(0f),(r-1.5f*density).coerceAtLeast(0f),pen)
        pen.style=Paint.Style.FILL;pen.color=Color.WHITE
    }
    override fun setAlpha(alpha:Int){pen.alpha=alpha;invalidateSelf()}
    override fun setColorFilter(colorFilter:ColorFilter?){pen.colorFilter=colorFilter;invalidateSelf()}
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
