package com.kosta.clamshell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A look for both screens: palette, background art (static part baked into bitmaps,
 * moving part drawn every frame) and a background music track.
 */
abstract class HomeTheme(val id: String, val name: String) {
    abstract fun palette(systemDark: Boolean): Palette
    /** Built-in track id from [MusicSynth], or -1. */
    open val music: Int = -1
    open val animatedTop = false
    open val animatedBottom = false
    /** Busy artwork: the clock gets a stronger shadow. */
    open val busy = false
    /** True when the top artwork is dark (light clock text); null = follow the palette. */
    open val topIsDark: Boolean? = null

    open fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = Art.stripes(c, w, h, pal, d)
    open fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = Art.dots(c, w, h, pal, d)
    /** Drawn over the top background, inside [r], every frame. [t] is seconds. */
    open fun drawTop(c: Canvas, r: RectF, t: Float, d: Float) {}
    /** Drawn over the icon-grid background (behind icons). [scroll] is 0..1 across the grid. */
    open fun drawBottom(c: Canvas, r: RectF, t: Float, scroll: Float, d: Float) {}
}

/** Shared drawing helpers. */
object Art {
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun h(i: Int, k: Int): Float {
        var x = i * 374761393 + k * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return (x and 0xFFFFFF) / 16777216f
    }

    fun vgrad(c: Canvas, w: Float, h: Float, colors: IntArray, stops: FloatArray? = null) {
        p.reset(); p.isAntiAlias = true
        p.color = Color.BLACK; p.shader = LinearGradient(0f, 0f, 0f, h, colors, stops, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
    }

    fun stripes(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        vgrad(c, w, h, intArrayOf(pal.topA, pal.topB))
        p.reset(); p.isAntiAlias = true
        p.color = pal.pattern; p.strokeWidth = 8 * d
        var x = -h
        while (x < w) { c.drawLine(x, h, x + h, 0f, p); x += 24 * d }
        p.color = Color.BLACK; p.shader = RadialGradient(w * 0.28f, h * 0.15f, w * 0.7f,
            if (pal.dark) 0x18FFFFFF else 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
    }

    /** Soft raised rounded tiles, like a tiled wall. */
    fun tiles(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        vgrad(c, w, h, intArrayOf(pal.topA, pal.topB))
        val size = 62 * d; val gap = 16 * d; val step = size + gap
        val rad = size * 0.2f
        val ox = ((w - step * kotlin.math.floor(w / step)) / 2f) - gap / 2f
        p.reset(); p.isAntiAlias = true
        var y = -size * 0.35f
        var row = 0
        while (y < h + size) {
            var x = ox - (if (row % 2 == 1) step / 2 else 0f) - step
            while (x < w + size) {
                val r = RectF(x, y, x + size, y + size)
                // drop shadow
                p.color = if (pal.dark) 0x40000000 else 0x1C3A4A5A
                c.drawRoundRect(RectF(r.left, r.top + 4 * d, r.right, r.bottom + 4 * d), rad, rad, p)
                // tile face
                p.color = Color.BLACK
                p.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                    if (pal.dark) 0x1CFFFFFF else 0xB3FFFFFF.toInt(), if (pal.dark) 0x08FFFFFF else 0x59FFFFFF, Shader.TileMode.CLAMP)
                c.drawRoundRect(r, rad, rad, p); p.shader = null
                // top highlight
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d
                p.color = if (pal.dark) 0x22FFFFFF else 0xCCFFFFFF.toInt()
                c.drawRoundRect(RectF(r.left + d, r.top + d, r.right - d, r.bottom - d), rad, rad, p)
                p.style = Paint.Style.FILL
                x += step
            }
            y += step; row++
        }
    }

    /** Top screen of the original console menu: clean white-to-grey with fine pinstripes and a soft spotlight. */
    fun classicTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        vgrad(c, w, h, intArrayOf(pal.topA, pal.topA, pal.topB), floatArrayOf(0f, 0.35f, 1f))
        p.reset(); p.isAntiAlias = false
        p.color = if (pal.dark) 0x0AFFFFFF else Style.alpha(pal.pattern, 0.55f)
        var y = 0f
        while (y < h) { c.drawRect(0f, y, w, y + 1.2f * d, p); y += 4f * d }
        p.isAntiAlias = true
        p.color = Color.BLACK; p.shader = RadialGradient(w / 2f, h * 0.42f, w * 0.62f,
            if (pal.dark) 0x1EFFFFFF else 0x99FFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        // faint floor line the banner seems to stand on
        p.color = Color.BLACK; p.shader = LinearGradient(0f, h * 0.7f, 0f, h, 0x00000000, if (pal.dark) 0x30000000 else 0x14203040, Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.7f, w, h, p); p.shader = null
    }

    /** Bottom screen: plain and light, with a very fine grid. */
    fun classicBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        p.reset(); p.isAntiAlias = false; p.color = Style.alpha(pal.dots, 0.7f)
        val sp = 12 * d
        var x = 0f; while (x < w) { c.drawRect(x, 0f, x + 0.8f * d, h, p); x += sp }
        var y = 0f; while (y < h) { c.drawRect(0f, y, w, y + 0.8f * d, p); y += sp }
    }

    fun dots(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        p.reset(); p.isAntiAlias = true; p.color = pal.dots
        val sp = 13 * d
        var y = sp / 2
        while (y < h) { var x = sp / 2; while (x < w) { c.drawCircle(x, y, 1.1f * d, p); x += sp }; y += sp }
    }

    /** Draws [b] to cover [dst] (centre crop), optionally from a source window. */
    fun cover(c: Canvas, b: Bitmap, dst: RectF, srcX: Float = -1f, srcW: Float = -1f) {
        val dstA = dst.width() / dst.height()
        val src: Rect
        if (srcW > 0) {
            val sw = min(srcW, b.width.toFloat())
            val sh = min(b.height.toFloat(), sw / dstA)
            val sy = (b.height - sh) / 2
            src = Rect(srcX.toInt(), sy.toInt(), (srcX + sw).toInt(), (sy + sh).toInt())
        } else {
            val bA = b.width.toFloat() / b.height
            src = if (bA > dstA) {
                val sw = b.height * dstA; val sx = (b.width - sw) / 2
                Rect(sx.toInt(), 0, (sx + sw).toInt(), b.height)
            } else {
                val sh = b.width / dstA; val sy = (b.height - sh) / 2
                Rect(0, sy.toInt(), b.width, (sy + sh).toInt())
            }
        }
        p.reset(); p.isFilterBitmap = true; p.isAntiAlias = true
        c.drawBitmap(b, src, dst, p)
    }

