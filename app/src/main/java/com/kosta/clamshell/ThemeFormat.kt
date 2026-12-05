package com.kosta.clamshell

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Decoded audio: interleaved 16-bit PCM with loop points (in frames). */
class Pcm(
    val data: ShortArray,
    val channels: Int,
    val rate: Int,
    val loopStart: Int,
    val loopEnd: Int,
) {
    val frames get() = data.size / channels
}

/** An RGB image as packed ARGB ints. */
class Pixels(val w: Int, val h: Int, val argb: IntArray) {
    fun crop(cw: Int, ch: Int): Pixels {
        val out = IntArray(cw * ch)
        for (y in 0 until ch) System.arraycopy(argb, y * w, out, y * cw, cw)
        return Pixels(cw, ch, out)
    }
    fun averageLuma(): Float {
        var s = 0.0
        var n = 0
        var i = 0
        while (i < argb.size) {
            val c = argb[i]
            s += (0.2126 * ((c shr 16) and 255) + 0.7152 * ((c shr 8) and 255) + 0.0722 * (c and 255)) / 255.0
            n++; i += 7
        }
        return if (n == 0) 0.5f else (s / n).toFloat()
    }
}

/**
 * Readers for the Nintendo 3DS HOME Menu theme files people share online:
 * body_LZ.bin (LZ11-compressed theme body) and BGM.bcstm (looping DSP-ADPCM music).
 * Layout follows the open-source Usagi 3DS Theme Editor (MIT) and vgmstream.
 */
object ThemeFormat {

    // ------------------------------------------------------------------ LZ11

    fun decompressLz11(src: ByteArray): ByteArray {
        require(src.isNotEmpty() && (src[0].toInt() and 0xFF) == 0x11) { "Not LZ11 data" }
        var pos = 4
        var size = (src[1].toInt() and 0xFF) or ((src[2].toInt() and 0xFF) shl 8) or ((src[3].toInt() and 0xFF) shl 16)
        if (size == 0) {
            size = u32(src, 4).toInt(); pos = 8
        }
        require(size in 1..(64 shl 20)) { "Bad LZ11 size" }
        val out = ByteArray(size)
        var o = 0
        fun rd(): Int { if (pos >= src.size) throw IllegalArgumentException("LZ11 truncated"); return src[pos++].toInt() and 0xFF }
        while (o < size) {
            val flags = rd()
            var mask = 0x80
            while (mask != 0 && o < size) {
                if (flags and mask == 0) {
                    out[o++] = rd().toByte()
                } else {
                    val b1 = rd()
                    var len: Int
                    var disp: Int
                    when (b1 shr 4) {
                        0 -> {
                            val b2 = rd(); val b3 = rd()
                            len = (((b1 and 0xF) shl 4) or (b2 shr 4)) + 0x11
                            disp = (((b2 and 0xF) shl 8) or b3) + 1
                        }
                        1 -> {
                            val b2 = rd(); val b3 = rd(); val b4 = rd()
                            len = (((b1 and 0xF) shl 12) or (b2 shl 4) or (b3 shr 4)) + 0x111
                            disp = (((b3 and 0xF) shl 8) or b4) + 1
                        }
                        else -> {
                            val b2 = rd()
                            len = (b1 shr 4) + 1
                            disp = (((b1 and 0xF) shl 8) or b2) + 1
                        }
                    }
                    require(disp <= o) { "LZ11 bad back-reference" }
                    var k = 0
                    while (k < len && o < size) { out[o] = out[o - disp]; o++; k++ }
                }
                mask = mask shr 1
            }
        }
        return out
    }

    /** Accepts either the compressed body_LZ.bin or an already-decompressed body. */
    fun unpackBody(raw: ByteArray): ByteArray =
        if (raw.isNotEmpty() && (raw[0].toInt() and 0xFF) == 0x11) decompressLz11(raw) else raw

    // ------------------------------------------------------------------ body

    // Top draw types
    const val TOP_NONE = 0
    const val TOP_SOLID = 1
    const val TOP_SOLID_TEX = 2
    const val TOP_TEX = 3
    // Top frame types
    const val TOP_FAST_SCROLL = 0
    const val TOP_SINGLE = 1
    const val TOP_SLOW_SCROLL = 3
    // Bottom draw types
    const val BOT_NONE = 0
    const val BOT_SOLID = 1
    const val BOT_TEX = 3
    // Bottom frame types
    const val BOT_FAST_SCROLL = 0
    const val BOT_SINGLE = 1
    const val BOT_PAGE_SCROLL = 2
    const val BOT_SLOW_SCROLL = 3
    const val BOT_BOUNCE_SCROLL = 4

