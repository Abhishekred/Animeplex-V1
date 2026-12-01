package com.spyou.watch_app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Remote renderer only: no APK, DEX, native libraries, or native JS bridge.
 * Trust root is the fixed repository's HTTPS publication branch.
 * Hashes detect corrupt/incomplete downloads; they are not code signatures.
 */
internal class YukiRuntime(ctx: Context) {
    private val root = File(ctx.filesDir, "yuki-runtime-v1")
    private val prefs = ctx.getSharedPreferences("yuki-runtime-v1", Context.MODE_PRIVATE)
    private val base = "https://raw.githubusercontent.com/Abhishekred/Animeplex-V1/yuki-runtime/"
    private val idPattern = Regex("[0-9a-f]{40}")
    private val hashPattern = Regex("[0-9a-f]{64}")
    private val allowed = Regex("motions/[a-z0-9-]+[.]vrma")
    private fun permitted(name: String) = name == "bundle.js" || allowed.matches(name) ||
        name in setOf("motions/NOTICE.md","motions/LICENSE-APACHE-2.0.txt")
    private fun digest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32768)
            while(true) { val n = input.read(buffer); if(n < 0) break; md.update(buffer,0,n) }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun <T> download(name: String, read: (InputStream)->T): T {
        val connection = URL(base + name).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=10000
            connection.readTimeout=20000
            connection.useCaches=false
            connection.setRequestProperty("Cache-Control","no-cache")
            require(connection.responseCode==200)
            return connection.inputStream.use(read)
        } finally { connection.disconnect() }
    }
    private fun bounded(input: InputStream, file: File, limit: Long): Long {
        var count=0L
        file.outputStream().use { output ->
            val buffer=ByteArray(32768)
            while(true) {
                val n=input.read(buffer); if(n<0) break
                count+=n; require(count<=limit); output.write(buffer,0,n)
            }
        }
        return count
    }
    fun snapshot(): File? {
        val version=prefs.getString("active",null) ?: return null
        if(!idPattern.matches(version)) return null
        return File(root,version).takeIf { File(it,"bundle.js").isFile && File(it,".verified").isFile }
    }
    @Synchronized fun check(): Boolean {
        root.mkdirs()
        val manifestFile=File(root,"manifest.tmp")
        val archive=File(root,"runtime.tmp")
        val staging=File(root,"staging")
        try {
            download("manifest.json") { bounded(it,manifestFile,16384) }
            val manifest=JSONObject(manifestFile.readText())
            require(manifest.getInt("schema")==1)
            val version=manifest.getString("version")
            val hash=manifest.getString("sha256")
            val size=manifest.getLong("bytes")
            require(idPattern.matches(version) && hashPattern.matches(hash) && size in 1..25000000L)
            val sequence=manifest.getLong("sequence")
            if(sequence<=prefs.getLong("sequence",0L) || prefs.getString("active",null)==version) return false
            download("runtime.zip") { require(bounded(it,archive,size)==size) }
            require(digest(archive)==hash)
            staging.deleteRecursively(); require(staging.mkdirs())
            val seen=HashSet<String>()
            var total=0L
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while(true) {
                    val entry=zip.nextEntry ?: break
                    val name=entry.name
                    require(!entry.isDirectory && permitted(name) && seen.add(name) && seen.size<=100)
                    val file=File(staging,name)
                    file.parentFile?.mkdirs()
                    total+=bounded(zip,file,minOf(12000000L,50000000L-total))
                    zip.closeEntry()
                }
            }
            require(File(staging,"bundle.js").length()>1000L)
            require(File(staging,"motions/NOTICE.md").isFile)
            File(staging,".verified").writeText(hash)
            val destination=File(root,version)
            destination.deleteRecursively()
            require(staging.renameTo(destination))
            val previous=prefs.getString("active",null)
            require(prefs.edit().putString("active",version).putString("previous",previous).putLong("sequence",sequence).commit())
            // Keep one rollback generation; don't delete a renderer that is still in use.
            return true
        } catch (_: Exception) {
            return false
        } finally {
            manifestFile.delete(); archive.delete(); staging.deleteRecursively()
        }
    }
    /** Reject a broken renderer. The current WebView continues with APK fallback. */
    @Synchronized fun reject(directory: File) {
        if(prefs.getString("active",null)!=directory.name) return
        val previous=prefs.getString("previous",null)
        prefs.edit().putString("active",previous).remove("previous").commit()
    }
    fun prune() {
        val keep=setOf(prefs.getString("active",null),prefs.getString("previous",null))
        root.listFiles()?.filter { it.isDirectory && idPattern.matches(it.name) && it.name !in keep }?.forEach { it.deleteRecursively() }
    }
    fun open(directory: File?, name: String): InputStream? {
        if(directory==null || !permitted(name)) return null
        return runCatching { File(directory,name).takeIf { it.isFile }?.inputStream() }.getOrNull()
    }
}
