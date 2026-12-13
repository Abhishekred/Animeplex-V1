package com.spyou.watch_app

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject

/** Inspect only the bounded GLB header/JSON chunk; no network or external model resources. */
internal object YukiLocalModel {
    fun inspect(stream: InputStream): String {
        val input = DataInputStream(stream)
        val header = ByteArray(20)
        input.readFully(header)
        val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        require(b.int == 0x46546c67 && b.int == 2)
        val total = b.int
        val jsonLength = b.int
        require(total in 20..(100 * 1024 * 1024))
        require(jsonLength in 2..(16 * 1024 * 1024) && jsonLength <= total - 20 && jsonLength % 4 == 0)
        require(b.int == 0x4e4f534a)
        val jsonBytes = ByteArray(jsonLength)
        input.readFully(jsonBytes)
        val json = JSONObject(String(jsonBytes, Charsets.UTF_8))
        for (key in listOf("buffers", "images")) {
            val items = json.optJSONArray(key) ?: continue
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                if (item.has("uri")) require(item.getString("uri").startsWith("data:", ignoreCase = true))
            }
        }
        var remaining = total - 20 - jsonLength
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            require(read > 0)
            remaining -= read
        }
        require(input.read() == -1)
        val extensions = json.optJSONObject("extensions")
        return if (extensions?.has("VRM") == true || extensions?.has("VRMC_vrm") == true) "vrm" else "glb"
    }
}
