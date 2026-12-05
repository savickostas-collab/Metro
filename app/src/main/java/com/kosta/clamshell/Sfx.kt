package com.kosta.clamshell

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * UI sounds. The built-in set is original and synthesised on first launch: short, soft,
 * bubbly plinks in the spirit of a handheld's menu. Imported 3DS themes and the user's own
 * files can replace any of them.
 */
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

    /** File names accepted for a custom sound pack (first name is the canonical one). */
    val NAMES: Map<Int, List<String>> = mapOf(
        SELECT to listOf("select", "cursor", "move"),
        TICK to listOf("tick", "scroll"),
        LAUNCH to listOf("launch", "open", "start"),
        PICK to listOf("pick", "drag", "grab", "folder"),
        DROP to listOf("drop", "place"),
        BACK to listOf("back", "close", "cancel"),
        NOPE to listOf("error", "nope", "invalid"),
        BUTTON to listOf("button", "click", "tap", "frame"),
        RETURN to listOf("return", "home", "lid", "openlid"),
    )

    /** Friendly names for the settings screen. */
    val LABELS: Map<Int, String> = mapOf(
        SELECT to "Select an app", LAUNCH to "Open an app", RETURN to "Back to HOME", BACK to "Back / close",
        BUTTON to "Button press", TICK to "Scroll tick", PICK to "Pick up an icon", DROP to "Drop an icon", NOPE to "Can't do that",
    )
    val ORDER = intArrayOf(SELECT, LAUNCH, RETURN, BACK, BUTTON, TICK, PICK, DROP, NOPE)

    private const val RATE = 44100

    /** One voice: pitch glides f0 -> f1, [bright] adds a marimba-ish 4th harmonic. */
    private class Note(val at: Float, val f0: Float, val f1: Float, val dur: Float, val amp: Float,
                       val decay: Float = 10f, val bright: Float = 0.25f, val glide: Float = 30f)

    private fun notes(id: Int): List<Note> = when (id) {
        // a soft "pop": quick upward chirp settling on a woody tone
        SELECT -> listOf(Note(0f, 900f, 1480f, 0.11f, 0.55f, decay = 26f, bright = 0.3f, glide = 90f),
            Note(0.012f, 2960f, 2960f, 0.05f, 0.08f, decay = 60f, bright = 0f))
        TICK -> listOf(Note(0f, 2100f, 1900f, 0.025f, 0.16f, decay = 120f, bright = 0.1f))
        // bubbly rising run into a soft chime
        LAUNCH -> listOf(
            Note(0f, 520f, 1040f, 0.08f, 0.35f, decay = 20f, glide = 40f),
            Note(0.06f, 1046f, 1046f, 0.18f, 0.32f, decay = 12f),
            Note(0.10f, 1318f, 1318f, 0.2f, 0.3f, decay = 11f),
            Note(0.14f, 1568f, 1568f, 0.35f, 0.32f, decay = 8f),
            Note(0.14f, 2093f, 2093f, 0.35f, 0.12f, decay = 9f, bright = 0f),
        )
        PICK -> listOf(Note(0f, 600f, 1250f, 0.12f, 0.5f, decay = 18f, glide = 35f))
        DROP -> listOf(Note(0f, 1250f, 640f, 0.12f, 0.45f, decay = 20f, glide = 40f),
            Note(0.02f, 180f, 120f, 0.07f, 0.35f, decay = 40f, bright = 0f))
        BACK -> listOf(Note(0f, 1180f, 1180f, 0.07f, 0.4f, decay = 24f), Note(0.055f, 880f, 840f, 0.12f, 0.4f, decay = 18f))
        NOPE -> listOf(Note(0f, 300f, 280f, 0.08f, 0.45f, decay = 22f, bright = 0.05f), Note(0.09f, 300f, 270f, 0.1f, 0.45f, decay = 22f, bright = 0.05f))
        BUTTON -> listOf(Note(0f, 1300f, 1650f, 0.05f, 0.4f, decay = 45f, bright = 0.2f, glide = 120f))
        RETURN -> listOf(Note(0f, 1568f, 1568f, 0.15f, 0.3f, decay = 12f), Note(0.07f, 1318f, 1318f, 0.15f, 0.3f, decay = 12f),
            Note(0.14f, 1046f, 1046f, 0.3f, 0.32f, decay = 8f), Note(0.14f, 523f, 523f, 0.3f, 0.12f, decay = 9f, bright = 0f))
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
                val g = 1f - exp(-n.glide * t)
                val f = n.f0 + (n.f1 - n.f0) * g
                phase += 2 * PI * f / RATE
                val attack = (t / 0.002f).coerceAtMost(1f)
                val release = ((len - i).toFloat() / (0.005f * RATE)).coerceAtMost(1f)
                val env = attack * release * exp(-n.decay * t)
                val s = sin(phase) * (1 - n.bright) + sin(phase * 4) * n.bright * exp(-t * 40) + sin(phase * 2) * 0.08
                val idx = start + i
                if (idx < buf.size) buf[idx] += (s * env * n.amp).toFloat()
            }
        }
        return ShortArray(buf.size) { (buf[it].coerceIn(-1f, 1f) * 30000).toInt().toShort() }
    }

    fun writeWav(file: File, pcm: ShortArray, channels: Int = 1, rate: Int = RATE) {
        val dataLen = pcm.size * 2
        val bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + dataLen); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(channels.toShort())
        bb.putInt(rate); bb.putInt(rate * 2 * channels); bb.putShort((2 * channels).toShort()); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(dataLen)
        for (s in pcm) bb.putShort(s)
        FileOutputStream(file).use { it.write(bb.array()) }
    }
}

