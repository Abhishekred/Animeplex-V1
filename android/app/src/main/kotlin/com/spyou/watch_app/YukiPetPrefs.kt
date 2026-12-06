package com.spyou.watch_app

import android.content.Context
import com.spyou.watch_app.pet.NEVER_S
import com.spyou.watch_app.pet.PetTuning
import com.spyou.watch_app.pet.pack.PackLook
import org.json.JSONObject

/** Pet settings intentionally live apart from Yuki's conversation settings. */
internal data class YukiPetConfig(
    val nickname: String = "",
    val size: Int = 100,
    val palette: Int = 0,
    val option: Int = -1,
    val speech: Boolean = true,
    val bubbleTime: Int = 100,
    val activity: Int = 2,
    val power: Int = 1,
    val sleep: Int = 50,
    val effects: Boolean = true,
    val haptics: Boolean = true,
    val reactions: Boolean = true,
    val mirror: Boolean = false,
    val idleRoam: Boolean = true,
    val opacity: Int = 100,
    val speed: Int = 100,
    val workAnimation: Int = 1
) {
    fun tuning() = PetTuning(
        restAfterS = when(power){0->2f;2->15f;3->NEVER_S;else->5f},
        sleepAfterS = if(sleep == 0) NEVER_S else sleep.toFloat(),
        trickEvery = when(activity){0->0f;1->2f;3->.5f;else->1f},
        wander = false, // The outer overlay owns roaming and screen bounds.
        speech = speech, bubbleTime = bubbleTime / 100f,
        agentReact = reactions, haptics = haptics, effects = effects,
        idleFps = if(power == 0) 20 else 30, moveFps = if(power == 0) 30 else 60
    )
    fun packLook() = PackLook(look=palette, speed=speed/100f, mirror=mirror)
}

internal class YukiPetPrefs(context: Context, private val profile: String) {
    val prefs = context.getSharedPreferences("yuki", Context.MODE_PRIVATE)
    val selectionKey = "pet/$profile"
    private val configPrefix = "pet-config/$profile/"
    fun selection() = prefs.getString(selectionKey,"vrm")?.takeIf(::validId) ?: "vrm"
    fun selectPet(id: String) {
        if (validId(id)) prefs.edit().putString(selectionKey,id).apply()
    }
    fun isConfig(key: String?, id: String) = key == configPrefix+id
    fun config(id: String): YukiPetConfig {
        val o = runCatching { JSONObject(prefs.getString(configPrefix+id,"{}") ?: "{}") }.getOrElse { JSONObject() }
        return YukiPetConfig(
            nickname=o.optString("nickname").take(28),
            size=o.optInt("size",100).coerceIn(65,145),
            palette=o.optInt("palette").coerceIn(0,16),
            option=o.optInt("option",-1).coerceIn(-1,9),
            speech=o.optBoolean("speech",true),
            bubbleTime=o.optInt("bubbleTime",100).coerceIn(50,200),
            activity=o.optInt("activity",2).coerceIn(0,3),
            power=o.optInt("power",1).coerceIn(0,3),
            sleep=o.optInt("sleep",50).coerceIn(0,180),
            effects=o.optBoolean("effects",true),
            haptics=o.optBoolean("haptics",true),
            reactions=o.optBoolean("reactions",true),
            mirror=o.optBoolean("mirror"),
            idleRoam=o.optBoolean("idleRoam",true),
            opacity=o.optInt("opacity",100).coerceIn(35,100),
            speed=o.optInt("speed",100).coerceIn(50,150),
            workAnimation=o.optInt("workAnimation",1).coerceIn(0,2)
        )
    }
    fun put(id:String,c:YukiPetConfig) {
        if (!validId(id) || id=="vrm") return
        val o = JSONObject().put("nickname",c.nickname.trim().take(28)).put("size",c.size)
            .put("palette",c.palette).put("option",c.option).put("speech",c.speech).put("bubbleTime",c.bubbleTime)
            .put("activity",c.activity).put("power",c.power).put("sleep",c.sleep).put("effects",c.effects)
            .put("haptics",c.haptics).put("reactions",c.reactions).put("mirror",c.mirror)
            .put("idleRoam",c.idleRoam).put("opacity",c.opacity).put("speed",c.speed).put("workAnimation",c.workAnimation)
        prefs.edit().putString(configPrefix+id,o.toString()).apply()
    }
    fun reset(id:String) { prefs.edit().remove(configPrefix+id).apply() }
    /** Keep other profiles from referring to a pack removed from device-wide storage. */
    fun removePack(id: String) {
        val edit=prefs.edit()
        for ((key,value) in prefs.all) {
            if (key.startsWith("pet/") && value == id) edit.putString(key,"vrm")
            if (key.startsWith("pet-config/") && key.endsWith("/"+id)) edit.remove(key)
        }
        edit.apply()
    }
    companion object {
        const val PACK = "pack:"
        fun validId(id:String) = id=="vrm" || id in YukiPetView.kinds || (id.startsWith(PACK) &&
            Regex("[a-z0-9][a-z0-9_-]{0,63}").matches(id.removePrefix(PACK)))
    }
}