    class Body(
        val bgmEnabled: Boolean,
        val topDraw: Int,
        val topFrame: Int,
        val bottomDraw: Int,
        val bottomFrame: Int,
        /** Visible part of the top texture: 412x240, or 1008x240 for scrolling frames. */
        val top: Pixels?,
        /** 64x64 alpha pattern used by the "solid colour + texture" top mode (alpha in the low byte). */
        val topExt: Pixels?,
        /** Visible part of the bottom texture: 320x240, or 1008x240 for scrolling frames. */
        val bottom: Pixels?,
        val topColor: Int?, val topGradient: Int, val topTexOpacity: Int,
        val cursor: IntArray?,      // dark, main, light, glow
        val file: IntArray?,        // dark, main, light
        val bottomInner: IntArray?, // dark, main, light
        val bottomOuter: IntArray?, // dark, main, light
        /** Theme sound effects: kind (0 cursor, 1 launch, 2 folder, 3 close, 4-6 frame, 7 open lid) -> CWAV bytes. */
        val sfx: Map<Int, ByteArray> = emptyMap(),
    )

    private fun rgbAt(b: ByteArray, off: Int): Int {
        if (off < 0 || off + 3 > b.size) return 0xFF808080.toInt()
        return (0xFF shl 24) or ((b[off].toInt() and 0xFF) shl 16) or ((b[off + 1].toInt() and 0xFF) shl 8) or (b[off + 2].toInt() and 0xFF)
    }

    private fun rgbSet(b: ByteArray, off: Int, n: Int): IntArray? {
        if (off <= 0 || off + n * 3 > b.size) return null
        return IntArray(n) { rgbAt(b, off + it * 3) }
    }

    fun parseBody(body: ByteArray): Body {
        require(body.size >= 0xC0 && u32(body, 0) == 1L) { "Not a 3DS theme body" }
        val bgm = (body[0x05].toInt() and 0xFF) != 0
        val topDraw = u32(body, 0x0C).toInt()
        val topFrame = u32(body, 0x10).toInt()
        val topColorOff = u32(body, 0x14).toInt()
        val topOff = u32(body, 0x18).toInt()
        val topExtOff = u32(body, 0x1C).toInt()
        val botDraw = u32(body, 0x20).toInt()
        val botFrame = u32(body, 0x24).toInt()
        val botOff = u32(body, 0x28).toInt()
        val cursorFlag = u32(body, 0x2C) != 0L
        val cursorOff = u32(body, 0x30).toInt()
        val fileFlag = u32(body, 0x48) != 0L
        val fileOff = u32(body, 0x4C).toInt()
        val innerFlag = u32(body, 0x80) != 0L
        val innerOff = u32(body, 0x84).toInt()
        val outerFlag = u32(body, 0x88) != 0L
        val outerOff = u32(body, 0x8C).toInt()

        var top: Pixels? = null
        var topExt: Pixels? = null
        when (topDraw) {
            TOP_TEX -> {
                val wide = topFrame == TOP_FAST_SCROLL || topFrame == TOP_SLOW_SCROLL
                val tex = decodeRgb565(body, topOff, if (wide) 1024 else 512, 256)
                top = tex?.crop(if (wide) 1008 else 412, 240)
            }
            TOP_SOLID_TEX -> {
                topExt = decodeA8(body, topOff, 64, 64)
            }
        }
        var bottom: Pixels? = null
        if (botDraw == BOT_TEX) {
            val wide = botFrame != BOT_SINGLE
            val tex = decodeRgb565(body, botOff, if (wide) 1024 else 512, 256)
            bottom = tex?.crop(if (wide) 1008 else 320, 240)
        }

        var topColor: Int? = null
        var grad = 0
        var texOp = 0
        if ((topDraw == TOP_SOLID || topDraw == TOP_SOLID_TEX) && topColorOff > 0 && topColorOff + 5 <= body.size) {
            // stored as percentages (0-100)
            fun pc(i: Int) = ((body[topColorOff + i].toInt() and 0xFF) * 255 / 100).coerceIn(0, 255)
            topColor = (0xFF shl 24) or (pc(0) shl 16) or (pc(1) shl 8) or pc(2)
            grad = pc(3); texOp = pc(4)
        }
        val sfx = HashMap<Int, ByteArray>()
        if (body.size >= 0xC4 && u32(body, 0xB8) != 0L) runCatching {
            val len = u32(body, 0xBC).toInt(); val off = u32(body, 0xC0).toInt()
            if (off > 0 && len > 8 && off + len <= body.size) {
                var p = off + 8
                val end = off + len
                for (kind in 0..7) {
                    if (p >= end) break
                    if (kind == 4) p += 44
                    if (p + 8 > end) break
                    val sz = u32(body, p).toInt(); p += 8
                    if (sz <= 0) continue
                    val n = min(sz, end - p)
                    if (n > 0x40 && String(body, p, 4, Charsets.US_ASCII) == "CWAV") sfx[kind] = body.copyOfRange(p, p + n)
                    p += n
                }
            }
        }
        return Body(
            sfx = sfx,
            bgmEnabled = bgm,
            topDraw = topDraw, topFrame = topFrame, bottomDraw = botDraw, bottomFrame = botFrame,
            top = top, topExt = topExt, bottom = bottom,
            topColor = topColor, topGradient = grad, topTexOpacity = texOp,
            cursor = if (cursorFlag) rgbSet(body, cursorOff, 4) else null,
            file = if (fileFlag) rgbSet(body, fileOff, 3) else null,
            bottomInner = if (innerFlag) rgbSet(body, innerOff, 3) else null,
            bottomOuter = if (outerFlag) rgbSet(body, outerOff, 3) else null,
        )
    }