class SoundBank(private val ctx: Context) {
    private val prefs = Prefs(ctx)
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        ).build()
    private val ids = IntArray(Sfx.COUNT)
    private val overrides = IntArray(Sfx.COUNT)
    private val lastStream = IntArray(Sfx.COUNT)
    private val lastAt = LongArray(Sfx.COUNT)
    private var overrideKey = ""
    private val audio = ctx.getSystemService(AudioManager::class.java)
    var enabled = true

    init {
        Thread {
            val dir = File(ctx.cacheDir, "sfx3").apply { mkdirs() }
            for (i in 0 until Sfx.COUNT) {
                val f = File(dir, "s$i.wav")
                if (!f.exists()) runCatching { Sfx.writeWav(f, Sfx.render(i)) }
                ids[i] = pool.load(f.path, 1)
            }
        }.start()
    }

    /** Replaces individual sounds with files (event id -> audio file). Cheap if unchanged. */
    fun setOverrides(files: Map<Int, File>) {
        val key = files.entries.sortedBy { it.key }.joinToString("|") { "${it.key}=${it.value.path}:${it.value.lastModified()}" }
        if (key == overrideKey) return
        overrideKey = key
        for (i in 0 until Sfx.COUNT) {
            if (overrides[i] != 0) { pool.unload(overrides[i]); overrides[i] = 0 }
            files[i]?.takeIf { it.exists() }?.let { overrides[i] = pool.load(it.path, 1) }
        }
    }

    fun play(id: Int) {
        if (!enabled || id !in 0 until Sfx.COUNT) return
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val sid = if (overrides[id] != 0) overrides[id] else ids[id]
        if (sid == 0) return
        val now = SystemClock.uptimeMillis()
        val gap = if (id == Sfx.TICK) 75L else 45L
        if (now - lastAt[id] < gap) return
        lastAt[id] = now
        // never stack the same sound on itself
        if (lastStream[id] != 0) pool.stop(lastStream[id])
        // a launch/return cuts off whatever small click is still ringing
        if (id == Sfx.LAUNCH || id == Sfx.RETURN) for (k in intArrayOf(Sfx.SELECT, Sfx.TICK, Sfx.BUTTON)) if (lastStream[k] != 0) pool.stop(lastStream[k])
        // the slider is linear to the ear: square it so 50% really sounds about half as loud
        val level = prefs.sfxVolume / 100f
        val gain = level * level
        if (gain <= 0f) return
        val v = gain * when (id) { Sfx.TICK -> 0.3f; Sfx.LAUNCH, Sfx.RETURN -> 0.75f; else -> 0.65f }
        lastStream[id] = pool.play(sid, v, v, if (id == Sfx.TICK) 0 else 1, 0, 1f)
    }
}

