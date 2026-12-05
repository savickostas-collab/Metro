package com.kosta.clamshell

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MusicTest {
    @Test fun renderAllTracks() {
        val dir = File(System.getProperty("user.dir"), "build/music").apply { mkdirs() }
        for (id in 0 until MusicSynth.COUNT) {
            val t0 = System.currentTimeMillis()
            val p = MusicSynth.render(id)
            val ms = System.currentTimeMillis() - t0
            var sum = 0.0; var peak = 0
            for (s in p.data) { sum += s.toDouble() * s; peak = maxOf(peak, kotlin.math.abs(s.toInt())) }
            val rms = kotlin.math.sqrt(sum / p.data.size)
            // loop seam: compare last and first frames (should be continuous, no click)
            val seam = kotlin.math.abs(p.data[p.data.size - 2] - p.data[0])
            // typical neighbouring-sample step, for comparison
            val steps = (2 until p.data.size step 2).map { kotlin.math.abs(p.data[it] - p.data[it - 2]) }.sorted()
            val p99 = steps[(steps.size * 0.99).toInt()]
            println("track $id: ${p.frames / p.rate.toFloat()}s rms=${rms.toInt()} peak=$peak seam=$seam p99step=$p99 render=${ms}ms")
            assertTrue(rms > 1500 && peak < 32767 && p.frames > p.rate * 8)
            val bb = ByteBuffer.allocate(44 + p.data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            bb.put("RIFF".toByteArray()); bb.putInt(36 + p.data.size * 2); bb.put("WAVEfmt ".toByteArray()); bb.putInt(16)
            bb.putShort(1); bb.putShort(2); bb.putInt(p.rate); bb.putInt(p.rate * 4); bb.putShort(4); bb.putShort(16)
            bb.put("data".toByteArray()); bb.putInt(p.data.size * 2); for (s in p.data) bb.putShort(s)
            File(dir, "track$id.wav").writeBytes(bb.array())
        }
    }
}