    /** 8x8 tiles, tiles in row-major order, Morton (Z) order inside each tile. */
    private fun tileXY(j: Int, width: Int, out: IntArray) {
        val inTile = j and 63
        var x = 0; var y = 0
        for (bit in 0 until 3) {
            x = x or (((inTile shr (bit * 2)) and 1) shl bit)
            y = y or (((inTile shr (bit * 2 + 1)) and 1) shl bit)
        }
        val tile = j shr 6
        val perRow = width / 8
        out[0] = x + (tile % perRow) * 8
        out[1] = y + (tile / perRow) * 8
    }

    fun decodeRgb565(b: ByteArray, off: Int, w: Int, h: Int): Pixels? {
        if (off <= 0 || off + w * h * 2 > b.size) return null
        val px = IntArray(w * h)
        val xy = IntArray(2)
        for (j in 0 until w * h) {
            val i = off + j * 2
            val v = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
            val r = ((v shr 11) and 0x1F); val g = ((v shr 5) and 0x3F); val bl = v and 0x1F
            tileXY(j, w, xy)
            px[xy[1] * w + xy[0]] = (0xFF shl 24) or (((r shl 3) or (r shr 2)) shl 16) or
                    (((g shl 2) or (g shr 4)) shl 8) or ((bl shl 3) or (bl shr 2))
        }
        return Pixels(w, h, px)
    }

    fun decodeA8(b: ByteArray, off: Int, w: Int, h: Int): Pixels? {
        if (off <= 0 || off + w * h > b.size) return null
        val px = IntArray(w * h)
        val xy = IntArray(2)
        for (j in 0 until w * h) {
            val a = b[off + j].toInt() and 0xFF
            tileXY(j, w, xy)
            px[xy[1] * w + xy[0]] = (a shl 24) or 0xFFFFFF
        }
        return Pixels(w, h, px)
    }

    // ------------------------------------------------------------------ BCSTM

