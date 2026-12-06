package com.kosta.clamshell

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock
import java.io.File
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Settings for the Plaza, the second launcher inside Clamshell. Kept in their own file so the
 * Plaza has its own icon layout, look, music and sounds, separate from the clamshell HOME.
 */
class PlazaPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("plaza", Context.MODE_PRIVATE)

    var layout: List<String?>
        get() {
            val raw = sp.getString("layout", null) ?: return emptyList()
            if (raw.isEmpty()) return emptyList()
            return raw.split('\n').map { it.ifEmpty { null } }
        }
        set(v) = sp.edit().putString("layout", v.joinToString("\n") { it ?: "" }).apply()

    var layoutInitialized: Boolean
        get() = sp.getBoolean("layoutInit", false)
        set(v) = sp.edit().putBoolean("layoutInit", v).apply()

    fun resetLayout() { sp.edit().remove("layout").putBoolean("layoutInit", false).apply() }

    /** Icon rows per page on the pad. */
    var rows: Int
        get() = sp.getInt("rows", 4).coerceIn(PlazaView.MIN_ROWS, PlazaView.MAX_ROWS)
        set(v) = sp.edit().putInt("rows", v).apply()

    /** A [PlazaTheme] id, or "auto" to follow the time of day. */
    var themeId: String
        get() = sp.getString("theme", "auto") ?: "auto"
        set(v) = sp.edit().putString("theme", v).apply()

    /** 0 = white pad, 1 = black pad. */
    var padColor: Int
        get() = sp.getInt("pad", 0).coerceIn(0, 1)
        set(v) = sp.edit().putInt("pad", v).apply()

    var music: Boolean
        get() = sp.getBoolean("music", true)
        set(v) = sp.edit().putBoolean("music", v).apply()

    /** "theme" or "track:N" (any built-in track). */
    var bgm: String
        get() = sp.getString("bgm", "theme") ?: "theme"
        set(v) = sp.edit().putString("bgm", v).apply()

    var musicVolume: Int
        get() = sp.getInt("musicVolume", 55)
        set(v) = sp.edit().putInt("musicVolume", v.coerceIn(0, 100)).apply()

    var sounds: Boolean
        get() = sp.getBoolean("sounds", true)
        set(v) = sp.edit().putBoolean("sounds", v).apply()

    var sfxVolume: Int
        get() = sp.getInt("sfxVolume", 90)
        set(v) = sp.edit().putInt("sfxVolume", v.coerceIn(0, 100)).apply()

    /** People hanging around each app's stand (1..4). */
    var crowd: Int
        get() = sp.getInt("crowd", 2).coerceIn(1, 4)
        set(v) = sp.edit().putInt("crowd", v).apply()

    /** Open apps with one tap instead of select-then-open. */
    var oneTap: Boolean
        get() = sp.getBoolean("oneTap", false)
        set(v) = sp.edit().putBoolean("oneTap", v).apply()

    /** Bumped on any change so HOME re-reads the settings. */
    var version: Int
        get() = sp.getInt("version", 0)
        set(v) = sp.edit().putInt("version", v).apply()

    fun touch() { version = version + 1 }

    // ---------------------------------------------------------------- what you use most

    /** App key -> score. Each launch adds 1 and slowly lets the old ones fade. */
    fun usage(): Map<String, Float> {
        val raw = sp.getString("usage", null) ?: return emptyMap()
        val out = HashMap<String, Float>()
        for (line in raw.split('\n')) {
            val tab = line.lastIndexOf('\t'); if (tab <= 0) continue
            line.substring(tab + 1).toFloatOrNull()?.let { out[line.substring(0, tab)] = it }
        }
        return out
    }

    fun recordLaunch(key: String) {
        val u = HashMap(usage())
        for (k in u.keys.toList()) u[k] = u[k]!! * 0.97f
        u[key] = (u[key] ?: 0f) + 1f
        val keep = u.entries.sortedByDescending { it.value }.take(40)
        sp.edit().putString("usage", keep.joinToString("\n") { it.key + "\t" + "%.3f".format(java.util.Locale.US, it.value) }).apply()
    }
}