    fun bubble(c: Canvas, x: Float, y: Float, r: Float, a: Float = 1f) {
        p.reset(); p.isAntiAlias = true
        p.color = Color.BLACK; p.shader = RadialGradient(x, y, r, intArrayOf(Style.alpha(0x10FFFFFF, a), Style.alpha(0x40FFFFFF, a), Style.alpha(0x90FFFFFF.toInt(), a)),
            floatArrayOf(0f, 0.8f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = max(1f, r * 0.08f); p.color = Style.alpha(0x99FFFFFF.toInt(), a)
        c.drawCircle(x, y, r, p)
        p.style = Paint.Style.FILL; p.color = Style.alpha(0xCCFFFFFF.toInt(), a)
        c.drawOval(x - r * 0.62f, y - r * 0.66f, x - r * 0.12f, y - r * 0.32f, p)
    }

    fun sparkle(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        val path = Path()
        path.moveTo(x, y - r); path.quadTo(x, y, x + r, y); path.quadTo(x, y, x, y + r)
        path.quadTo(x, y, x - r, y); path.quadTo(x, y, x, y - r); path.close()
        p.reset(); p.isAntiAlias = true; p.color = color
        c.drawPath(path, p)
    }

    fun petal(c: Canvas, x: Float, y: Float, s: Float, rot: Float, color: Int) {
        c.save(); c.translate(x, y); c.rotate(rot)
        val path = Path()
        path.moveTo(0f, -s); path.cubicTo(s * 0.9f, -s * 0.6f, s * 0.7f, s * 0.7f, 0f, s)
        path.cubicTo(-s * 0.7f, s * 0.7f, -s * 0.9f, -s * 0.6f, 0f, -s)
        path.lineTo(s * 0.18f, -s * 0.78f); path.close()
        p.reset(); p.isAntiAlias = true; p.color = color
        c.drawPath(path, p)
        c.restore()
    }
}

// ====================================================================== built-ins

/** Which background the Basic themes use (set from Settings). */
object ThemeOptions {
    @Volatile var classic = true
    fun top(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = if (classic) Art.classicTop(c, w, h, pal, d) else Art.tiles(c, w, h, pal, d)
    fun bottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = if (classic) Art.classicBottom(c, w, h, pal, d) else Art.dots(c, w, h, pal, d)
}

class BasicTheme(id: String, name: String, private val mode: Int) : HomeTheme(id, name) {
    override val music = MusicSynth.HOME
    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = ThemeOptions.top(c, w, h, pal, d)
    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = ThemeOptions.bottom(c, w, h, pal, d)
    override fun palette(systemDark: Boolean) = when (mode) {
        1 -> Style.LIGHT; 2 -> Style.DARK; else -> if (systemDark) Style.DARK else Style.LIGHT
    }
}

/** The 3DS's coloured "Basic" themes: a tinted HOME Menu with the same layout. */
class BasicColorTheme(id: String, name: String, private val base: Int) : HomeTheme(id, name) {
    override val music = MusicSynth.HOME
    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = ThemeOptions.top(c, w, h, pal, d)
    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) = ThemeOptions.bottom(c, w, h, pal, d)
    override fun palette(systemDark: Boolean): Palette {
        fun w(f: Float) = Style.mix(base, Color.WHITE, f)
        fun k(f: Float) = Style.mix(base, 0xFF101418.toInt(), f)
        return Style.LIGHT.copy(
            topA = w(0.86f), topB = w(0.5f), pattern = Style.alpha(k(0.3f), 0.09f),
            botA = w(0.9f), botB = w(0.72f), dots = Style.alpha(k(0.3f), 0.12f),
            statusBg = 0xB3FFFFFF.toInt(), statusText = k(0.7f),
            text = k(0.78f), subtext = k(0.45f),
            frameTop = Color.WHITE, frameBot = w(0.9f), frameEdge = Style.mix(w(0.55f), 0xFF8A949E.toInt(), 0.35f),
            emptyTop = w(0.62f), emptyBot = w(0.8f), emptyEdge = w(0.5f),
            stripTop = w(0.95f), stripBot = w(0.72f), stripLine = w(0.35f),
            btnTop = Color.WHITE, btnBot = w(0.8f), btnEdge = w(0.35f), glyph = k(0.55f),
            track = w(0.6f), thumbTop = Color.WHITE, thumbBot = w(0.75f), thumbEdge = w(0.3f),
            plate = 0xF2FFFFFF.toInt(), zone = 0xB3FFFFFF.toInt(), zoneEdge = w(0.3f),
            accent = k(0.12f),
        )
    }
}

class AquaTheme : HomeTheme("aqua", "Aqua Bubbles") {
    override val music = MusicSynth.AQUA
    override val animatedTop = true
    override val animatedBottom = true
    override fun palette(systemDark: Boolean) = Style.LIGHT.copy(
        topA = 0xFFE9FAFF.toInt(), topB = 0xFF6FC6EE.toInt(), pattern = 0x00000000,
        botA = 0xFFF0FBFF.toInt(), botB = 0xFFC2E8F7.toInt(), dots = 0x1A2A7FB0,
        statusBg = 0x99FFFFFF.toInt(), text = 0xFF19435C.toInt(), subtext = 0xFF4F7A92.toInt(),
        frameBot = 0xFFE4F4FB.toInt(), frameEdge = 0xFF9FCDE3.toInt(),
        emptyTop = 0x80BFE3F3.toInt(), emptyBot = 0x80E2F4FB.toInt(), emptyEdge = 0x809CCBE0.toInt(),
        stripTop = 0xFFF5FCFF.toInt(), stripBot = 0xFFCDEBF8.toInt(), stripLine = 0xFF93C6DD.toInt(),
        btnBot = 0xFFD6EEF9.toInt(), btnEdge = 0xFF94C3DA.toInt(), glyph = 0xFF2A6C8E.toInt(),
        accent = 0xFF14A3E6.toInt(), plate = 0xE6FFFFFF.toInt(),
    )
    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.topA, 0xFFB5E6FA.toInt(), pal.topB), floatArrayOf(0f, 0.45f, 1f))
        val p = Art.p
        // light rays
        for (i in 0 until 5) {
            val a = -0.35f + i * 0.18f
            val path = Path()
            path.moveTo(w * 0.15f, -h * 0.1f)
            path.lineTo(w * 0.15f + cos(a) * w * 1.4f - h * 0.05f, sin(a + 0.9f) * h * 1.4f)
            path.lineTo(w * 0.15f + cos(a + 0.06f) * w * 1.4f, sin(a + 0.96f) * h * 1.4f)
            path.close()
            p.reset(); p.isAntiAlias = true; p.color = 0x1CFFFFFF
            c.drawPath(path, p)
        }
        // glossy waves
        for (k in 0..1) {
            val path = Path()
            val base = h * (0.78f + k * 0.1f)
            path.moveTo(0f, h)
            path.lineTo(0f, base)
            var x = 0f
            while (x <= w) { path.lineTo(x, base + sin(x / w * PI.toFloat() * 2.2f + k) * h * 0.04f); x += 6 * d }
            path.lineTo(w, h); path.close()
            p.reset(); p.isAntiAlias = true
            p.color = Color.BLACK; p.shader = LinearGradient(0f, base - h * 0.05f, 0f, h, if (k == 0) 0x55FFFFFF else 0x4D1C8FC9, 0x1028A4E0, Shader.TileMode.CLAMP)
            c.drawPath(path, p); p.shader = null
        }
    }
    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        val p = Art.p
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = 0x22FFFFFF
        for (k in 0 until 6) {
            val path = Path(); val y0 = h * (0.2f + k * 0.14f)
            path.moveTo(0f, y0); var x = 0f
            while (x <= w) { path.lineTo(x, y0 + sin(x / w * 6.3f + k) * 8 * d); x += 6 * d }
            c.drawPath(path, p)
        }
    }
    override fun drawTop(c: Canvas, r: RectF, t: Float, d: Float) {
        for (i in 0 until 16) {
            val rad = (4f + 11f * Art.h(i, 1)) * d
            val speed = (12f + 22f * Art.h(i, 2)) * d
            val span = r.height() + rad * 2 + 20 * d
            val y = r.bottom + rad - ((t * speed + Art.h(i, 3) * span) % span)
            val x = r.left + Art.h(i, 4) * r.width() + sin(t * 1.1f + i) * 6 * d
            Art.bubble(c, x, y, rad)
        }
    }
    override fun drawBottom(c: Canvas, r: RectF, t: Float, scroll: Float, d: Float) {
        for (i in 0 until 10) {
            val rad = (5f + 12f * Art.h(i, 7)) * d
            val speed = (8f + 14f * Art.h(i, 8)) * d
            val span = r.height() + rad * 2
            val y = r.bottom + rad - ((t * speed + Art.h(i, 9) * span) % span)
            val x = r.left + ((Art.h(i, 10) - scroll * 0.3f + 1f) % 1f) * r.width() + sin(t * 0.9f + i) * 5 * d
            Art.bubble(c, x, y, rad, 0.7f)
        }
    }
}

