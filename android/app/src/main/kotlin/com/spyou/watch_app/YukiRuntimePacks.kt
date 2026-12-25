package com.spyou.watch_app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Runtime descriptors are part of the signed APK, never supplied by the network. */
internal object YukiRuntimePacks {
    data class Entry(val bytes:Long,val sha:String)
    data class Runtime(val pack:YukiExtraVoicePacks.Pack,val entries:Map<String,Entry>)
    private var parsed:Map<String,Runtime>?=null
    private val verified=mutableSetOf<String>()
    @Synchronized private fun all(c:Context):Map<String,Runtime>{
        parsed?.let{return it}
        val json=JSONObject(c.assets.open("yuki_runtime_manifest.json").bufferedReader().use{it.readText()})
        val result=mutableMapOf<String,Runtime>()
        for(id in listOf("hima","onnx-common","mithi","laghu","phonon")){
            val obj=json.getJSONObject(id)
            val items=obj.getJSONObject("files")
            val entries=items.keys().asSequence().associateWith { key ->
                check(key.split('/').none{it.isEmpty()||it=="."||it==".."}&&!key.contains('\\'))
                val e=items.getJSONObject(key);Entry(e.getLong("bytes"),e.getString("sha256"))
            }
            val pack=YukiExtraVoicePacks.Pack("runtime-"+id,
                when(id){"hima"->"Anaya runtime";"onnx-common"->"Shared Mehak / Tara runtime";"mithi"->"Mehak runtime";"laghu"->"Tara runtime";else->"Siya runtime"},
                obj.getString("name"),obj.getLong("bytes"),obj.getString("sha256"),entries.keys,"Pinned open-source runtime")
            result[id]=Runtime(pack,entries)
        }
        parsed=result.toMap()
        return result
    }
    fun needed(c:Context,engine:String):List<Runtime>{
        val ids=when(engine) {
            "hima"->listOf("hima")
            "mithi"->listOf("onnx-common","mithi")
            "laghu"->listOf("onnx-common","laghu")
            "phonon"->listOf("phonon")
            else->emptyList()
        }
        if(ids.isEmpty()) return emptyList()
        val all=all(c)
        return ids.map{all.getValue(it)}
    }
    fun sizesMatch(c:Context,p:YukiExtraVoicePacks.Pack):Boolean=runCatching{
        val r=all(c).values.first{it.pack.id==p.id}
        r.entries.all{(path,e)->File(YukiExtraVoicePacks.root(c,p),path).length()==e.bytes}
    }.getOrDefault(false)
    fun installed(c:Context,r:Runtime)=YukiExtraVoicePacks.installed(c,r.pack)
    fun available(c:Context,engine:String)=runCatching{needed(c,engine).all{installed(c,it)}}.getOrDefault(false)
    fun missing(c:Context,engine:String):List<Runtime> = runCatching{needed(c,engine).filterNot{installed(c,it)}}.getOrElse{emptyList()}
    /** The embedded shell calls only these version-pinned, archive-verified runtime files. */
    fun open(c:Context,engine:String,path:String):InputStream{
        val r=needed(c,engine).firstOrNull{path in it.entries}?:error("Unlisted runtime path")
        val e=r.entries.getValue(path)
        val file=File(YukiExtraVoicePacks.root(c,r.pack),path)
        check(installed(c,r)&&file.length()==e.bytes)
        // Verify each file before first execution in this process. All files live under app-private storage.
        val key=r.pack.sha+":"+path+":"+file.lastModified()
        synchronized(verified){
            if(key !in verified){
                val d=MessageDigest.getInstance("SHA-256")
                file.inputStream().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;d.update(b,0,n)}}
                val hash=d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
                if(hash!=e.sha){file.delete();error("Runtime integrity check failed; download again")}
                verified.add(key)
            }
        }
        return file.inputStream()
    }
}