/** One look for the Plaza: sky, ground, the square itself and the weather. */
class PlazaTheme(
    val id: String,
    val name: String,
    val skyTop: Int, val skyBottom: Int,
    val hillFar: Int, val hillNear: Int,
    val grass: Int, val grassDark: Int,
    val paveA: Int, val paveB: Int, val paveLine: Int,
    val sun: Int,
    val night: Boolean,
    val weather: Int,
    val cloud: Int,
    val music: Int,
) {
    companion object {
        const val CLEAR = 0
        const val SNOW = 1
        const val FIREFLIES = 2
        const val PETALS = 3
    }
}

object PlazaThemes {
    private fun c(v: Long) = v.toInt()

    val ALL = listOf(
        PlazaTheme("day", "Sunny Day",
            c(0xFF5CB8F5), c(0xFFCDEEFF), c(0xFF9FD6A6), c(0xFF7CC67F), c(0xFF8ED36B), c(0xFF6DB650),
            c(0xFFF4F1EA), c(0xFFE6E1D6), c(0x22000000), c(0xFFFFF4B8), false, PlazaTheme.CLEAR, c(0xF2FFFFFF), MusicSynth.PLAZA_DAY),
        PlazaTheme("dusk", "Golden Hour",
            c(0xFF6A72C9), c(0xFFFFC08A), c(0xFFB08AA6), c(0xFF8C7A8E), c(0xFF9AA864), c(0xFF79874B),
            c(0xFFF7E3CF), c(0xFFE8CDB4), c(0x26502000), c(0xFFFFB56B), false, PlazaTheme.PETALS, c(0xD9FFE2C6), MusicSynth.PLAZA_DAY),
        PlazaTheme("night", "Starlit",
            c(0xFF0B1636), c(0xFF2C3F79), c(0xFF22325E), c(0xFF1B2A4C), c(0xFF2E5B49), c(0xFF213F35),
            c(0xFF5D6C8C), c(0xFF4E5C7B), c(0x30000000), c(0xFFF2F4FF), true, PlazaTheme.FIREFLIES, c(0x55AAB8E8), MusicSynth.PLAZA_NIGHT),
        PlazaTheme("snow", "Snow Day",
            c(0xFF9DB7D6), c(0xFFE8EEF6), c(0xFFDCE6F1), c(0xFFC9D6E6), c(0xFFF3F7FB), c(0xFFD9E3EE),
            c(0xFFE9EEF4), c(0xFFDAE1EA), c(0x1C203050), c(0xFFFFFFFF), false, PlazaTheme.SNOW, c(0xE6FFFFFF), MusicSynth.PLAZA_SNOW),
    )

    /** "auto" picks by the clock: day, golden hour in the evening, starlit at night. */
    fun resolve(id: String, now: Calendar = Calendar.getInstance()): PlazaTheme {
        ALL.firstOrNull { it.id == id }?.let { return it }
        val h = now.get(Calendar.HOUR_OF_DAY)
        return when (h) { in 7..16 -> ALL[0]; in 17..19 -> ALL[1]; else -> ALL[2] }
    }

    fun label(id: String) = ALL.firstOrNull { it.id == id }?.name ?: "Time of day"
}

object PlazaMusic {
    fun resolve(ctx: Context, prefs: PlazaPrefs, theme: PlazaTheme): MusicChoice.Source {
        val n = prefs.bgm.removePrefix("track:").toIntOrNull()?.takeIf { prefs.bgm.startsWith("track:") && it in MusicChoice.TRACK_NAMES.indices }
            ?: theme.music
        return MusicChoice.Source("track:$n", { MusicLibrary.load(ctx, n) }, null)
    }

    fun label(prefs: PlazaPrefs): String =
        prefs.bgm.removePrefix("track:").toIntOrNull()?.takeIf { prefs.bgm.startsWith("track:") }?.let { MusicChoice.TRACK_NAMES.getOrNull(it) }
            ?: "Follows the look"
}

/**
 * The Plaza's own sounds: rounder and airier than the clamshell's plinks, synthesised on
 * the phone the first time they're needed.
 */
