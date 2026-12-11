package com.spyou.watch_app

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.json.JSONObject

/** Only installs a bounded, verified VRM from this app's private cache. */
internal object YukiModelInstaller {
    private const val MAX = 50L * 1024 * 1024
    fun install(context: Context, path: String, hash: String, bytes: Long): File {
        require(Regex("[a-f0-9]{64}").matches(hash) && bytes in 20..MAX)
        val source = File(path).canonicalFile
        require(source.parentFile == context.cacheDir.canonicalFile && source.name.startsWith("yuki-download-") && source.isFile && source.length() == bytes)
        val dir = File(context.filesDir, "downloaded-yuki").apply { mkdirs() }
        val pending = File.createTempFile("model-", ".tmp", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                pending.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= bytes)
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    require(total == bytes)
                    output.fd.sync()
                }
            }
            require(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == hash)
            java.io.RandomAccessFile(pending, "r").use { input ->
                val header = ByteArray(20)
                input.readFully(header)
                val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                require(b.int == 0x46546c67 && b.int == 2 && b.int.toLong() == bytes)
                val jsonSize = b.int
                require(b.int == 0x4e4f534a && jsonSize in 2..(8 * 1024 * 1024) && jsonSize.toLong() <= bytes - 20)
                val json = ByteArray(jsonSize)
                input.readFully(json)
                val root = JSONObject(String(json, Charsets.UTF_8).trimEnd())
                val ext = root.optJSONObject("extensions")
                require(ext != null && (ext.has("VRM") || ext.has("VRMC_vrm")))
                // A model is data only; no external texture/buffer URLs.
                for (key in listOf("buffers", "images")) {
                    val values = root.optJSONArray(key) ?: continue
                    for (i in 0 until values.length()) {
                        val uri = values.optJSONObject(i)?.optString("uri").orEmpty()
                        require(uri.isEmpty() || uri.startsWith("data:"))
                    }
                }
            }
            val target = File(dir, "$hash.vrm")
            require(pending.renameTo(target)) { "Unable to save model" }
            return target
        } finally {
            pending.delete()
        }
    }
}