class SunsetTheme : HomeTheme("sunset", "Sunset Drive") {
    override val music = MusicSynth.SUNSET
    override val animatedTop = true
    override val busy = true
    override fun palette(systemDark: Boolean) = Style.DARK.copy(
        topA = 0xFF1B0B3A.toInt(), topB = 0xFF120826.toInt(),
        botA = 0xFF26114A.toInt(), botB = 0xFF120826.toInt(), dots = 0x22FF4FD8,
        statusBg = 0x66120826, frameTop = 0xFF4A2D74.toInt(), frameBot = 0xFF341F57.toInt(), frameEdge = 0xFF6E4AA3.toInt(),
        emptyTop = 0xFF170A2E.toInt(), emptyBot = 0xFF221042.toInt(), emptyEdge = 0xFF3A2266.toInt(),
        stripTop = 0xFF3A1F66.toInt(), stripBot = 0xFF27134A.toInt(), stripLine = 0xFF0E0520.toInt(),
        btnTop = 0xFF5A3A8C.toInt(), btnBot = 0xFF3C2466.toInt(), btnEdge = 0xFF1A0B33.toInt(), glyph = 0xFFFFD1F2.toInt(),
        track = 0xFF120826.toInt(), thumbTop = 0xFF8A5BC4.toInt(), thumbBot = 0xFF5E3A92.toInt(),
        plate = 0xE62A1450.toInt(), accent = 0xFFFF5FC8.toInt(), text = 0xFFFFF0FA.toInt(), subtext = 0xFFD9A9D0.toInt(),
    )
    private fun horizon(h: Float) = h * 0.66f
    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        val hz = horizon(h)
        val sky = intArrayOf(0xFF1B0B3A.toInt(), 0xFF5A1670.toInt(), 0xFFD9437A.toInt(), 0xFFFFA25E.toInt())
        val stops = floatArrayOf(0f, 0.4f, 0.8f, 1f)
        val p = Art.p
        p.reset(); p.isAntiAlias = true
        p.color = Color.BLACK; p.shader = LinearGradient(0f, 0f, 0f, hz, sky, stops, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, hz, p); p.shader = null
        // stars
        for (i in 0 until 40) {
            p.color = Style.alpha(Color.WHITE, 0.3f + 0.6f * Art.h(i, 5))
            c.drawCircle(Art.h(i, 1) * w, Art.h(i, 2) * hz * 0.6f, (0.6f + Art.h(i, 3)) * d, p)
        }
        // sun with cut stripes
        val sr = h * 0.25f; val sx = w * 0.5f; val sy = hz - sr * 0.25f
        p.color = Color.BLACK; p.shader = LinearGradient(0f, sy - sr, 0f, sy + sr, 0xFFFFF27A.toInt(), 0xFFFF3D8B.toInt(), Shader.TileMode.CLAMP)
        c.save(); c.clipRect(0f, 0f, w, hz)
        c.drawCircle(sx, sy, sr, p); p.shader = null
        var k = 0
        var y = sy - sr * 0.05f
        while (y < hz) {
            val th = (1.2f + k * 0.9f) * d
            val tt = (y / hz)
            p.color = Style.mix(0xFFD9437A.toInt(), 0xFFFFA25E.toInt(), ((tt - 0.8f) / 0.2f).coerceIn(0f, 1f))
            c.drawRect(sx - sr, y, sx + sr, y + th, p)
            y += th + (7f - k * 0.5f).coerceAtLeast(3f) * d; k++
        }
        c.restore()
        // mountains
        val path = Path(); path.moveTo(0f, hz)
        var x = 0f
        while (x <= w) { path.lineTo(x, hz - (abs(sin(x / w * 7f)) * 0.07f + abs(sin(x / w * 2.3f + 1f)) * 0.06f) * h); x += 4 * d }
        path.lineTo(w, hz); path.close()
        p.color = 0xFF2A0F45.toInt(); c.drawPath(path, p)
        // ground
        p.color = Color.BLACK; p.shader = LinearGradient(0f, hz, 0f, h, 0xFF2B0D4A.toInt(), 0xFF0E0420.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, hz, w, h, p); p.shader = null
        p.color = 0xFFFF6FD8.toInt(); c.drawRect(0f, hz - 0.8f * d, w, hz + 0.8f * d, p)
    }
    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        val p = Art.p
        p.reset(); p.isAntiAlias = true; p.color = 0x1FFF4FD8; p.strokeWidth = 1f * d
        val sp = 28 * d
        var x = 0f; while (x < w) { c.drawLine(x, 0f, x, h, p); x += sp }
        var y = 0f; while (y < h) { c.drawLine(0f, y, w, y, p); y += sp }
    }
    override fun drawTop(c: Canvas, r: RectF, t: Float, d: Float) {
        val hz = r.top + horizon(r.height())
        val p = Art.p
        c.save(); c.clipRect(r.left, hz, r.right, r.bottom)
        p.reset(); p.isAntiAlias = true; p.strokeWidth = 1.4f * d
        val phase = (t * 0.9f) % 1f
        for (k in 0 until 14) {
            val depth = k + 1 - phase
            val y = hz + (r.bottom - hz) * (0.9f / (depth * 0.55f + 0.1f)) * 0.12f
            if (y > r.bottom + 2) continue
            val a = ((y - hz) / (r.bottom - hz)).coerceIn(0f, 1f)
            p.color = Style.alpha(0xFFFF4FD8.toInt(), 0.25f + 0.65f * a)
            c.drawLine(r.left, y, r.right, y, p)
        }
        val cx = r.centerX()
        for (j in -10..10) {
            p.color = Style.alpha(0xFFFF4FD8.toInt(), 0.75f)
            c.drawLine(cx + j * r.width() * 0.012f, hz, cx + j * r.width() * 0.16f, r.bottom, p)
        }
        c.restore()
        // twinkle
        for (i in 0 until 8) {
            val a = 0.5f + 0.5f * sin(t * (1.5f + Art.h(i, 11)) + i * 2f)
            Art.sparkle(c, r.left + Art.h(i, 12) * r.width(), r.top + Art.h(i, 13) * (hz - r.top) * 0.55f, (2.5f + 2f * a) * d,
                Style.alpha(Color.WHITE, a * 0.9f))
        }
    }
}