object PlazaSfx {
    const val TAP = 0
    const val SELECT = 1
    const val LAUNCH = 2
    const val PAGE = 3
    const val PICK = 4
    const val DROP = 5
    const val BACK = 6
    const val SWITCH = 7
    const val NOPE = 8
    const val POP = 9
    const val COUNT = 10

    private const val RATE = 44100

    private class Tone(val at: Float, val f0: Float, val f1: Float, val dur: Float, val amp: Float,
                       val decay: Float = 12f, val tri: Float = 0.3f, val glide: Float = 30f)

    private fun tones(id: Int): List<Tone> = when (id) {
        TAP -> listOf(Tone(0f, 1760f, 1660f, 0.06f, 0.4f, decay = 55f, tri = 0.5f))
        SELECT -> listOf(Tone(0f, 784f, 784f, 0.09f, 0.42f, decay = 28f), Tone(0.055f, 1175f, 1175f, 0.16f, 0.36f, decay = 18f),
            Tone(0.055f, 2350f, 2350f, 0.08f, 0.06f, decay = 40f, tri = 0f))
        LAUNCH -> listOf(
            Tone(0f, 392f, 523f, 0.5f, 0.28f, decay = 4f, tri = 0.6f, glide = 12f),
            Tone(0.04f, 659f, 659f, 0.45f, 0.22f, decay = 5f),
            Tone(0.09f, 784f, 784f, 0.45f, 0.22f, decay = 5f),
            Tone(0.14f, 1047f, 1047f, 0.5f, 0.24f, decay = 5f),
            Tone(0.2f, 1568f, 1568f, 0.4f, 0.1f, decay = 7f, tri = 0f),
        )
        PAGE -> listOf(Tone(0f, 520f, 880f, 0.12f, 0.22f, decay = 18f, tri = 0.8f, glide = 25f))
        PICK -> listOf(Tone(0f, 660f, 1320f, 0.13f, 0.4f, decay = 18f, glide = 30f), Tone(0.06f, 1980f, 1980f, 0.07f, 0.08f, decay = 40f, tri = 0f))
        DROP -> listOf(Tone(0f, 1320f, 700f, 0.12f, 0.36f, decay = 20f, glide = 35f), Tone(0.03f, 160f, 110f, 0.08f, 0.35f, decay = 35f, tri = 0f))
        BACK -> listOf(Tone(0f, 1047f, 1047f, 0.08f, 0.35f, decay = 24f), Tone(0.06f, 784f, 760f, 0.14f, 0.35f, decay = 16f))
        SWITCH -> listOf(
            Tone(0f, 110f, 220f, 0.35f, 0.4f, decay = 6f, tri = 0.9f, glide = 10f),
            Tone(0.12f, 880f, 880f, 0.3f, 0.2f, decay = 9f),
            Tone(0.18f, 1319f, 1319f, 0.35f, 0.2f, decay = 8f),
            Tone(0.24f, 1760f, 1760f, 0.4f, 0.16f, decay = 7f),
        )
        NOPE -> listOf(Tone(0f, 330f, 300f, 0.09f, 0.4f, decay = 22f, tri = 0.6f), Tone(0.1f, 330f, 290f, 0.11f, 0.4f, decay = 22f, tri = 0.6f))
        POP -> listOf(Tone(0f, 500f, 1400f, 0.07f, 0.3f, decay = 40f, glide = 80f))
        else -> emptyList()
    }

    fun render(id: Int): ShortArray {
        val ts = tones(id)
        val total = ts.maxOf { it.at + it.dur } + 0.03f
        val buf = FloatArray((total * RATE).toInt())
        for (t in ts) {
            val start = (t.at * RATE).toInt(); val len = (t.dur * RATE).toInt()
            var ph = 0.0
            for (i in 0 until len) {
                val x = i.toFloat() / RATE
                val f = t.f0 + (t.f1 - t.f0) * (1f - exp(-t.glide * x))
                ph += 2 * PI * f / RATE
                val frac = (ph / (2 * PI)) % 1.0
                val tri = (if (frac < 0.5) 4 * frac - 1 else 3 - 4 * frac)
                val env = (x / 0.004f).coerceAtMost(1f) * ((len - i).toFloat() / (0.01f * RATE)).coerceAtMost(1f) * exp(-t.decay * x)
                val s = sin(ph) * (1 - t.tri) + tri * t.tri * 0.8
                val idx = start + i
                if (idx < buf.size) buf[idx] += (s * env * t.amp).toFloat()
            }
        }
        return ShortArray(buf.size) { (buf[it].coerceIn(-1f, 1f) * 30000).toInt().toShort() }
    }
}