    fun decodeBcstm(f: ByteArray, ffmpegRounding: Boolean = false): Pcm {
        require(f.size > 0x40 && String(f, 0, 4, Charsets.US_ASCII) == "CSTM") { "Not a BCSTM file" }
        require(u16(f, 4) == 0xFEFF) { "Big-endian BCSTM not supported" }
        val sections = u16(f, 0x10)
        var info = 0; var data = 0
        for (i in 0 until sections) {
            val id = u16(f, 0x14 + i * 12)
            val off = u32(f, 0x14 + i * 12 + 4).toInt()
            when (id) { 0x4000 -> info = off; 0x4002 -> data = off }
        }
        require(info > 0 && data > 0 && String(f, info, 4, Charsets.US_ASCII) == "INFO") { "BCSTM missing INFO/DATA" }
        val codec = f[info + 0x20].toInt() and 0xFF
        val loop = f[info + 0x21].toInt() != 0
        val channels = f[info + 0x22].toInt() and 0xFF
        val rate = u32(f, info + 0x24).toInt()
        val loopStart = u32(f, info + 0x28).toInt()
        val total = u32(f, info + 0x2C).toInt()
        val blockCount = u32(f, info + 0x30).toInt()
        val blockSize = u32(f, info + 0x34).toInt()
        val blockSamples = u32(f, info + 0x38).toInt()
        val lastBlockSamples = u32(f, info + 0x40).toInt()
        val lastBlockPadded = u32(f, info + 0x44).toInt()
        require(channels in 1..8 && rate in 4000..96000 && total > 0 && total < 30_000_000) { "Unsupported BCSTM header" }
        val start = data + 0x20

        val out = ShortArray(total * channels)
        when (codec) {
            2 -> {
                val chanTable = info + 0x08 + u32(f, info + 0x1C).toInt()
                for (ch in 0 until channels) {
                    val chInfo = chanTable + u32(f, chanTable + 0x04 + ch * 8 + 0x04).toInt()
                    val adpcm = chInfo + u32(f, chInfo + 0x04).toInt()
                    val coefs = IntArray(16) { s16(f, adpcm + it * 2) }
                    var h1 = s16(f, adpcm + 0x22)
                    var h2 = s16(f, adpcm + 0x24)
                    var written = 0
                    for (blk in 0 until blockCount) {
                        val isLast = blk == blockCount - 1
                        val bytesStride = blockSize * channels
                        val blockOff = start + blk * bytesStride + ch * (if (isLast) lastBlockPadded else blockSize)
                        val samples = if (isLast) lastBlockSamples else blockSamples
                        var frameOff = blockOff
                        var done = 0
                        while (done < samples && written < total) {
                            if (frameOff >= f.size) break
                            val hdr = f[frameOff].toInt() and 0xFF
                            val scale = 1 shl (hdr and 0xF)
                            val ci = ((hdr shr 4) and 0xF).coerceAtMost(7)
                            val c1 = coefs[ci * 2]; val c2 = coefs[ci * 2 + 1]
                            for (i in 0 until 14) {
                                if (done >= samples || written >= total) break
                                val bi = frameOff + 1 + i / 2
                                val byte = if (bi < f.size) f[bi].toInt() and 0xFF else 0
                                var nib = if (i and 1 == 0) byte shr 4 else byte and 0xF
                                if (nib >= 8) nib -= 16
                                var s = if (ffmpegRounding) ((c1 * h1 + c2 * h2) shr 11) + nib * scale
                                else (((nib * scale) shl 11) + 1024 + c1 * h1 + c2 * h2) shr 11
                                if (s > 32767) s = 32767 else if (s < -32768) s = -32768
                                out[written * channels + ch] = s.toShort()
                                h2 = h1; h1 = s
                                written++; done++
                            }
                            frameOff += 8
                        }
                    }
                }
            }
            1 -> { // PCM16
                for (ch in 0 until channels) {
                    var written = 0
                    for (blk in 0 until blockCount) {
                        val isLast = blk == blockCount - 1
                        val blockOff = start + blk * blockSize * channels + ch * (if (isLast) lastBlockPadded else blockSize)
                        val samples = if (isLast) lastBlockSamples else blockSamples
                        for (i in 0 until samples) {
                            if (written >= total) break
                            val o = blockOff + i * 2
                            if (o + 1 >= f.size) break
                            out[written * channels + ch] = s16(f, o).toShort()
                            written++
                        }
                    }
                }
            }
            0 -> { // PCM8
                for (ch in 0 until channels) {
                    var written = 0
                    for (blk in 0 until blockCount) {
                        val isLast = blk == blockCount - 1
                        val blockOff = start + blk * blockSize * channels + ch * (if (isLast) lastBlockPadded else blockSize)
                        val samples = if (isLast) lastBlockSamples else blockSamples
                        for (i in 0 until samples) {
                            if (written >= total) break
                            val o = blockOff + i
                            if (o >= f.size) break
                            out[written * channels + ch] = (f[o].toInt() shl 8).toShort()
                            written++
                        }
                    }
                }
            }
            else -> throw IllegalArgumentException("Unsupported BCSTM codec $codec")
        }
        return Pcm(out, channels, rate, if (loop) loopStart.coerceIn(0, total - 1) else 0, total)
    }

