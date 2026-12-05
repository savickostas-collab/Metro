package com.kosta.clamshell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Checks the 3DS theme readers against real files and independent reference decoders. */
class ThemeFormatTest {
    private val samples = File(System.getenv("CLAMSHELL_SAMPLES") ?: "/home/claude/samples")

    @Test fun bcstmMatchesFfmpeg() {
        val f = File(samples, "loz-mm-mikau.bcstm")
        val ref = File(samples, "ref.raw")
        assumeTrue(f.exists() && ref.exists())
        val pcm = ThemeFormat.decodeBcstm(f.readBytes(), ffmpegRounding = true)
        val hw = ThemeFormat.decodeBcstm(f.readBytes())
        assertEquals(pcm.frames, hw.frames)
        assertEquals(2, pcm.channels)
        assertEquals(32000, pcm.rate)
        val r = ref.readBytes()
        val refShorts = ShortArray(r.size / 2)
        ByteBuffer.wrap(r).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(refShorts)
        assertEquals(refShorts.size / 2, pcm.frames)
        var maxDiff = 0
        var mismatches = 0
        for (i in refShorts.indices) {
            val d = kotlin.math.abs(refShorts[i] - pcm.data[i])
            if (d > maxDiff) maxDiff = d
            if (d > 1) mismatches++
        }
        println("BCSTM frames=${pcm.frames} loop=${pcm.loopStart}..${pcm.loopEnd} maxDiff=$maxDiff mismatches=$mismatches")
        assertEquals(0, mismatches)
    }

    @Test fun lz11RealBody() {
        val f = File(samples, "empty_body_lz.bin")
        assumeTrue(f.exists())
        val raw = f.readBytes()
        val body = ThemeFormat.unpackBody(raw)
        val declared = (raw[1].toInt() and 0xFF) or ((raw[2].toInt() and 0xFF) shl 8) or ((raw[3].toInt() and 0xFF) shl 16)
        assertEquals(declared, body.size)
        assertEquals(1L, ThemeFormat.u32(body, 0))
        val parsed = ThemeFormat.parseBody(body)
        println("empty body: top=${parsed.topDraw}/${parsed.topFrame} bottom=${parsed.bottomDraw}/${parsed.bottomFrame} cursor=${parsed.cursor?.size}")
    }

    @Test fun syntheticThemeTextures() {
        val f = File(samples, "synthetic/body_LZ.bin")
        assumeTrue(f.exists())
        val body = ThemeFormat.parseBody(ThemeFormat.unpackBody(f.readBytes()))
        val top = body.top; val bot = body.bottom
        assertNotNull(top); assertNotNull(bot)
        assertEquals(412, top!!.w); assertEquals(320, bot!!.w)
        // the generator paints a known colour at known spots
        val expectTop = File(samples, "synthetic/top_expect.txt").readLines().map { it.split(",").map(String::toInt) }
        for ((x, y, c) in expectTop) assertEquals("top $x,$y", c, top.argb[y * top.w + x] and 0xFFFFFF)
        val expectBot = File(samples, "synthetic/bot_expect.txt").readLines().map { it.split(",").map(String::toInt) }
        for ((x, y, c) in expectBot) assertEquals("bot $x,$y", c, bot.argb[y * bot.w + x] and 0xFFFFFF)
        assertTrue(body.cursor != null && body.file != null)
        // sound effects block: cursor (slot 0) and launch (slot 1)
        assertEquals(setOf(0, 1), body.sfx.keys)
        val pcm = ThemeFormat.decodeCwav(body.sfx[0]!!)
        val exp = File(samples, "synthetic/cursor_expect.txt").readText().split(",").map { it.trim().toInt() }
        assertEquals(exp.size, pcm.frames)
        assertEquals(32730, pcm.rate)
        for (i in exp.indices) assertEquals("sample $i", exp[i], pcm.data[i].toInt())
        println("CWAV ok: ${pcm.frames} samples")
    }
}