class PlazaSounds(private val ctx: Context, private val prefs: PlazaPrefs) {
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .build()
    private val ids = IntArray(PlazaSfx.COUNT)
    private val lastAt = LongArray(PlazaSfx.COUNT)
    private val audio = ctx.getSystemService(AudioManager::class.java)

    init {
        Thread {
            val dir = File(ctx.cacheDir, "plaza_sfx1").apply { mkdirs() }
            for (i in 0 until PlazaSfx.COUNT) {
                val f = File(dir, "p$i.wav")
                if (!f.exists()) runCatching { Sfx.writeWav(f, PlazaSfx.render(i)) }
                ids[i] = pool.load(f.path, 1)
            }
        }.start()
    }

    fun play(id: Int) {
        if (!prefs.sounds || id !in 0 until PlazaSfx.COUNT) return
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val sid = ids[id]; if (sid == 0) return
        val now = SystemClock.uptimeMillis()
        if (now - lastAt[id] < 50L) return
        lastAt[id] = now
        val v = prefs.sfxVolume / 100f
        val g = v * v
        if (g > 0f) pool.play(sid, g, g, 1, 0, 1f)
    }

    fun release() = pool.release()
}

/** What a person looks like; picked once from a seed so the same app keeps the same faces. */
class PalLook(seed: Int) {
    private val r = kotlin.random.Random(seed)
    val skin = SKINS[r.nextInt(SKINS.size)]
    val shirt = SHIRTS[r.nextInt(SHIRTS.size)]
    val pants = PANTS[r.nextInt(PANTS.size)]
    val shoes = SHOES[r.nextInt(SHOES.size)]
    val hair = HAIRS[r.nextInt(HAIRS.size)]
    val eyes = EYES[r.nextInt(EYES.size)]
    val hairStyle = r.nextInt(8)
    val capColor = SHIRTS[(SHIRTS.indexOf(shirt) + 3 + r.nextInt(5)) % SHIRTS.size]
    val height = 0.92f + r.nextFloat() * 0.16f
    val width = 0.92f + r.nextFloat() * 0.18f
    val browTilt = (r.nextFloat() - 0.5f) * 0.8f
    val glasses = r.nextInt(6) == 0
    val mustache = hairStyle in intArrayOf(0, 1, 5, 7) && r.nextInt(7) == 0

    companion object {
        private fun c(v: Long) = v.toInt()
        val SKINS = intArrayOf(c(0xFFFFE3CC), c(0xFFF7CFAE), c(0xFFE8B48A), c(0xFFC98E62), c(0xFF9A6440), c(0xFF6E4429), c(0xFFFFD9BD))
        val SHIRTS = intArrayOf(c(0xFFE8455A), c(0xFF2E8BEA), c(0xFF3DBB63), c(0xFFFFB52E), c(0xFF8E5BE0), c(0xFFFF7A45),
            c(0xFF14B3A3), c(0xFFF0559F), c(0xFF34557F), c(0xFFF4F6F8), c(0xFF2D3142), c(0xFF8CCBFF))
        val PANTS = intArrayOf(c(0xFF2F3E5C), c(0xFF3C4B6E), c(0xFF5B4636), c(0xFF2A2C33), c(0xFF6B7684), c(0xFFC2A57E))
        val SHOES = intArrayOf(c(0xFF2A2A2E), c(0xFFF2F2F2), c(0xFF7A4A2A), c(0xFFD9473F))
        val HAIRS = intArrayOf(c(0xFF2B1B12), c(0xFF5A3825), c(0xFF8B5A2B), c(0xFFD9AE62), c(0xFF151517), c(0xFFB0442C), c(0xFF77777F), c(0xFFF0DDB0))
        val EYES = intArrayOf(c(0xFF4B3426), c(0xFF2E6FB0), c(0xFF3F7D4A), c(0xFF3A2B22))
    }
}