class StarryTheme : HomeTheme("starry", "Starry Night") {
    override val music = MusicSynth.STARRY
    override val animatedTop = true
    override fun palette(systemDark: Boolean) = Style.DARK.copy(
        topA = 0xFF070B24.toInt(), topB = 0xFF26356E.toInt(),
        botA = 0xFF161F4A.toInt(), botB = 0xFF0A0F2A.toInt(), dots = 0x18FFFFFF,
        frameTop = 0xFF3C4A85.toInt(), frameBot = 0xFF2A366A.toInt(), frameEdge = 0xFF55639E.toInt(),
        emptyTop = 0xFF0C1230.toInt(), emptyBot = 0xFF151D45.toInt(), emptyEdge = 0xFF26306A.toInt(),
        stripTop = 0xFF2A3570.toInt(), stripBot = 0xFF1B2452.toInt(), stripLine = 0xFF080C22.toInt(),
        btnTop = 0xFF404E8E.toInt(), btnBot = 0xFF2C386E.toInt(), btnEdge = 0xFF0E1433.toInt(), glyph = 0xFFFFE9A8.toInt(),
        track = 0xFF0A0F2A.toInt(), thumbTop = 0xFF5D6CB0.toInt(), thumbBot = 0xFF3D4A88.toInt(),
        plate = 0xE6182254.toInt(), accent = 0xFFFFD45C.toInt(), text = 0xFFF5F2E6.toInt(), subtext = 0xFFB6BEDD.toInt(),
    )
    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(0xFF060A20.toInt(), 0xFF14204D.toInt(), 0xFF2D3E7A.toInt()), floatArrayOf(0f, 0.6f, 1f))
        val p = Art.p
        p.reset(); p.isAntiAlias = true
        p.color = Color.BLACK; p.shader = RadialGradient(w * 0.45f, h * 0.35f, w * 0.55f, 0x22B9C8FF, 0x00B9C8FF, Shader.TileMode.CLAMP)
        c.save(); c.rotate(-18f, w / 2, h / 2); c.scale(1f, 0.35f, w / 2, h * 0.4f)
        c.drawCircle(w * 0.45f, h * 0.35f, w * 0.55f, p); c.restore(); p.shader = null
        for (i in 0 until 90) {
            p.color = Style.alpha(Color.WHITE, 0.25f + 0.6f * Art.h(i, 21))
            c.drawCircle(Art.h(i, 22) * w, Art.h(i, 23) * h * 0.85f, (0.5f + 1.1f * Art.h(i, 24)) * d, p)
        }
        // moon
        val mx = w * 0.8f; val my = h * 0.24f; val mr = h * 0.11f
        p.color = Color.BLACK; p.shader = RadialGradient(mx, my, mr * 2.6f, 0x40FFF3C4, 0x00FFF3C4, Shader.TileMode.CLAMP)
        c.drawCircle(mx, my, mr * 2.6f, p); p.shader = null
        p.color = 0xFFFFF1BF.toInt(); c.drawCircle(mx, my, mr, p)
        p.color = 0xFF0D1638.toInt(); c.drawCircle(mx + mr * 0.45f, my - mr * 0.25f, mr * 0.85f, p)
        // hills
        for (k in 0..1) {
            val path = Path(); path.moveTo(0f, h)
            var x = 0f
            while (x <= w) { path.lineTo(x, h * (0.8f + k * 0.07f) - sin(x / w * (3f + k) + k * 2f) * h * 0.06f); x += 4 * d }
            path.lineTo(w, h); path.close()
            p.color = if (k == 0) 0xFF141E46.toInt() else 0xFF0A1030.toInt()
            c.drawPath(path, p)
        }
    }
    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        val p = Art.p; p.reset(); p.isAntiAlias = true
        for (i in 0 until 70) {
            p.color = Style.alpha(Color.WHITE, 0.15f + 0.4f * Art.h(i, 31))
            c.drawCircle(Art.h(i, 32) * w, Art.h(i, 33) * h, (0.5f + Art.h(i, 34)) * d, p)
        }
    }
    override fun drawTop(c: Canvas, r: RectF, t: Float, d: Float) {
        for (i in 0 until 24) {
            val a = (0.5f + 0.5f * sin(t * (0.8f + 1.6f * Art.h(i, 41)) + i * 1.7f)).let { it * it }
            Art.sparkle(c, r.left + Art.h(i, 42) * r.width(), r.top + Art.h(i, 43) * r.height() * 0.7f,
                (1.5f + 3.5f * a) * d, Style.alpha(0xFFFFF6D8.toInt(), 0.2f + 0.8f * a))
        }
        val cyc = 7.5f
        val k = (t / cyc).toInt()
        val u = (t % cyc) / 0.9f
        if (u < 1f) {
            val sx = r.left + r.width() * (0.15f + 0.5f * Art.h(k, 51))
            val sy = r.top + r.height() * (0.08f + 0.2f * Art.h(k, 52))
            val len = r.width() * 0.32f
            val hx = sx + len * u; val hy = sy + len * 0.38f * u
            val p = Art.p; p.reset(); p.isAntiAlias = true; p.strokeWidth = 2f * d; p.strokeCap = Paint.Cap.ROUND
            val fade = sin(u * PI.toFloat())
            p.color = Color.BLACK; p.shader = LinearGradient(hx - len * 0.3f, hy - len * 0.114f, hx, hy, 0x00FFFFFF, Style.alpha(Color.WHITE, fade), Shader.TileMode.CLAMP)
            c.drawLine(hx - len * 0.3f, hy - len * 0.114f, hx, hy, p); p.shader = null
        }
    }
}

