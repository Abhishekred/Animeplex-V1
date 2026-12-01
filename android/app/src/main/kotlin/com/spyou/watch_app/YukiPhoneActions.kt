package com.spyou.watch_app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraCharacteristics
import java.util.Locale

/** Explicit local commands only; never execute model-generated device actions. */
internal class YukiPhoneActions(private val ctx: Context) {
    private fun open(intent: Intent): Boolean = runCatching {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)
    private fun panel(action: String, label: String): String =
        if(open(Intent(action))) "$label की settings खोल दी हैं। वहाँ से बदल लो।"
        else "$label की settings अभी नहीं खुल पाईं।"
    private val apps = mapOf(
        "whatsapp" to "com.whatsapp", "व्हाट्सऐप" to "com.whatsapp", "व्हाट्सएप" to "com.whatsapp",
        "youtube" to "com.google.android.youtube", "यूट्यूब" to "com.google.android.youtube",
        "instagram" to "com.instagram.android", "telegram" to "org.telegram.messenger",
        "chrome" to "com.android.chrome", "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps", "animeplex" to ctx.packageName
    )
    private fun launchApp(label: String): String {
        val packageName = apps[label] ?: runCatching {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            ctx.packageManager.queryIntentActivities(launcher,0).filter {
                it.loadLabel(ctx.packageManager).toString().equals(label,true)
            }.map { it.activityInfo.packageName }.distinct().singleOrNull()
        }.getOrNull()
        if(packageName == null) return "$label नाम का ऐप नहीं मिला।"
        val launch = ctx.packageManager.getLaunchIntentForPackage(packageName)
        return if(launch != null && open(launch)) "$label खोल दिया।" else "$label अभी नहीं खुल पाया।"
    }
    fun handle(raw: String): String? {
        val p = raw.trim().lowercase(Locale.ROOT).replace(Regex("[?!।]+$"),"").trim()
        fun has(vararg keys:String)=keys.any { p.contains(it) }
        fun onOff()=has(" on"," off","चालू","बंद","enable","disable","ऑन","ऑफ")
        if((has("battery","बैटरी") && has("kitni","kitna","percent","status","check","level","कितनी","कितना","देख","बताओ","प्रतिशत","चार्ज")) || p in setOf("battery","बैटरी")){
            val battery=ctx.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level=battery?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)?:-1
            val scale=battery?.getIntExtra(BatteryManager.EXTRA_SCALE,-1)?:-1
            val charging=(battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)?:0)!=0
            return if(level>=0&&scale>0) "बैटरी "+(level*100/scale)+"% है। "+(if(charging) "चार्ज हो रही है।" else "") else "बैटरी का status नहीं मिला।"
        }
        if(p in setOf("time","time batao","kitna time hua","समय बताओ","टाइम बताओ","अभी कितना बजा है"))
            return "अभी "+java.text.SimpleDateFormat("h:mm a",Locale.forLanguageTag("en-IN")).format(java.util.Date())+" बज रहे हैं।"
        if(has("storage","स्टोरेज")&&has("check","free","kitna","कितना","बताओ")){
            val gb=StatFs(Environment.getDataDirectory().path).availableBytes/1073741824.0
            return "लगभग "+String.format(Locale.US,"%.1f",gb)+" GB खाली है।"
        }
        if(has("wifi","wi-fi","वाईफाई","वाई फाई") && (onOff()||has("settings","सेटिंग")))
            return panel(if(Build.VERSION.SDK_INT>=29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS,"Wi-Fi")
        if(has("mobile data","internet","इंटरनेट","मोबाइल डेटा","data on","data off","नेट चालू","नेट बंद","नेट ऑन","नेट ऑफ") && (onOff()||has("settings","सेटिंग")))
            return panel(if(Build.VERSION.SDK_INT>=29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS,"Internet")
        if(has("bluetooth","ब्लूटूथ","ब्लुटूथ") && (onOff()||has("settings","सेटिंग"))) return panel(Settings.ACTION_BLUETOOTH_SETTINGS,"Bluetooth")
        if(has("hotspot","हॉटस्पॉट") && onOff()) return panel(Settings.ACTION_WIRELESS_SETTINGS,"Hotspot")
        if(has("brightness","ब्राइटनेस","रोशनी")&&has("कम","ज्यादा","बढ़ा","low","high","kam","badha","increase","decrease","settings")) return panel(Settings.ACTION_DISPLAY_SETTINGS,"Brightness")
        if(has("silent mode","silent karo","साइलेंट","रिंगटोन","do not disturb")) return panel(Settings.ACTION_SOUND_SETTINGS,"Sound")
        if(has("volume","वॉल्यूम","आवाज़")&&has("कम","बढ़ा","kam","badha","increase","decrease","up","down","mute","म्यूट")){
            val audio=ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val direction=when{has("mute","म्यूट")->AudioManager.ADJUST_MUTE;has("कम","kam","decrease","down")->AudioManager.ADJUST_LOWER;else->AudioManager.ADJUST_RAISE}
            return if(runCatching{audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,direction,AudioManager.FLAG_SHOW_UI)}.isSuccess) "Media volume बदल दिया।" else "Volume नहीं बदल पाई।"
        }
        if(has("flashlight","torch","टॉर्च","फ्लैशलाइट")&&onOff()){
            val enabled=!has(" off","बंद","disable","ऑफ")
            val ok=runCatching{
                val manager=ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val id=manager.cameraIdList.first { manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE)==true }
                manager.setTorchMode(id,enabled)
            }.isSuccess
            return if(ok) "टॉर्च "+(if(enabled) "चालू" else "बंद")+" कर दी।" else "टॉर्च नहीं बदल पाई। Camera permission या device status जाँच लो।"
        }
        val call=Regex("^(?:call|dial|कॉल करो|फोन करो|फ़ोन करो)\\s+([+0-9 ()-]{3,25})$").matchEntire(p)
            ?:Regex("^([+0-9 ()-]{3,25})\\s+(?:ko call karo|par call karo|पर कॉल करो)$").matchEntire(p)
        if(call!=null){
            val number=call.groupValues[1].replace(Regex("[^+0-9]"),"")
            return if(open(Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",number,null)))) "Dialer खोल दिया। कॉल करने से पहले नंबर देख लो।" else "Dialer नहीं खुल पाया।"
        }
        if(p in setOf("call karo","call","phone kholo","कॉल करो","फोन खोलो","contacts kholo","contacts open karo","कॉन्टैक्ट खोलो"))
            return if(open(Intent(Intent.ACTION_DIAL))) "Dialer खोल दिया। नंबर या contact चुन लो।" else "Dialer नहीं खुल पाया।"
        val msg=Regex("^(?:whatsapp|व्हाट्सऐप|व्हाट्सएप)\\s+([+0-9]{8,16})\\s*[:：]\\s*(.{1,500})$",RegexOption.IGNORE_CASE).matchEntire(raw.trim())
        if(msg!=null){
            val number=msg.groupValues[1].removePrefix("+")
            val url=Uri.parse("https://wa.me/"+number).buildUpon().appendQueryParameter("text",msg.groupValues[2]).build()
            val intent=Intent(Intent.ACTION_VIEW,url).setPackage("com.whatsapp")
            return if(open(intent)) "WhatsApp में message तैयार है। पढ़कर Send दबा देना।" else "WhatsApp नहीं खुल पाया।"
        }
        if(has("notification","नोटिफिकेशन")&&has("access","permission","enable","चालू","अनुमति")) return panel(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,"Notification access")
        if((has("notification","नोटिफिकेशन") || has("whatsapp","व्हाट्सऐप","व्हाट्सएप")&&has("message","msg","मैसेज")) && has("read","padho","पढ़","बताओ")) {
            return YukiNotifications.latest(has("whatsapp","व्हाट्सऐप","व्हाट्सएप")) ?: "Notification access पहले Android settings में चालू करो।"
        }
        if(has("whatsapp","व्हाट्सऐप","व्हाट्सएप")&&has("message","msg","मैसेज","read","send","भेज","पढ़"))
            return if(has("read","पढ़")) "WhatsApp message access अभी उपलब्ध नहीं है।" else "Message बनाने के लिए लिखो: WhatsApp, country code वाला नंबर, colon और message।"
        val app=Regex("^(?:open|खोलो)\\s+(.+?)(?:\\s+app)?$").matchEntire(p)
            ?:Regex("^(.+?)\\s+(?:open karo|open kar|kholo|khol do|खोलो|खोल दो|ओपन करो)$").matchEntire(p)
        if(app!=null)return launchApp(app.groupValues[1].trim().removeSuffix(" app"))
        return null
    }
}