/** Where replacement sounds come from: your own files first, then the theme's. */
object SfxPacks {
    fun customDir(ctx: Context) = File(ctx.filesDir, "sfx_custom").apply { mkdirs() }

    fun custom(ctx: Context): Map<Int, File> {
        val out = HashMap<Int, File>()
        for (f in customDir(ctx).listFiles() ?: emptyArray()) {
            val base = f.nameWithoutExtension.lowercase()
            for ((id, names) in Sfx.NAMES) if (base in names && id !in out) out[id] = f
        }
        return out
    }

    fun resolve(ctx: Context, theme: HomeTheme, useThemeSfx: Boolean): Map<Int, File> {
        val out = HashMap<Int, File>()
        if (useThemeSfx && theme is ImportedTheme) out.putAll(theme.sfxFiles())
        out.putAll(custom(ctx))
        return out
    }

    /** Uses one picked file for one sound, whatever it's called. */
    fun setCustom(ctx: Context, id: Int, fileName: String, bytes: ByteArray): Boolean {
        val dir = customDir(ctx)
        val ext = fileName.substringAfterLast('.', "").lowercase().ifEmpty { "audio" }
        val canon = Sfx.NAMES[id]?.get(0) ?: return false
        val isCwav = ext == "bcwav" || ext == "cwav" || (bytes.size > 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "CWAV")
        val tmpOut: File
        if (isCwav) {
            val pcm = runCatching { ThemeFormat.decodeCwav(bytes) }.getOrNull() ?: return false
            tmpOut = File(dir, "$canon.tmp.wav")
            Sfx.writeWav(tmpOut, pcm.data, pcm.channels, pcm.rate)
        } else {
            tmpOut = File(dir, "$canon.tmp.$ext")
            tmpOut.writeBytes(bytes)
            // make sure Android can actually read it as audio
            val ok = runCatching {
                val ex = android.media.MediaExtractor()
                try {
                    ex.setDataSource(tmpOut.path)
                    (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                } finally { ex.release() }
            }.getOrDefault(false)
            if (!ok) { tmpOut.delete(); return false }
        }
        for (old in dir.listFiles() ?: emptyArray()) {
            if (old != tmpOut && old.nameWithoutExtension.lowercase() in Sfx.NAMES[id]!!) old.delete()
        }
        val finalExt = if (isCwav) "wav" else ext
        return tmpOut.renameTo(File(dir, "$canon.$finalExt"))
    }

    fun resetCustom(ctx: Context, id: Int) {
        for (old in customDir(ctx).listFiles() ?: emptyArray()) if (old.nameWithoutExtension.lowercase() in Sfx.NAMES[id]!!) old.delete()
    }

    /** Copies audio files whose names match an event (select.wav, launch.ogg, ...). Returns how many matched. */
    fun importCustom(ctx: Context, files: Map<String, ByteArray>): Int {
        var n = 0
        val dir = customDir(ctx)
        for ((path, bytes) in files) {
            val name = path.substringAfterLast('/')
            val base = name.substringBeforeLast('.').lowercase()
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in setOf("wav", "ogg", "mp3", "m4a", "aac", "flac", "opus", "bcwav", "cwav")) continue
            val id = Sfx.NAMES.entries.firstOrNull { base in it.value }?.key ?: continue
            // one file per event
            for (old in dir.listFiles() ?: emptyArray()) if (old.nameWithoutExtension.lowercase() in Sfx.NAMES[id]!!) old.delete()
            val canon = Sfx.NAMES[id]!![0]
            if (ext == "bcwav" || ext == "cwav") {
                val pcm = runCatching { ThemeFormat.decodeCwav(bytes) }.getOrNull() ?: continue
                Sfx.writeWav(File(dir, "$canon.wav"), pcm.data, pcm.channels, pcm.rate)
            } else File(dir, "$canon.$ext").writeBytes(bytes)
            n++
        }
        return n
    }

    fun clearCustom(ctx: Context) { customDir(ctx).listFiles()?.forEach { it.delete() } }
}