class SakuraTheme : HomeTheme("sakura", "Sakura") {
    override val music = MusicSynth.SAKURA
    override val animatedTop = true
    override val animatedBottom = true
    override fun palette(systemDark: Boolean) = Style.LIGHT.copy(
        topA = 0xFFFFF5F9.toInt(), topB = 0xFFFFCFE0.toInt(),
        botA = 0xFFFFF8FA.toInt(), botB = 0xFFFCE4EC.toInt(), dots = 0x18D0547E,
        text = 0xFF5A2E3E.toInt(), subtext = 0xFF9A6A7C.toInt(), statusText = 0xFF6B3A4C.toInt(),
        frameBot = 0xFFFCEFF3.toInt(), frameEdge = 0xFFE8B9C9.toInt(),
        emptyTop = 0xFFF5D9E3.toInt(), emptyBot = 0xFFFBEAF0.toInt(), emptyEdge = 0xFFEBC4D2.toInt(),
        stripTop = 0xFFFFFAFC.toInt(), stripBot = 0xFFF8DDE7.toInt(), stripLine = 0xFFE3B4C5.toInt(),
        btnBot = 0xFFF7E1E9.toInt(), btnEdge = 0xFFDDAFC0.toInt(), glyph = 0xFF9B4766.toInt(),
        track = 0xFFF0CAD7.toInt(), accent = 0xFFF0548C.toInt(),
    )
    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.topA, pal.topB))
        val p = Art.p
        p.reset(); p.isAntiAlias = true
        p.color = Color.BLACK; p.shader = RadialGradient(w * 0.7f, h * 0.35f, h * 0.5f, 0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(w * 0.7f, h * 0.35f, h * 0.5f, p); p.shader = null
        for (k in 0..1) {
            val path = Path(); path.moveTo(0f, h); var x = 0f
            while (x <= w) { path.lineTo(x, h * (0.74f + 0.08f * k) - sin(x / w * (2.4f + k) + 0.6f * k) * h * 0.07f); x += 4 * d }
            path.lineTo(w, h); path.close()
            p.color = if (k == 0) 0xFFF6B9CE.toInt() else 0xFFEE9DB8.toInt()
            c.drawPath(path, p)
        }
        // branch
        p.color = 0xFF6B3F3A.toInt(); p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        val br = Path(); br.moveTo(-10 * d, h * 0.12f); br.cubicTo(w * 0.15f, h * 0.1f, w * 0.25f, h * 0.22f, w * 0.38f, h * 0.2f)
        p.strokeWidth = 6 * d; c.drawPath(br, p)
        val tw = Path(); tw.moveTo(w * 0.18f, h * 0.14f); tw.quadTo(w * 0.22f, h * 0.3f, w * 0.3f, h * 0.36f)
        p.strokeWidth = 3 * d; c.drawPath(tw, p)
        p.style = Paint.Style.FILL
        for (i in 0 until 26) {
            val bx = Art.h(i, 61) * w * 0.4f; val by = h * 0.06f + Art.h(i, 62) * h * 0.32f
            p.color = if (i % 3 == 0) 0xFFFFFFFF.toInt() else if (i % 3 == 1) 0xFFFFC4D8.toInt() else 0xFFFF9EC0.toInt()
            for (q in 0 until 5) {
                val a = q * 72f * (PI.toFloat() / 180f)
                c.drawCircle(bx + cos(a) * 3.2f * d, by + sin(a) * 3.2f * d, 2.6f * d, p)
            }
            p.color = 0xFFE0577F.toInt(); c.drawCircle(bx, by, 1.4f * d, p)
        }
    }
    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        for (i in 0 until 26) Art.petal(c, Art.h(i, 71) * w, Art.h(i, 72) * h, (3f + 3f * Art.h(i, 73)) * d, Art.h(i, 74) * 360f, 0x26E8628E)
    }
    private fun petals(c: Canvas, r: RectF, t: Float, d: Float, n: Int, seed: Int, alpha: Float) {
        for (i in 0 until n) {
            val speed = (16f + 20f * Art.h(i, seed)) * d
            val span = r.height() + 30 * d
            val y = r.top - 15 * d + ((t * speed + Art.h(i, seed + 1) * span) % span)
            val x = r.left + ((Art.h(i, seed + 2) + t * 0.02f) % 1f) * r.width() + sin(t * 1.3f + i * 1.9f) * 14 * d
            Art.petal(c, x, y, (3.5f + 2.5f * Art.h(i, seed + 3)) * d, t * (40f + 60f * Art.h(i, seed + 4)) + i * 50f,
                Style.alpha(if (i % 2 == 0) 0xFFFF9EC0.toInt() else 0xFFFFC9DA.toInt(), alpha))
        }
    }
    override fun drawTop(c: Canvas, r: RectF, t: Float, d: Float) = petals(c, r, t, d, 14, 80, 0.95f)
    override fun drawBottom(c: Canvas, r: RectF, t: Float, scroll: Float, d: Float) = petals(c, r, t, d, 7, 90, 0.55f)
}