    // ------------------------------------------------------------------ CWAV (theme sound effects)

    fun decodeCwav(f: ByteArray): Pcm {
        require(f.size > 0x40 && String(f, 0, 4, Charsets.US_ASCII) == "CWAV") { "Not a CWAV file" }
        require(u16(f, 4) == 0xFEFF) { "Big-endian CWAV not supported" }
        val info = u32(f, 0x18).toInt()
        val data = u32(f, 0x24).toInt()
        require(String(f, info, 4, Charsets.US_ASCII) == "INFO" && String(f, data, 4, Charsets.US_ASCII) == "DATA") { "CWAV missing INFO/DATA" }
        val codec = f[info + 0x08].toInt() and 0xFF
        val loop = f[info + 0x09].toInt() != 0
        val rate = u32(f, info + 0x0C).toInt()
        val loopStart = u32(f, info + 0x10).toInt()
        val total = u32(f, info + 0x14).toInt()
        val chtb = info + 0x1C
        val channels = u32(f, chtb).toInt()
        require(channels in 1..2 && rate in 4000..96000 && total in 1..10_000_000) { "Unsupported CWAV" }
        val out = ShortArray(total * channels)
        for (ch in 0 until channels) {
            val chnf = chtb + u32(f, chtb + 0x04 + ch * 8 + 0x04).toInt()
            val chdt = data + 0x08 + u32(f, chnf + 0x04).toInt()
            val coefOff = chnf + u32(f, chnf + 0x0C).toInt()
            when (codec) {
                2 -> {
                    val coefs = IntArray(16) { s16(f, coefOff + it * 2) }
                    var h1 = 0; var h2 = 0
                    var written = 0
                    var fo = chdt
                    while (written < total && fo < f.size) {
                        val hdr = f[fo].toInt() and 0xFF
                        val scale = 1 shl (hdr and 0xF)
                        val ci = ((hdr shr 4) and 0xF).coerceAtMost(7)
                        val c1 = coefs[ci * 2]; val c2 = coefs[ci * 2 + 1]
                        for (i in 0 until 14) {
                            if (written >= total) break
                            val bi = fo + 1 + i / 2
                            val byte = if (bi < f.size) f[bi].toInt() and 0xFF else 0
                            var nib = if (i and 1 == 0) byte shr 4 else byte and 0xF
                            if (nib >= 8) nib -= 16
                            var sm = (((nib * scale) shl 11) + 1024 + c1 * h1 + c2 * h2) shr 11
                            if (sm > 32767) sm = 32767 else if (sm < -32768) sm = -32768
                            out[written * channels + ch] = sm.toShort()
                            h2 = h1; h1 = sm; written++
                        }
                        fo += 8
                    }
                }
                1 -> for (i in 0 until total) { val o = chdt + i * 2; if (o + 1 < f.size) out[i * channels + ch] = s16(f, o).toShort() }
                0 -> for (i in 0 until total) { val o = chdt + i; if (o < f.size) out[i * channels + ch] = (f[o].toInt() shl 8).toShort() }
                else -> throw IllegalArgumentException("Unsupported CWAV codec $codec")
            }
        }
        return Pcm(out, channels, rate, if (loop) loopStart else 0, total)
    }

    // ------------------------------------------------------------------ SMDH

    /** English short title from info.smdh, falling back to the first non-empty one. */
    fun smdhTitle(f: ByteArray): String? {
        if (f.size < 0x2008 || String(f, 0, 4, Charsets.US_ASCII) != "SMDH") return null
        fun title(i: Int): String {
            val off = 0x08 + i * 0x200
            return String(f, off, 0x80, Charsets.UTF_16LE).substringBefore('\u0000').trim()
        }
        val en = title(1)
        if (en.isNotEmpty()) return en
        for (i in 0 until 16) { val t = title(i); if (t.isNotEmpty()) return t }
        return null
    }

    fun smdhAuthor(f: ByteArray): String? {
        if (f.size < 0x2008 || String(f, 0, 4, Charsets.US_ASCII) != "SMDH") return null
        val off = 0x08 + 1 * 0x200 + 0x180
        return String(f, off, 0x80, Charsets.UTF_16LE).substringBefore('\u0000').trim().ifEmpty { null }
    }

    // ------------------------------------------------------------------ little-endian helpers

    fun u16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
    fun u32(b: ByteArray, o: Int): Long =
        ByteBuffer.wrap(b, o, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
}
