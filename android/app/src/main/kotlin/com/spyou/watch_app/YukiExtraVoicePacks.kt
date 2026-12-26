package com.spyou.watch_app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/** Pinned archives. Model and runtime archives have separate pinned identities. Runtime archives are not user imports. */
internal object YukiExtraVoicePacks {
    data class Pack(val id:String,val title:String,val name:String,val size:Long,val sha:String,
                    val files:Set<String>,val license:String,val privateDownload:Boolean=false)
    val packs=listOf(
        Pack("indic","Naina · Tiny Voca Indic","tiny-voca-indic-30m-q8.zip",38608579L,
            "3259e04a408fc07ba77b4012509ab9b3fdcc96cf879e729ca67844811f6c5778",
            setOf("models/tts_indic_30m_q8_0.gguf"),"CC BY 4.0"),
        Pack("laghu","Tara · Laghu 7M","laghu-tts-7m-hindi-int8.zip",17844678L,
            "669d31059736fdd5328a540b4acdab7660c74b538eb3b7d19bec4cd0f588b639",
            setOf("model_int8full/tokenizer.model","model_int8full/lm_step.onnx","model_int8full/head.onnx","model_int8full/decoder.onnx","model_int8full/tables.npz","model_int8full/meta.json","model_int8full/voices/female.npy"),"CC BY 4.0"),
        Pack("mithi","Mehak · Mithi Edge","mithi-v1-edge.zip",78615881L,
            "87da9387e53fd3ec447550792f6da424ef162f039dccc2a2b153a4dbb02e983b",
            setOf("bert.onnx.gz","reader.onnx.gz","writer_kv.onnx.gz","writer_mem.onnx.gz","writer_step.onnx.gz","decoder.onnx.gz","depth.bin.gz","depth.json","spiece.model.gz","old2new.npy.gz","voices.json","mithi.json").map{"onnx/$it"}.toSet(),"Apache-2.0"),
        Pack("phonon","Siya · Phonon 40M (personal)","phonon-40m-hi-q8.zip",64929920L,
            "0d833571a42be6206a05cd9008fa0ae126334a440825d1418cd493bebf56d328",
            setOf("model.q8.gguf","config.json","tokenizer.json","default-voice.safetensors"),"CC BY-NC 4.0 · personal use only",true)
    )
    val worker=Executors.newSingleThreadExecutor()
    fun voices(p:Pack):List<String> = when(p.id){
        "phonon"->listOf("Neha","Shreya")
        "mithi"->listOf("Vaidehi","Charvi","Ahana","Jahnavi","Malini")
        else->listOf("Hindi female")
    }
    fun byChoice(choice:String)=packs.firstOrNull { p->voices(p).any{YukiExtraVoicePacks.choice(p,it)==choice} }
    fun choice(p:Pack,voice:String=voices(p).first())="extra:"+p.id+":"+voice
    fun selectedVoice(p:Pack,choice:String)=voices(p).firstOrNull{YukiExtraVoicePacks.choice(p,it)==choice}?:voices(p).first()
    fun root(c:Context,p:Pack)=File(c.filesDir,"yuki-extra/"+p.id+"-"+p.sha.take(12))
    fun partial(c:Context,p:Pack)=File(c.filesDir,"yuki-extra/"+p.name+".part")
    fun installed(c:Context,p:Pack)=runCatching {
        val d=root(c,p); File(d,"verified").readText()==p.sha && p.files.all{File(d,it).isFile && File(d,it).length()>0} && (!p.id.startsWith("runtime-") || YukiRuntimePacks.sizesMatch(c,p))
    }.getOrDefault(false)
    private fun copy(input:InputStream,file:File,append:Boolean,initial:Long,total:Long,active:()->Boolean,progress:(Int)->Unit):Long {
        var count=initial
        FileOutputStream(file,append).use { out ->
            val buf=ByteArray(65536);var previous=-1
            while(true){check(active());val n=input.read(buf);if(n<0)break;check(count+n<=total);out.write(buf,0,n);count+=n
                val pct=(count*100/total).toInt();if(pct!=previous){previous=pct;progress(pct)}}
            out.fd.sync()
        }
        return count
    }
    fun download(c:Context,p:Pack,active:()->Boolean,progress:(Int)->Unit,done:(String?)->Unit,authToken:String?=null) {
        worker.execute {
            val tmp=partial(c,p);tmp.parentFile?.mkdirs()
            var conn:HttpURLConnection?=null
            val result=runCatching {
                check(active());if(installed(c,p))return@runCatching Unit;if(tmp.length()>p.size)tmp.delete()
                var count=tmp.length()
                if(count<p.size){
                    val path=if(p.privateDownload){
                        check(p.id=="phonon" && !authToken.isNullOrBlank()){"Sign in to your authorized AnimePlex account to download Siya."}
                        "private/v1.1.0-preview/"
                    }else if(p.id.startsWith("runtime-"))"v1.2.0-runtimes/" else "v1.1.0-preview/"
                    val h=(URL("https://animeplex-voice-models.ttest.workers.dev/"+path+p.name).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects=false;connectTimeout=15000;readTimeout=30000
                        setRequestProperty("Accept-Encoding","identity");if(count>0)setRequestProperty("Range","bytes=$count-")
                        if(p.privateDownload)setRequestProperty("Authorization","Bearer "+authToken)
                    };conn=h
                    when(h.responseCode){
                        206->check(count>0 && h.getHeaderField("Content-Range")=="bytes $count-${p.size-1}/${p.size}" && h.getHeaderField("Content-Length")?.toLongOrNull()==p.size-count)
                        200->{check(h.getHeaderField("Content-Length")?.toLongOrNull()==p.size);count=0}
                        401->error(if(p.privateDownload)"Sign in to AnimePlex again to download Siya." else "Download unavailable (HTTP 401)")
                        403->error(if(p.privateDownload)"Siya is available only to the authorized personal account. Verified ZIP import is also supported." else "Download unavailable (HTTP 403)")
                        else->error("Download unavailable (HTTP ${h.responseCode})")
                    }
                    h.inputStream.use {copy(it,tmp,count>0,count,p.size,active,progress)}
                }
                install(c,p,tmp,active)
            }
            conn?.disconnect();done(result.exceptionOrNull()?.message?.take(160))
        }
    }
    fun importZip(c:Context,p:Pack,uri:android.net.Uri,active:()->Boolean,progress:(Int)->Unit,done:(String?)->Unit) {
        worker.execute {
            val tmp=partial(c,p);tmp.parentFile?.mkdirs()
            val result=runCatching{
                check(!p.id.startsWith("runtime-"));c.contentResolver.openInputStream(uri)!!.use{copy(it,tmp,false,0,p.size,active,progress)}
                install(c,p,tmp,active)
            };done(result.exceptionOrNull()?.message?.take(160))
        }
    }
    private fun install(c:Context,p:Pack,tmp:File,active:()->Boolean) {
        check(active() && tmp.length()==p.size){"Incomplete archive"}
        val digest=MessageDigest.getInstance("SHA-256")
        tmp.inputStream().use { input->val b=ByteArray(65536);while(true){check(active());val n=input.read(b);if(n<0)break;digest.update(b,0,n)} }
        if(digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}!=p.sha){tmp.delete();error("Archive checksum mismatch")}
        val dest=root(c,p);val stage=File(dest.path+".staging");stage.deleteRecursively();check(stage.mkdirs())
        try {
            val seen=mutableSetOf<String>();var size=0L;var entries=0
            ZipInputStream(tmp.inputStream().buffered()).use{zip->
                while(true){
                    check(active());val e=zip.nextEntry?:break;check(++entries<1000)
                    if(e.name in p.files){
                        check(!e.isDirectory && seen.add(e.name))
                        val f=File(stage,e.name);f.parentFile?.mkdirs()
                        f.outputStream().use{out->val b=ByteArray(65536);while(true){check(active());val n=zip.read(b);if(n<0)break;size+=n;check(size<=160_000_000L);out.write(b,0,n)}}
                        check(f.length()>0)
                    }
                    zip.closeEntry()
                }
            }
            check(seen==p.files && active());File(stage,"verified").writeText(p.sha)
            if(!installed(c,p)){dest.deleteRecursively();check(stage.renameTo(dest))}
            tmp.delete()
        }finally{stage.deleteRecursively()}
    }
}
