// Derived from AntiGem via CodePlex (0490de2), GPL-3.0. See PET-NOTICE.txt.
package com.spyou.watch_app.pet.pack

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import kotlin.math.min

internal object PackGif {
    private const val MAX_SIDE=512
    private const val MAX_FRAMES=160
    /** An animated GIF's full frames (disposal applied) and their delays (ms). */
    fun gif(b: ByteArray): Pair<List<Bitmap>, List<Int>> {
        if (b.size < 13 || String(b, 0, 3) != "GIF") throw PackError("frames", "not a GIF")
        var p = 6
        fun u8() = b[p++].toInt() and 0xff
        fun u16(): Int { val v = (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8); p += 2; return v }
        val w = u16()
        val h = u16()
        if (w <= 0 || h <= 0 || w > MAX_SIDE || h > MAX_SIDE) throw PackError("frames", "GIF size ${w}×$h")
        val flags = u8()
        val bgIndex = u8()
        u8()
        var global: IntArray? = null
        if (flags and 0x80 != 0) global = table(b, p, 2 shl (flags and 7)).also { p += 3 * (2 shl (flags and 7)) }
        val canvas = IntArray(w * h)
        var previous: IntArray? = null
        val frames = ArrayList<Bitmap>()
        val delays = ArrayList<Int>()
        var delay = 100
        var transparent = -1
        var dispose = 0
        try {
        while (p < b.size) {
            when (u8()) {
                0x21 -> { // extension
                    val label = u8()
                    if (label == 0xF9) {
                        val size = u8()
                        if (size != 4) throw PackError("frames", "invalid GIF control block")
                        val pf = u8()
                        delay = u16() * 10
                        val ti = u8()
                        p += size - 4
                        u8() // terminator
                        dispose = (pf shr 2) and 7
                        transparent = if (pf and 1 != 0) ti else -1
                    } else {
                        while (true) { val n = u8(); if (n == 0) break; p += n }
                    }
                }
                0x2C -> { // image
                    val fx = u16(); val fy = u16(); val fw = u16(); val fh = u16()
                    if (fw !in 1..w || fh !in 1..h || fx + fw > w || fy + fh > h) throw PackError("frames", "invalid GIF frame size")
                    val lf = u8()
                    val table = if (lf and 0x80 != 0) table(b, p, 2 shl (lf and 7)).also { p += 3 * (2 shl (lf and 7)) } else global
                        ?: throw PackError("frames", "GIF without colours")
                    val interlaced = lf and 0x40 != 0
                    val minCode = u8()
                    if (minCode !in 2..8) throw PackError("frames", "invalid GIF code size")
                    val data = ByteArrayOutputStream()
                    while (true) { val n = u8(); if (n == 0) break; data.write(b, p, n); p += n }
                    val idx = lzw(data.toByteArray(), minCode, fw * fh)
                    if (dispose == 3) previous = canvas.copyOf()
                    for (i in 0 until fw * fh) {
                        val c = idx[i].toInt() and 0xff
                        if (c == transparent) continue
                        var row = i / fw
                        if (interlaced) row = deinterlace(row, fh)
                        val x = fx + i % fw
                        val y = fy + row
                        if (x < w && y < h && c < table.size) canvas[y * w + x] = table[c]
                    }
                    if (frames.size >= MAX_FRAMES || (frames.size + 1L) * w * h > 8_000_000L) throw PackError("frames", "GIF uses too much decoded memory")
                    frames += Bitmap.createBitmap(canvas, w, h, Bitmap.Config.ARGB_8888)
                    delays += if (delay <= 10) 100 else delay
                    if (frames.size > MAX_FRAMES) throw PackError("frames", "GIF has over $MAX_FRAMES frames")
                    when (dispose) {
                        2 -> for (y in fy until min(h, fy + fh)) for (x in fx until min(w, fx + fw)) canvas[y * w + x] = 0
                        3 -> previous?.copyInto(canvas)
                    }
                    delay = 100
                    transparent = -1
                    dispose = 0
                }
                0x3B -> break
                else -> break
            }
        }
        if (frames.isEmpty()) throw PackError("frames", "the GIF has no frames")
        @Suppress("UNUSED_VARIABLE") val unused = bgIndex
        return frames to delays
        } catch (e: Exception) {
            frames.forEach { it.recycle() }
            throw e
        }
    }

    private fun table(b: ByteArray, at: Int, n: Int): IntArray = IntArray(n) { i ->
        val o = at + i * 3
        if (o + 2 >= b.size) 0 else (0xff shl 24) or ((b[o].toInt() and 0xff) shl 16) or ((b[o + 1].toInt() and 0xff) shl 8) or (b[o + 2].toInt() and 0xff)
    }

    private fun deinterlace(row: Int, h: Int): Int {
        val p1 = (h + 7) / 8
        val p2 = (h + 3) / 8
        val p3 = (h + 1) / 4
        return when {
            row < p1 -> row * 8
            row < p1 + p2 -> (row - p1) * 8 + 4
            row < p1 + p2 + p3 -> (row - p1 - p2) * 4 + 2
            else -> (row - p1 - p2 - p3) * 2 + 1
        }
    }

    private fun lzw(data: ByteArray, minCode: Int, n: Int): ByteArray {
        val out = ByteArray(n)
        val clear = 1 shl minCode
        val end = clear + 1
        val prefix = IntArray(4096)
        val suffix = ByteArray(4096)
        val stack = ByteArray(4097)
        var codeSize = minCode + 1
        var next = clear + 2
        var old = -1
        var first = 0
        var bits = 0
        var acc = 0
        var o = 0
        var i = 0
        for (k in 0 until clear) suffix[k] = k.toByte()
        while (o < n) {
            while (bits < codeSize) {
                if (i >= data.size) return out
                acc = acc or ((data[i++].toInt() and 0xff) shl bits)
                bits += 8
            }
            val code = acc and ((1 shl codeSize) - 1)
            acc = acc ushr codeSize
            bits -= codeSize
            if (code == clear) {
                codeSize = minCode + 1
                next = clear + 2
                old = -1
                continue
            }
            if (code == end) break
            if (old == -1) {
                if (code >= clear) throw PackError("frames", "invalid GIF first symbol")
                out[o++] = suffix[code]
                old = code
                first = code
                continue
            }
            if (code > next) throw PackError("frames", "invalid GIF symbol")
            var c = code
            var sp = 0
            if (c >= next) {
                stack[sp++] = first.toByte()
                c = old
            }
            while (c >= clear) {
                if (sp >= 4095 || c >= next) throw PackError("frames", "invalid GIF dictionary")
                stack[sp++] = suffix[c]
                c = prefix[c]
            }
            first = suffix[c].toInt() and 0xff
            stack[sp++] = first.toByte()
            if (next < 4096) {
                prefix[next] = old
                suffix[next] = first.toByte()
                next++
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            old = code
            while (sp > 0 && o < n) out[o++] = stack[--sp]
        }
        return out
    }

}
