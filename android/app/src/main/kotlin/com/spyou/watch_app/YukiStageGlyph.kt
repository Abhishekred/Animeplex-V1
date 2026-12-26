package com.spyou.watch_app

import android.graphics.*
import android.graphics.drawable.Drawable

/** Lightweight white line icons; no added resource or image engine. */
internal class YukiStageGlyph(private val kind:String):Drawable() {
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE;strokeWidth=1.8f;style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND }
    override fun draw(canvas:Canvas) {
        canvas.save();canvas.translate(bounds.left.toFloat(),bounds.top.toFloat());canvas.scale(bounds.width()/24f,bounds.height()/24f)
        when(kind){
            "keyboard" -> {canvas.drawRoundRect(2f,5f,22f,19f,3f,3f,pen);for(y in listOf(9f,12f))for(x in 5..19 step 3)canvas.drawPoint(x.toFloat(),y,pen);canvas.drawLine(8f,15.5f,16f,15.5f,pen)}
            "back" -> {canvas.drawLine(15f,5f,8f,12f,pen);canvas.drawLine(8f,12f,15f,19f,pen)}
            "reset" -> {canvas.drawArc(4f,4f,20f,20f,-80f,299f,false,pen);canvas.drawLine(20f,3f,20f,10f,pen);canvas.drawLine(20f,10f,13f,10f,pen)}
            "avatar" -> {canvas.drawCircle(12f,8f,4f,pen);canvas.drawRoundRect(5f,14f,19f,22f,4f,4f,pen)}
            "end" -> {pen.style=Paint.Style.FILL;canvas.drawRoundRect(6f,6f,18f,18f,3f,3f,pen);pen.style=Paint.Style.STROKE}
            else -> {canvas.drawRoundRect(9f,2f,15f,14f,3f,3f,pen);canvas.drawArc(5f,5f,19f,18f,0f,180f,false,pen);canvas.drawLine(12f,18f,12f,22f,pen);canvas.drawLine(9f,22f,15f,22f,pen);if(kind=="muted")canvas.drawLine(2f,2f,22f,22f,pen)}
        }
        canvas.restore()
    }
    override fun setAlpha(alpha:Int){pen.alpha=alpha;invalidateSelf()}
    override fun setColorFilter(filter:ColorFilter?){pen.colorFilter=filter;invalidateSelf()}
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