class ChipTheme : HomeTheme("chip", "Pixel Party") {
    override val music = MusicSynth.CHIP
    override val animatedTop = true
    override val animatedBottom = true
    private var topTile: Bitmap? = null
    private var botTile: Bitmap? = null
    private val m = Matrix()
    override fun palette(systemDark: Boolean) = Style.LIGHT.copy(
        topA = 0xFFFFD35C.toInt(), topB = 0xFFFFB82E.toInt(),
        botA = 0xFFFFF6DC.toInt(), botB = 0xFFFFE7AE.toInt(),
        text = 0xFF4A3000.toInt(), subtext = 0xFF8C6420.toInt(), statusText = 0xFF5A3C00.toInt(),
        frameBot = 0xFFFFF4DA.toInt(), frameEdge = 0xFFE0B65C.toInt(),
        emptyTop = 0x99F3D58E.toInt(), emptyBot = 0x99FBE8BC.toInt(), emptyEdge = 0x99E3BF6E.toInt(),
        stripTop = 0xFFFFFBEF.toInt(), stripBot = 0xFFFFE6A6.toInt(), stripLine = 0xFFDDB060.toInt(),
        btnBot = 0xFFFFEAB8.toInt(), btnEdge = 0xFFD4A651.toInt(), glyph = 0xFF8A5A00.toInt(),
        track = 0xFFF2D48E.toInt(), accent = 0xFFFF7A00.toInt(),
    )
    private fun tile(size: Int, a: Int, b: Int): Bitmap {
        val bm = Bitmap.createBitmap(size * 2, size * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm); val p = Paint()
        p.color = a; c.drawRect(0f, 0f, size * 2f, size * 2f, p)
        p.color = b; c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p); c.drawRect(size.toFloat(), size.toFloat(), size * 2f, size * 2f, p)
        return bm
    }
    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.topA, pal.topB))
        topTile = tile((18 * d).toInt(), 0xFFFFD35C.toInt(), 0xFFFFC233.toInt())
    }
    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        Art.vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        botTile = tile((22 * d).toInt(), 0xFFFFF4D6.toInt(), 0xFFFFEBBC.toInt())
    }
    private fun checker(c: Canvas, r: RectF, tile: Bitmap?, off: Float) {
        tile ?: return
        val p = Art.p; p.reset()
        val sh = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        m.reset(); m.setRotate(45f); m.postTranslate(off, off * 0.5f); sh.setLocalMatrix(m)
        p.shader = sh; c.drawRect(r, p); p.shader = null
    }
    override fun drawTop(c: Canvas, r: RectF, t: Float, d: Float) {
        checker(c, r, topTile, t * 22 * d)
        val p = Art.p
        for (i in 0 until 6) {
            val x = r.left + Art.h(i, 91) * r.width()
            val bounce = abs(sin(t * (2f + Art.h(i, 92)) + i))
            val y = r.bottom - 12 * d - bounce * r.height() * 0.35f
            val s = 5 * d
            p.reset(); p.color = if (i % 2 == 0) 0xFFFFFFFF.toInt() else 0xFFFF7A00.toInt()
            c.drawRect(x - s, y - s, x + s, y + s, p)
            p.color = 0x33000000; c.drawRect(x - s, y + s * 0.5f, x + s, y + s, p)
        }
    }
    override fun drawBottom(c: Canvas, r: RectF, t: Float, scroll: Float, d: Float) = checker(c, r, botTile, t * 10 * d - scroll * 200 * d)
}

// ====================================================================== imported 3DS themes

