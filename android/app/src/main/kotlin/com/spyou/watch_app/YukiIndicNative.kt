package com.spyou.watch_app
internal object YukiIndicNative {
    val available:Boolean by lazy { runCatching { System.loadLibrary("yuki_indic"); true }.getOrDefault(false) }
    external fun nativeWarm(path:String,threads:Int):Boolean
    external fun nativeRender(path:String,threads:Int,text:ByteArray,style:String,seed:Long,speed:Float):ByteArray?
}
