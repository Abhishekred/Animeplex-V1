package com.spyou.watch_app

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView

/** Existing AnimePlex app icon; the loading overlay supplies the animation. */
class ZangetsuMarkView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : ImageView(context, attrs) {
    init {
        setImageResource(R.mipmap.ic_launcher_crescent)
        scaleType = ScaleType.FIT_CENTER
    }
}
