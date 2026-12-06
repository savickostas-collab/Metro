package com.kosta.clamshell

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Plucked-string synth (Karplus-Strong), six voices, streamed with low latency. */
class GuitarSynth {
    companion object { const val SR = 44100 }

    private class Pluck(val string: Int, val freq: Float, val amp: Float, val bright: Float, val muted: Boolean)
    private class Voice {
        val buf = FloatArray(2048)
        var n = 0; var idx = 0; var decay = 0.996f; var active = false; var quiet = 0
    }

    private val queue = ConcurrentLinkedQueue<Pluck>()
    private val voices = Array(6) { Voice() }
    private val rnd = java.util.Random()
    @Volatile private var running = false
    private var thread: Thread? = null
    private var lp = 0f

    fun pluck(string: Int, freq: Float, amp: Float, bright: Float, muted: Boolean) {
        queue.add(Pluck(string, freq, amp.coerceIn(0.05f, 1f), bright.coerceIn(0f, 1f), muted))
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "guitar").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() { running = false; thread?.join(300); thread = null }

    private fun excite(v: Voice, p: Pluck) {
        val n = (SR / p.freq - 0.5f).roundToInt().coerceIn(4, v.buf.size - 1)
        val ex = FloatArray(n)
        // filtered noise: harder, faster picks are brighter
        val a = 0.18f + 0.78f * p.bright
        var f = 0f
        for (i in 0 until n) { f += a * ((rnd.nextFloat() * 2f - 1f) - f); ex[i] = f }
        // picking point a fifth of the way along the string
        val pp = (n / 5).coerceAtLeast(1)
        val shaped = FloatArray(n) { i -> ex[i] - 0.6f * ex[(i + pp) % n] }
        var mean = 0f; for (x in shaped) mean += x; mean /= n
        var peak = 1e-6f; for (i in 0 until n) { shaped[i] -= mean; peak = maxOf(peak, abs(shaped[i])) }
        val g = p.amp / peak * (if (p.muted) 0.35f else 0.9f)
        if (v.active && v.n == n) {
            // re-picking a ringing string: add to what's there
            for (i in 0 until n) v.buf[(v.idx + i) % n] = v.buf[(v.idx + i) % n] * 0.35f + shaped[i] * g
        } else {
            v.n = n; v.idx = 0
            for (i in 0 until n) v.buf[i] = shaped[i] * g
        }
        // low strings ring longer; a muted string dies almost at once
        v.decay = if (p.muted) 0.93f else (0.9962f + 0.0026f * (1f - (p.freq - 80f) / 280f).coerceIn(0f, 1f))
        v.active = true; v.quiet = 0
    }

    private fun loop() {
        val min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SR).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(min, 192 * 2 * 4))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        val frames = 192
        val out = ShortArray(frames)
        track.play()
        while (running) {
            while (true) { val p = queue.poll() ?: break; excite(voices[p.string], p) }
            for (s in 0 until frames) {
                var mix = 0f
                for (v in voices) {
                    if (!v.active) continue
                    val i0 = v.idx; val i1 = if (i0 + 1 >= v.n) 0 else i0 + 1
                    val y = v.buf[i0]
                    v.buf[i0] = v.decay * 0.5f * (v.buf[i0] + v.buf[i1])
                    v.idx = i1
                    mix += y
                    if (abs(y) < 1e-4f) { if (++v.quiet > 4000) v.active = false } else v.quiet = 0
                }
                // a little warmth, then soft clip
                lp += 0.55f * (mix - lp)
                val x = lp * 0.42f
                val sc = x / (1f + abs(x))
                out[s] = (sc * 32000f).toInt().coerceIn(-32768, 32767).toShort()
            }
            track.write(out, 0, frames)
        }
        runCatching { track.stop() }
        track.release()
    }
}

