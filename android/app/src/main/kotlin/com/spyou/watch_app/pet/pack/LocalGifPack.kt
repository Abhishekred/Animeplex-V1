package com.spyou.watch_app.pet.pack

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

/** User-selected GIFs are decoded offline and converted to the same bounded atlas format as ZIP packs. */
internal object LocalGifPack {
    suspend fun import(context:Context,uri:Uri,name:String):PetPacks.ImportResult = withContext(Dispatchers.IO) {
        val bytes=context.contentResolver.openInputStream(uri)?.use { PackImport.readCapped(it,8L*1024*1024,"GIF") }
            ?: throw PackError("storage","Could not open GIF")
        val stage=File(context.cacheDir,"gif-pet-"+UUID.randomUUID())
        if(!stage.mkdir()) throw PackError("storage","Could not prepare GIF")
        try {
            val (frames,delays)=PackGif.gif(bytes)
            try {
                val w=frames.first().width
                val h=frames.first().height
                val cols=min(frames.size,PackLimits.SHEET_SIDE/w)
                val rows=(frames.size+cols-1)/cols
                if(rows*h>PackLimits.SHEET_SIDE || cols.toLong()*w*rows*h*4>PackLimits.SHEET_DECODED)
                    throw PackError("frames","Use a smaller or shorter GIF")
                val sheet=Bitmap.createBitmap(cols*w,rows*h,Bitmap.Config.ARGB_8888)
                try {
                    val canvas=Canvas(sheet)
                    frames.forEachIndexed { i,b -> canvas.drawBitmap(b,(i%cols*w).toFloat(),(i/cols*h).toFloat(),null) }
                    File(stage,"idle.png").outputStream().use {
                        if(!sheet.compress(Bitmap.CompressFormat.PNG,100,it)) throw PackError("storage","Could not save GIF frames")
                    }
                } finally { sheet.recycle() }
                val title=name.trim().take(60).ifBlank { "GIF Pet" }
                // Logical art units are smaller than the source atlas's pixels for large GIFs.
                val scale=((maxOf(w,h)+127)/128).coerceAtLeast(1)
                val aw=w.toFloat()/scale
                val ah=h.toFloat()/scale
                val box=PBox(0f,0f,aw,ah).toJson()
                val json=JSONObject().put("schema",1).put("id","gif-"+UUID.randomUUID().toString().take(12))
                    .put("name",title).put("scale",scale).put("pixelArt",false)
                    .put("canvas",JSONObject().put("w",aw).put("h",ah))
                    .put("anchor",JSONObject().put("x",aw/2).put("baseline",ah))
                    .put("contentBox",box)
                    .put("states",JSONObject().put("idle",JSONArray().put("idle")))
                    .put("animations",JSONObject().put("idle",JSONObject().put("sheet","idle.png")
                        .put("frameW",w).put("frameH",h).put("cols",cols).put("box",box).put("loop",true)
                        .put("frames",JSONArray().apply {
                            delays.forEachIndexed { i,ms -> put(JSONObject().put("i",i).put("ms",ms.coerceIn(16,60_000))) }
                        })))
                PetPacks.importFolder(stage,json,"gif")
            } finally { frames.forEach { it.recycle() } }
        } finally { stage.deleteRecursively() }
    }
}
