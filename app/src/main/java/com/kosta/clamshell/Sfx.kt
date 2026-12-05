package com.kosta.clamshell

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Original UI sounds, synthesised at first launch (no audio assets shipped). */
object Sfx {
    const val SELECT = 0
    const val TICK = 1
    const val LAUNCH = 2
    const val PICK = 3
    const val DROP = 4
    const val BACK = 5
    const val NOPE = 6
    const val BUTTON = 7
    const val RETURN = 8
    const val COUNT = 9

    private const val RATE = 44100

    private class Note(val at: Float, val f0: Float, val f1: Float, val dur: Float, val amp: Float, val decay: Float = 6f)

    private fun notes(id: Int): List<Note> = when (id) {
        SELECT -> listOf(Note(0f, 1568f, 1568f, 0.05f, 0.5f, 14f), Note(0.035f, 2349f, 2349f, 0.12f, 0.45f, 9f))
        TICK -> listOf(Note(0f, 2600f, 2200f, 0.018f, 0.22f, 40f))
        LAUNCH -> listOf(
            Note(0f, 1047f, 1047f, 0.09f, 0.42f, 10f),
            Note(0.05f, 1319f, 1319f, 0.09f, 0.42f, 10f),
            Note(0.10f, 1568f, 1568f, 0.09f, 0.42f, 10f),
            Note(0.15f, 2093f, 2093f, 0.26f, 0.45f, 6f),
            Note(0.15f, 3136f, 3136f, 0.22f, 0.12f, 8f),
        )
        PICK -> listOf(Note(0f, 880f, 1400f, 0.09f, 0.45f, 10f))
        DROP -> listOf(Note(0f, 1400f, 900f, 0.08f, 0.42f, 12f), Note(0.03f, 220f, 180f, 0.06f, 0.35f, 25f))
        BACK -> listOf(Note(0f, 1175f, 1175f, 0.06f, 0.4f, 12f), Note(0.05f, 784f, 784f, 0.12f, 0.4f, 9f))
        NOPE -> listOf(Note(0f, 330f, 330f, 0.07f, 0.4f, 10f), Note(0.07f, 262f, 262f, 0.10f, 0.4f, 10f))
        BUTTON -> listOf(Note(0f, 1760f, 1500f, 0.035f, 0.35f, 22f))
        RETURN -> listOf(Note(0f, 2093f, 2093f, 0.07f, 0.35f, 10f), Note(0.06f, 1568f, 1568f, 0.07f, 0.35f, 10f), Note(0.12f, 1047f, 1047f, 0.18f, 0.38f, 7f))
        else -> emptyList()
    }

    fun render(id: Int): ShortArray {
        val ns = notes(id)
        val total = ns.maxOf { it.at + it.dur } + 0.02f
        val buf = FloatArray((total * RATE).toInt())
        for (n in ns) {
            val start = (n.at * RATE).toInt()
            val len = (n.dur * RATE).toInt()
            var phase = 0.0
            for (i in 0 until len) {
                val t = i.toFloat() / RATE
                val f = n.f0 + (n.f1 - n.f0) * (i.toFloat() / len)
                phase += 2 * PI * f / RATE
                val attack = (t / 0.003f).coerceAtMost(1f)
                val release = ((len - i).toFloat() / (0.004f * RATE)).coerceAtMost(1f)
                val env = attack * release * exp(-n.decay * t)
                // sine plus a soft octave partial for a bell-ish tone
                val s = sin(phase) * 0.82 + sin(phase * 2) * 0.13 + sin(phase * 3) * 0.05
                val idx = start + i
                if (idx < buf.size) buf[idx] += (s * env * n.amp).toFloat()
            }
        }
        return ShortArray(buf.size) { (buf[it].coerceIn(-1f, 1f) * 30000).toInt().toShort() }
    }

    fun writeWav(file: File, pcm: ShortArray) {
        val dataLen = pcm.size * 2
        val bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + dataLen); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(RATE); bb.putInt(RATE * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(dataLen)
        for (s in pcm) bb.putShort(s)
        FileOutputStream(file).use { it.write(bb.array()) }
    }
}

class SoundBank(private val ctx: Context) {
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        ).build()
    private val ids = IntArray(Sfx.COUNT)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    var enabled = true

    init {
        Thread {
            val dir = File(ctx.cacheDir, "sfx1").apply { mkdirs() }
            for (i in 0 until Sfx.COUNT) {
                val f = File(dir, "s$i.wav")
                if (!f.exists()) runCatching { Sfx.writeWav(f, Sfx.render(i)) }
                ids[i] = pool.load(f.path, 1)
            }
        }.start()
    }

    fun play(id: Int) {
        if (!enabled) return
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val sid = ids.getOrNull(id) ?: return
        if (sid == 0) return
        val v = if (id == Sfx.TICK) 0.35f else 0.7f
        pool.play(sid, v, v, 1, 0, 1f)
    }
}