class GuitarActivity : Activity(), GuitarView.Host {
    private lateinit var prefs: Prefs
    private lateinit var view: GuitarView
    private lateinit var status: StatusSource
    private lateinit var sounds: SoundBank
    private val synth = GuitarSynth()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        sounds = SoundBank(this)
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.setDecorFitsSystemWindows(false)
        view = GuitarView(this, this, synth)
        setContentView(view)
        view.setOnApplyWindowInsetsListener { _, ins ->
            val top = maxOf(ins.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top, ins.displayCutout?.safeInsetTop ?: 0)
            view.setInsets(top, ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom)
            ins
        }
        status = StatusSource(this, view)
        status.start()
        applyLook()
    }

    private fun applyLook() {
        val shell = Style.SHELLS[prefs.shell]
        val theme = Themes.resolve(this, prefs.themeId)
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        view.applyTheme(shell, theme, dark, prefs.tilt)
        sounds.enabled = prefs.sounds
        sounds.setOverrides(SfxPacks.resolve(this, theme, prefs.themeSfx))
        window.insetsController?.setSystemBarsAppearance(
            if (shell.isLight) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    override fun onResume() {
        super.onResume()
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        status.push()
        synth.start()
        view.setRunning(true)
    }

    override fun onPause() { super.onPause(); synth.stop(); view.setRunning(false) }
    override fun onDestroy() { super.onDestroy(); status.stop() }
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); applyLook() }

    override fun sfx(id: Int) { sounds.enabled = prefs.sounds; sounds.play(id) }
    override fun close() = finish()
}

class GuitarView(context: Context, private val host: Host, private val synth: GuitarSynth) : ConsoleView(context) {

    interface Host {
        fun sfx(id: Int)
        fun close()
    }

    private class Chord(val name: String, val frets: IntArray)

    private companion object {
        /** Standard tuning, low E first. */
        val OPEN = floatArrayOf(82.41f, 110f, 146.83f, 196f, 246.94f, 329.63f)
        val CHORDS = listOf(
            Chord("C", intArrayOf(-1, 3, 2, 0, 1, 0)),
            Chord("G", intArrayOf(3, 2, 0, 0, 0, 3)),
            Chord("D", intArrayOf(-1, -1, 0, 2, 3, 2)),
            Chord("A", intArrayOf(-1, 0, 2, 2, 2, 0)),
            Chord("E", intArrayOf(0, 2, 2, 1, 0, 0)),
            Chord("Am", intArrayOf(-1, 0, 2, 2, 1, 0)),
            Chord("Em", intArrayOf(0, 2, 2, 0, 0, 0)),
            Chord("Dm", intArrayOf(-1, -1, 0, 2, 3, 1)),
            Chord("F", intArrayOf(1, 3, 3, 2, 1, 1)),
            Chord("Open", intArrayOf(0, 0, 0, 0, 0, 0)),
        )
        val WOOD_TOP = 0xFFE7C48E.toInt()
        val WOOD_BOT = 0xFFD2A464.toInt()
    }

    private var chord = 0
    private var chordAt = 0L
    private val pads = Array(CHORDS.size) { RectF() }
    private val body = RectF()
    private val stringY = FloatArray(6)
    private var holeR = 0f
    private val fretboard = RectF()
    private val bridge = RectF()
    private val diagram = RectF()

    // vibration for drawing
    private val pluckAt = LongArray(6)
    private val pluckAmp = FloatArray(6)

    // pointers: last y per pointer id, for strum crossing
    private val lastY = HashMap<Int, Float>()
    private val lastT = HashMap<Int, Long>()
    private var lastPenAt = 0L
    private var penX = -1f; private var penY = -1f; private var penShow = false
    private var padPress = -1

    override fun isBusy(now: Long) = true

    override fun layoutContent() {
        val b = botScreen
        val pw = (b.width() - dp(20f) - dp(8f) * 4) / 5f
        val ph = dp(42f)
        for (i in pads.indices) {
            val row = i / 5; val col = i % 5
            val l = b.left + dp(10f) + col * (pw + dp(8f)); val t = b.top + dp(10f) + row * (ph + dp(8f))
            pads[i].set(l, t, l + pw, t + ph)
        }
        body.set(b.left, pads[5].bottom + dp(12f), b.right, b.bottom)
        val m = dp(30f)
        val sp = (body.height() - 2 * m) / 5f
        for (i in 0 until 6) stringY[i] = body.top + m + i * sp
        holeR = minOf(body.width(), body.height()) * 0.3f
        fretboard.set(body.left, body.top + dp(10f), body.left + body.width() * 0.2f, body.bottom - dp(10f))
        bridge.set(body.right - body.width() * 0.12f, stringY[0] - dp(16f), body.right - body.width() * 0.05f, stringY[5] + dp(16f))

        val dh = stage.height() * 0.56f; val dw = dh * 0.78f
        diagram.set(stage.centerX() + dp(8f), stage.top + (stage.height() - dh) / 2f + dp(6f), stage.centerX() + dp(8f) + dw, stage.top + (stage.height() + dh) / 2f + dp(6f))
    }