class ImportedTheme(val dir: File, private val meta: JSONObject) :
    HomeTheme("custom:" + dir.name, meta.optString("name", "3DS theme")) {

    val author: String? = meta.optString("author").ifEmpty { null }
    val hasBgm get() = File(dir, "bgm.bcstm").exists() && meta.optBoolean("bgm", true)
    private val topDraw = meta.optInt("topDraw")
    private val topFrame = meta.optInt("topFrame", 1)
    private val botDraw = meta.optInt("botDraw")
    private val botFrame = meta.optInt("botFrame", 1)
    private val dark = meta.optBoolean("dark", false)

    private val topBmp: Bitmap? by lazy { load("top.png") }
    private val botBmp: Bitmap? by lazy { load("bottom.png") }
    private val extBmp: Bitmap? by lazy { load("ext.png") }
    val previewFile get() = File(dir, "preview.png")
    val hasSfx get() = (dir.listFiles() ?: emptyArray()).any { it.name.startsWith("sfx_") }

    /** The theme's own sound effects, by event id. */
    fun sfxFiles(): Map<Int, File> {
        val out = HashMap<Int, File>()
        for (f in dir.listFiles() ?: emptyArray()) {
            if (!f.name.startsWith("sfx_")) continue
            f.nameWithoutExtension.removePrefix("sfx_").toIntOrNull()?.let { out[it] = f }
        }
        return out
    }

    private fun load(n: String): Bitmap? = File(dir, n).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    private fun colors(k: String): IntArray? = meta.optJSONArray(k)?.let { a -> IntArray(a.length()) { a.getInt(it) } }

    override val animatedTop = topDraw == ThemeFormat.TOP_TEX && topFrame != ThemeFormat.TOP_SINGLE
    override val animatedBottom = botDraw == ThemeFormat.BOT_TEX && botFrame != ThemeFormat.BOT_SINGLE
    override val busy = topDraw == ThemeFormat.TOP_TEX
    override val topIsDark: Boolean? = if (meta.has("topDark")) meta.getBoolean("topDark") else null

    override fun palette(systemDark: Boolean): Palette {
        var pal = if (dark) Style.DARK else Style.LIGHT
        colors("cursor")?.let { pal = pal.copy(accent = it[1]) }
        colors("file")?.let { f ->
            pal = pal.copy(frameTop = f[2], frameBot = f[1], frameEdge = f[0])
        }
        if (meta.has("topColor")) {
            val tc = meta.getInt("topColor")
            val g = meta.optInt("topGradient") / 255f
            pal = pal.copy(topA = Style.mix(tc, Color.WHITE, 0.15f + 0.5f * g), topB = tc)
        }
        colors("inner")?.let { pal = pal.copy(botA = it[2], botB = it[1]) }
        colors("outer")?.let { o ->
            pal = pal.copy(stripTop = Style.mix(o[2], Color.WHITE, 0.3f), stripBot = o[1], stripLine = o[0])
        }
        if (botDraw == ThemeFormat.BOT_TEX) {
            // let the texture show through empty slots
            pal = pal.copy(emptyTop = Style.alpha(pal.emptyTop, 0.55f), emptyBot = Style.alpha(pal.emptyBot, 0.55f))
        }
        return pal
    }

    override fun buildTop(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        val tb = topBmp
        when {
            topDraw == ThemeFormat.TOP_TEX && tb != null -> {
                if (topFrame == ThemeFormat.TOP_SINGLE) Art.cover(c, tb, RectF(0f, 0f, w, h))
                else Art.cover(c, tb, RectF(0f, 0f, w, h), 0f, 240f * w / h)
            }
            topDraw == ThemeFormat.TOP_SOLID || topDraw == ThemeFormat.TOP_SOLID_TEX -> {
                Art.vgrad(c, w, h, intArrayOf(pal.topA, pal.topB))
                val ext = extBmp
                if (topDraw == ThemeFormat.TOP_SOLID_TEX && ext != null) {
                    val p = Art.p; p.reset(); p.isAntiAlias = true
                    val sh = BitmapShader(ext, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    val m = Matrix(); m.setScale(2 * d, 2 * d); sh.setLocalMatrix(m)
                    p.shader = sh
                    p.alpha = (meta.optInt("topTexOpacity", 128)).coerceIn(30, 255)
                    c.drawRect(0f, 0f, w, h, p); p.shader = null
                }
            }
            else -> Art.stripes(c, w, h, pal, d)
        }
    }

    override fun buildBottom(c: Canvas, w: Float, h: Float, pal: Palette, d: Float) {
        val bb = botBmp
        if (botDraw == ThemeFormat.BOT_TEX && bb != null) {
            if (botFrame == ThemeFormat.BOT_SINGLE) Art.cover(c, bb, RectF(0f, 0f, w, h))
            else Art.cover(c, bb, RectF(0f, 0f, w, h), 0f, 240f * w / h)
        } else if (botDraw == ThemeFormat.BOT_SOLID || meta.has("inner")) {
            Art.vgrad(c, w, h, intArrayOf(pal.botA, pal.botB))
        } else Art.dots(c, w, h, pal, d)
    }

    override fun drawTop(c: Canvas, r: RectF, t: Float, d: Float) {
        if (!animatedTop) return
        val tb = topBmp ?: return
        val period = if (topFrame == ThemeFormat.TOP_FAST_SCROLL) 16f else 45f
        val srcW = 240f * r.width() / r.height()
        val span = (tb.width - srcW).coerceAtLeast(0f)
        val x = span * (0.5f - 0.5f * cos(2f * PI.toFloat() * t / period))
        Art.cover(c, tb, r, x, srcW)
    }

    override fun drawBottom(c: Canvas, r: RectF, t: Float, scroll: Float, d: Float) {
        if (!animatedBottom) return
        val bb = botBmp ?: return
        val srcW = 240f * r.width() / r.height()
        val span = (bb.width - srcW).coerceAtLeast(0f)
        val f = if (botFrame == ThemeFormat.BOT_FAST_SCROLL) (scroll * 1.6f).coerceIn(0f, 1f) else scroll
        Art.cover(c, bb, r, span * f, srcW)
    }
}

object Themes {
    val BUILTIN: List<HomeTheme> = listOf(
        BasicTheme("basic", "Basic", 0),
        BasicTheme("basic_white", "Basic White", 1),
        BasicTheme("basic_black", "Basic Black", 2),
        BasicColorTheme("basic_red", "Basic Red", 0xFFE8424B.toInt()),
        BasicColorTheme("basic_pink", "Basic Pink", 0xFFF27BA8.toInt()),
        BasicColorTheme("basic_orange", "Basic Orange", 0xFFF5962A.toInt()),
        BasicColorTheme("basic_yellow", "Basic Yellow", 0xFFEBBE1A.toInt()),
        BasicColorTheme("basic_green", "Basic Green", 0xFF58B64C.toInt()),
        BasicColorTheme("basic_lightblue", "Basic Light Blue", 0xFF36B4E5.toInt()),
        BasicColorTheme("basic_blue", "Basic Blue", 0xFF3B69D6.toInt()),
        BasicColorTheme("basic_purple", "Basic Purple", 0xFF8A5BD0.toInt()),
        BasicColorTheme("basic_brown", "Basic Brown", 0xFF98683F.toInt()),
        AquaTheme(), SunsetTheme(), StarryTheme(), SakuraTheme(), ChipTheme(),
    )

    fun resolve(ctx: Context, id: String): HomeTheme {
        BUILTIN.firstOrNull { it.id == id }?.let { return it }
        if (id.startsWith("custom:")) ThemeStore.get(ctx, id.removePrefix("custom:"))?.let { return it }
        return BUILTIN[0]
    }

    fun all(ctx: Context): List<HomeTheme> = BUILTIN + ThemeStore.list(ctx)
}

/** Imported themes live in files/themes/<id>/ as decoded PNGs, the original BGM and a meta.json. */
object ThemeStore {
    private fun root(ctx: Context) = File(ctx.filesDir, "themes").apply { mkdirs() }

    fun list(ctx: Context): List<ImportedTheme> =
        (root(ctx).listFiles() ?: emptyArray()).filter { File(it, "meta.json").exists() }
            .sortedBy { it.lastModified() }
            .mapNotNull { d -> runCatching { ImportedTheme(d, JSONObject(File(d, "meta.json").readText())) }.getOrNull() }

    fun get(ctx: Context, id: String): ImportedTheme? {
        val d = File(root(ctx), id)
        val m = File(d, "meta.json")
        if (!m.exists()) return null
        return runCatching { ImportedTheme(d, JSONObject(m.readText())) }.getOrNull()
    }

    fun delete(ctx: Context, id: String) { File(root(ctx), id.removePrefix("custom:")).deleteRecursively() }

    fun loadBgm(t: ImportedTheme): Pcm? {
        val f = File(t.dir, "bgm.bcstm")
        if (!f.exists()) return null
        return runCatching { ThemeFormat.decodeBcstm(f.readBytes()) }.getOrNull()
    }

    class Result(val imported: List<ImportedTheme>, val errors: List<String>)

    /** Imports from documents the user picked (zips, body_LZ.bin, BGM.bcstm, info.smdh...). */
    fun importUris(ctx: Context, uris: List<Uri>): Result {
        val files = LinkedHashMap<String, ByteArray>()
        val errors = ArrayList<String>()
        for (u in uris) {
            val name = displayName(ctx, u) ?: u.lastPathSegment ?: "file"
            val bytes = runCatching { ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()
            if (bytes == null) { errors.add("Couldn't read $name"); continue }
            if (isZip(bytes)) {
                runCatching { unzipInto(bytes, name.substringBeforeLast('.'), files) }.onFailure { errors.add("Couldn't open $name") }
            } else files[name] = bytes
        }
        val r = importFiles(ctx, files, uris.singleOrNull()?.let { displayName(ctx, it)?.substringBeforeLast('.') })
        return Result(r.imported, errors + r.errors)
    }

    fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    fun unzipInto(bytes: ByteArray, prefix: String, out: MutableMap<String, ByteArray>) {
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val data = z.readBytes()
                val path = prefix + "/" + e.name.trimStart('/')
                if (isZip(data) && e.name.endsWith(".zip", true)) unzipInto(data, path.substringBeforeLast('.'), out)
                else out[path] = data
            }
        }
    }

    private fun displayName(ctx: Context, u: Uri): String? = runCatching {
        ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** [files] maps paths to contents; each folder that holds a theme body becomes one theme. */
    fun importFiles(ctx: Context, files: Map<String, ByteArray>, fallbackName: String?): Result {
        fun base(p: String) = p.substringAfterLast('/').lowercase()
        fun folder(p: String) = if (p.contains('/')) p.substringBeforeLast('/') else ""
        val bodies = files.keys.filter {
            val b = base(it); b == "body_lz.bin" || b == "bodycache.bin" || b == "bodycache_rd.bin" || b == "body.bin" ||
                (b.endsWith(".bin") && files[it]!!.let { d -> d.isNotEmpty() && (d[0].toInt() and 0xFF) == 0x11 })
        }
        val out = ArrayList<ImportedTheme>()
        val errors = ArrayList<String>()
        if (bodies.isEmpty()) {
            errors.add("No theme found. Pick a theme .zip, or its body_LZ.bin (and BGM.bcstm).")
            return Result(out, errors)
        }
        for (bp in bodies) {
            val dirName = folder(bp)
            val siblings = files.filterKeys { folder(it) == dirName }
            val bgm = siblings.entries.firstOrNull { base(it.key).endsWith(".bcstm") || base(it.key) == "bgmcache.bin" }?.value
                ?: if (bodies.size == 1) files.entries.firstOrNull { base(it.key).endsWith(".bcstm") }?.value else null
            val smdh = siblings.entries.firstOrNull { base(it.key).endsWith(".smdh") }?.value
            val preview = siblings.entries.firstOrNull { base(it.key).startsWith("preview") && (base(it.key).endsWith(".png") || base(it.key).endsWith(".jpg")) }?.value
            val name = smdh?.let { ThemeFormat.smdhTitle(it) }
                ?: dirName.substringAfterLast('/').ifEmpty { null }
                ?: fallbackName ?: "3DS theme"
            try {
                out.add(save(ctx, files[bp]!!, bgm, preview, name.take(40), smdh?.let { ThemeFormat.smdhAuthor(it) }))
            } catch (t: Throwable) {
                errors.add("$name: ${t.message ?: "not a valid theme"}")
            }
        }
        return Result(out, errors)
    }

    private fun savePng(px: Pixels, f: File) {
        val b = Bitmap.createBitmap(px.argb, px.w, px.h, Bitmap.Config.ARGB_8888)
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
    }

    private fun save(ctx: Context, bodyRaw: ByteArray, bgm: ByteArray?, preview: ByteArray?, name: String, author: String?): ImportedTheme {
        val body = ThemeFormat.parseBody(ThemeFormat.unpackBody(bodyRaw))
        val bgmOk = bgm != null && runCatching { ThemeFormat.decodeBcstm(bgm) }.isSuccess
        val id = UUID.randomUUID().toString().take(8)
        val dir = File(root(ctx), id).apply { mkdirs() }
        try {
            body.top?.let { savePng(it, File(dir, "top.png")) }
            body.bottom?.let { savePng(it, File(dir, "bottom.png")) }
            body.topExt?.let { savePng(it, File(dir, "ext.png")) }
            if (bgmOk) File(dir, "bgm.bcstm").writeBytes(bgm!!)
            // theme sound effects: 3DS slot -> our event
            val slotToEvent = mapOf(0 to Sfx.SELECT, 1 to Sfx.LAUNCH, 2 to Sfx.PICK, 3 to Sfx.BACK, 4 to Sfx.BUTTON, 7 to Sfx.RETURN)
            for ((slot, cwav) in body.sfx) {
                val ev = slotToEvent[slot] ?: continue
                runCatching {
                    val pcm = ThemeFormat.decodeCwav(cwav)
                    Sfx.writeWav(File(dir, "sfx_$ev.wav"), pcm.data, pcm.channels, pcm.rate)
                }
            }
            if (preview != null) File(dir, "preview.png").writeBytes(preview)
            val lum = body.bottom?.averageLuma()
                ?: body.bottomInner?.let { lumOf(it[1]) }
                ?: body.top?.averageLuma()
                ?: body.topColor?.let { lumOf(it) } ?: 0.8f
            val m = JSONObject()
            m.put("name", name)
            if (author != null) m.put("author", author)
            m.put("topDraw", body.topDraw); m.put("topFrame", body.topFrame)
            m.put("botDraw", body.bottomDraw); m.put("botFrame", body.bottomFrame)
            m.put("dark", lum < 0.45f)
            (body.top?.averageLuma() ?: body.topColor?.let { lumOf(it) })?.let { m.put("topDark", it < 0.5f) }
            m.put("bgm", bgmOk)
            body.topColor?.let { m.put("topColor", it); m.put("topGradient", body.topGradient); m.put("topTexOpacity", body.topTexOpacity) }
            fun arr(a: IntArray?) = a?.let { JSONArray().apply { it.forEach { v -> put(v) } } }
            arr(body.cursor)?.let { m.put("cursor", it) }
            arr(body.file)?.let { m.put("file", it) }
            arr(body.bottomInner)?.let { m.put("inner", it) }
            arr(body.bottomOuter)?.let { m.put("outer", it) }
            File(dir, "meta.json").writeText(m.toString())
            return ImportedTheme(dir, m)
        } catch (t: Throwable) {
            dir.deleteRecursively(); throw t
        }
    }

    private fun lumOf(c: Int) = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
}