    private fun freq(s: Int): Float {
        val f = CHORDS[chord].frets[s]
        return OPEN[s] * 2f.pow((if (f < 0) 0 else f) / 12f)
    }

    private fun pluck(s: Int, amp: Float, bright: Float) {
        val muted = CHORDS[chord].frets[s] < 0
        synth.pluck(s, freq(s), amp, bright, muted)
        pluckAt[s] = SystemClock.uptimeMillis(); pluckAmp[s] = if (muted) amp * 0.3f else amp
    }

    // ---------------------------------------------------------------- top screen

    override fun drawTopContent(c: Canvas, now: Long) {
        val ch = CHORDS[chord]
        val pop = if (chordAt == 0L) 1f else easeOutBack(((now - chordAt) / 300f).coerceIn(0f, 1f))
        // big chord name
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold
        tp.textSize = dp(86f) * (0.8f + 0.2f * pop); tp.color = pal.text
        val nx = stage.left + (diagram.left - stage.left) / 2f
        c.drawText(ch.name, nx, stage.centerY() + dp(24f), tp)
        tp.typeface = fontReg; tp.textSize = dp(13f); tp.color = pal.subtext
        c.drawText("strum with the pen", nx, stage.centerY() + dp(54f), tp)

        // chord chart: 6 strings down, 5 frets across, the nut on top
        val d = diagram
        p.reset(); p.isAntiAlias = true
        p.color = if (pal.dark) 0x55000000 else 0x22203040
        tmp.set(d); tmp.inset(-dp(14f), -dp(26f)); tmp.offset(0f, dp(3f)); c.drawRoundRect(tmp, dp(14f), dp(14f), p)
        p.color = pal.plate; tmp.offset(0f, -dp(3f)); c.drawRoundRect(tmp, dp(14f), dp(14f), p)
        val sx = d.width() / 5f; val fy = d.height() / 5f
        p.color = pal.text; c.drawRect(d.left - dp(1f), d.top - dp(3f), d.right + dp(1f), d.top + dp(2f), p)
        p.strokeWidth = dp(1.4f); p.style = Paint.Style.STROKE
        for (f in 1..5) c.drawLine(d.left, d.top + f * fy, d.right, d.top + f * fy, p)
        for (s in 0 until 6) c.drawLine(d.left + s * sx, d.top, d.left + s * sx, d.bottom, p)
        p.style = Paint.Style.FILL
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold; tp.textSize = dp(13f)
        for (s in 0 until 6) {
            val x = d.left + s * sx
            val f = ch.frets[s]
            when {
                f < 0 -> { tp.color = pal.subtext; c.drawText("×", x, d.top - dp(9f), tp) }
                f == 0 -> { p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.6f); p.color = pal.text; c.drawCircle(x, d.top - dp(13f), dp(4.5f), p); p.style = Paint.Style.FILL }
                else -> { p.color = pal.accent; c.drawCircle(x, d.top + (f - 0.5f) * fy, dp(8.5f) * (0.7f + 0.3f * pop), p) }
            }
            // light up the strings as they ring
            val ring = ringing(s, now)
            if (ring > 0.02f) { p.color = Style.alpha(pal.accent, 0.5f * ring); c.drawRect(x - dp(2f), d.top, x + dp(2f), d.bottom, p) }
        }
    }

    private fun ringing(s: Int, now: Long): Float {
        val t = (now - pluckAt[s]) / 1000f
        if (pluckAt[s] == 0L || t > 4f) return 0f
        return pluckAmp[s] * exp(-t * 1.6f)
    }

    // ---------------------------------------------------------------- bottom screen

    override fun drawBottomContent(c: Canvas, now: Long) {
        // chord pads
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.shader = LinearGradient(0f, botScreen.top, 0f, body.top, pal.stripTop, pal.stripBot, Shader.TileMode.CLAMP)
        c.drawRect(botScreen.left, botScreen.top, botScreen.right, body.top, p); p.shader = null
        for (i in pads.indices) {
            val r = pads[i]; val sel = i == chord; val pressed = i == padPress
            p.color = if (pal.dark) 0x55000000 else 0x24203040
            tmp.set(r); tmp.offset(0f, dp(2f)); c.drawRoundRect(tmp, dp(12f), dp(12f), p)
            p.color = Color.BLACK
            p.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                if (sel) Style.mix(pal.accent, Color.WHITE, 0.25f) else pal.btnTop, if (sel) pal.accent else pal.btnBot, Shader.TileMode.CLAMP)
            tmp.set(r); if (pressed) tmp.offset(0f, dp(1f))
            c.drawRoundRect(tmp, dp(12f), dp(12f), p); p.shader = null
            tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold
            tp.textSize = if (CHORDS[i].name.length > 2) dp(14f) else dp(18f)
            tp.color = if (sel) Color.WHITE else pal.glyph
            c.drawText(CHORDS[i].name, tmp.centerX(), tmp.centerY() + dp(6f), tp)
        }

        // guitar top
        c.save(); c.clipRect(body)
        p.color = Color.BLACK; p.shader = LinearGradient(0f, body.top, 0f, body.bottom, WOOD_TOP, WOOD_BOT, Shader.TileMode.CLAMP)
        c.drawRect(body, p); p.shader = null
        p.strokeWidth = maxOf(1f, dp(0.8f)); p.style = Paint.Style.STROKE
        for (g in 0 until 34) {
            val x = body.left + body.width() * Art.h(g, 3)
            p.color = if (g % 3 == 0) 0x22704010 else 0x12704010
            c.drawLine(x, body.top, x + dp(6f) * (Art.h(g, 9) - 0.5f), body.bottom, p)
        }
        p.style = Paint.Style.FILL
        // sound hole with rosette
        val hx = body.centerX() + body.width() * 0.04f; val hy = body.centerY()
        p.color = 0xFF6E4A22.toInt(); c.drawCircle(hx, hy, holeR + dp(14f), p)
        p.color = 0xFFF3DFB8.toInt(); c.drawCircle(hx, hy, holeR + dp(10f), p)
        p.color = 0xFF2E6B5C.toInt(); c.drawCircle(hx, hy, holeR + dp(7f), p)
        p.color = 0xFFF3DFB8.toInt(); c.drawCircle(hx, hy, holeR + dp(4f), p)
        p.color = Color.BLACK; p.shader = RadialGradient(hx, hy - holeR * 0.2f, holeR, 0xFF2A1A0C.toInt(), 0xFF0C0703.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(hx, hy, holeR, p); p.shader = null
        // end of the fretboard and the bridge
        p.color = Color.BLACK; p.shader = LinearGradient(fretboard.left, 0f, fretboard.right, 0f, 0xFF2B1B12.toInt(), 0xFF3D271A.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(fretboard, p); p.shader = null
        p.color = 0xFFC9CCD1.toInt()
        for (k in 0..2) { val fx = fretboard.left + fretboard.width() * (0.2f + 0.32f * k); c.drawRect(fx, fretboard.top, fx + dp(2.5f), fretboard.bottom, p) }
        p.color = 0xFFEDE6D6.toInt(); c.drawCircle(fretboard.left + fretboard.width() * 0.55f, fretboard.centerY(), dp(4.5f), p)
        p.color = 0x55000000; tmp.set(bridge); tmp.offset(0f, dp(3f)); c.drawRoundRect(tmp, dp(6f), dp(6f), p)
        p.color = 0xFF2B1B12.toInt(); c.drawRoundRect(bridge, dp(6f), dp(6f), p)
        p.color = 0xFFF1EBDD.toInt(); c.drawRect(bridge.left + bridge.width() * 0.3f, bridge.top + dp(6f), bridge.left + bridge.width() * 0.42f, bridge.bottom - dp(6f), p)

        // strings, blurred while they ring
        val l = body.left; val r = bridge.left + bridge.width() * 0.36f
        for (s in 0 until 6) {
            val y = stringY[s]
            val thick = dp(3.6f - s * 0.45f)
            val wound = s < 4
            val col = if (wound) 0xFFC79A55.toInt() else 0xFFD9DDE2.toInt()
            val ring = ringing(s, now)
            if (ring > 0.01f) {
                val amp = dp(7f) * ring
                val wob = sin(now / 18f + s) * 0.35f + 0.65f
                val path = Path()
                val steps = 24
                for (k in 0..steps) { val u = k / steps.toFloat(); val x = l + (r - l) * u; val yy = y - amp * wob * sin(Math.PI.toFloat() * u); if (k == 0) path.moveTo(x, yy) else path.lineTo(x, yy) }
                for (k in steps downTo 0) { val u = k / steps.toFloat(); val x = l + (r - l) * u; path.lineTo(x, y + amp * wob * sin(Math.PI.toFloat() * u)) }
                path.close()
                p.color = Style.alpha(col, 0.35f); c.drawPath(path, p)
            }
            p.color = 0x55000000; c.drawRect(l, y - thick / 2 + dp(2.5f), r, y + thick / 2 + dp(2.5f), p)
            p.color = Color.BLACK; p.shader = LinearGradient(0f, y - thick / 2, 0f, y + thick / 2, Style.mix(col, Color.WHITE, 0.5f), Style.mix(col, Color.BLACK, 0.3f), Shader.TileMode.CLAMP)
            c.drawRect(l, y - thick / 2, r, y + thick / 2, p); p.shader = null
            if (wound) { p.color = 0x22000000; var x = l; while (x < r) { c.drawRect(x, y - thick / 2, x + dp(0.8f), y + thick / 2, p); x += dp(2.2f) } }
            p.color = 0xFFEDE6D6.toInt(); c.drawCircle(bridge.left + bridge.width() * 0.7f, y, dp(3.2f), p)
        }
        c.restore()

        // the pick, wherever the pen is
        if (penShow && body.contains(penX, penY)) drawPick(c, penX, penY)
    }

    private fun drawPick(c: Canvas, x: Float, y: Float) {
        val s = dp(15f)
        val path = Path()
        path.moveTo(x - s, y - s * 0.8f)
        path.cubicTo(x - s * 0.4f, y - s * 1.25f, x + s * 0.4f, y - s * 1.25f, x + s, y - s * 0.8f)
        path.cubicTo(x + s * 1.1f, y - s * 0.2f, x + s * 0.3f, y + s * 0.8f, x, y + s * 1.05f)
        path.cubicTo(x - s * 0.3f, y + s * 0.8f, x - s * 1.1f, y - s * 0.2f, x - s, y - s * 0.8f)
        path.close()
        c.save(); c.translate(0f, -s * 0.9f)   // tip sits at the pen point
        p.color = 0x55000000; c.save(); c.translate(dp(1.5f), dp(2.5f)); c.drawPath(path, p); c.restore()
        p.color = Color.BLACK; p.shader = LinearGradient(x - s, y - s, x + s, y + s, Style.mix(pal.accent, Color.WHITE, 0.35f), Style.mix(pal.accent, Color.BLACK, 0.2f), Shader.TileMode.CLAMP)
        c.drawPath(path, p); p.shader = null
        p.color = 0x40FFFFFF; c.drawCircle(x - s * 0.3f, y - s * 0.5f, s * 0.25f, p)
        c.restore()
    }

    // ---------------------------------------------------------------- touch

    private fun isPen(e: MotionEvent, i: Int): Boolean {
        val t = e.getToolType(i)
        return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun padAt(x: Float, y: Float): Int {
        for (i in pads.indices) { tmp.set(pads[i]); tmp.inset(-dp(3f), -dp(3f)); if (tmp.contains(x, y)) return i }
        return -1
    }

    private fun setChord(i: Int) {
        if (i == chord) return
        chord = i; chordAt = SystemClock.uptimeMillis()
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** Plucks every string the pick crossed between y0 and y1. */
    private fun strum(y0: Float, y1: Float, dtMs: Long, pressure: Float, pen: Boolean) {
        if (y0 == y1) return
        val speed = abs(y1 - y0) / dtMs.coerceAtLeast(1L) / dens   // dp per ms
        val amp = (0.35f + speed * 0.28f + if (pen) pressure * 0.25f else 0.1f).coerceIn(0.25f, 1f)
        val bright = (0.3f + speed * 0.25f).coerceIn(0.2f, 1f)
        val down = y1 > y0
        val order = if (down) 0 until 6 else (5 downTo 0)
        for (s in order) {
            val y = stringY[s]
            if ((y0 < y && y <= y1) || (y1 <= y && y < y0)) pluck(s, amp, bright)
        }
    }

    private fun nearestString(y: Float): Int {
        var best = -1; var bd = dp(16f)
        for (s in 0 until 6) { val d = abs(stringY[s] - y); if (d < bd) { bd = d; best = s } }
        return best
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (!isPen(e, 0)) return super.onHoverEvent(e)
        penShow = e.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        penX = e.x; penY = e.y; lastPenAt = SystemClock.uptimeMillis()
        invalidate(); return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val id = e.getPointerId(i)
                val x = e.getX(i); val y = e.getY(i)
                val pen = isPen(e, i)
                if (pen) { lastPenAt = now; penShow = true; penX = x; penY = y }
                val sb = if (e.actionMasked == MotionEvent.ACTION_DOWN) shellButtonAt(x, y) else -1
                val pad = padAt(x, y)
                when {
                    sb >= 0 -> pressedButton = sb
                    pad >= 0 -> { padPress = pad; setChord(pad) }
                    body.contains(x, y) -> {
                        // while the pen is the pick, a resting hand doesn't strum
                        if (!pen && now - lastPenAt < 1500) return true
                        lastY[id] = y; lastT[id] = now
                        val s = nearestString(y)
                        if (s >= 0) pluck(s, if (pen) 0.45f + 0.4f * e.getPressure(i) else 0.6f, 0.45f)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i)
                    val pen = isPen(e, i)
                    if (pen) { lastPenAt = now; penX = e.getX(i); penY = e.getY(i) }
                    val ly = lastY[id] ?: continue
                    var prev = ly; var prevT = lastT[id] ?: now
                    for (h in 0 until e.historySize) {
                        val hy = e.getHistoricalY(i, h); val ht = e.getHistoricalEventTime(h)
                        strum(prev, hy, ht - prevT, e.getHistoricalPressure(i, h), pen); prev = hy; prevT = ht
                    }
                    strum(prev, e.getY(i), e.eventTime - prevT, e.getPressure(i), pen)
                    lastY[id] = e.getY(i); lastT[id] = e.eventTime
                }
                if (pressedButton >= 0 && shellButtonAt(e.x, e.y) != pressedButton) pressedButton = -1
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val i = e.actionIndex; val id = e.getPointerId(i)
                lastY.remove(id); lastT.remove(id)
                if (isPen(e, i)) penShow = false
                if (e.actionMasked == MotionEvent.ACTION_UP && pressedButton >= 0) {
                    when (pressedButton) {
                        B_SELECT -> { setChord((chord - 1 + CHORDS.size) % CHORDS.size); host.sfx(Sfx.SELECT) }
                        B_START -> { setChord((chord + 1) % CHORDS.size); host.sfx(Sfx.SELECT) }
                        B_HOME -> { host.sfx(Sfx.BACK); host.close() }
                    }
                }
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { pressedButton = -1; padPress = -1; lastY.clear(); lastT.clear() }
                else padPress = -1
            }
        }
        invalidate()
        return true
    }

    // screenshots
    fun debugStrum() { val n = SystemClock.uptimeMillis(); for (s in 0 until 6) { pluckAt[s] = n - s * 40L; pluckAmp[s] = 0.9f }; chord = 5; penShow = true; penX = body.centerX() - dp(60f); penY = stringY[3] + dp(10f) }
}
