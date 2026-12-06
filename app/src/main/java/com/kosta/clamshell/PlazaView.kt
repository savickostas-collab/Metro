package com.kosta.clamshell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The Plaza: a second, completely separate launcher inside Clamshell.
 *
 * The phone becomes a TV with a tablet controller in front of it. On the TV, little pals hang
 * around a sunny square in groups, each group gathered under an app you use a lot. On the pad,
 * your apps sit in big framed tiles on swipeable pages. Pick an app on either screen, and it
 * floats up over the fountain on the TV; tap again to open it.
 */
@SuppressLint("ViewConstructor")
class PlazaView(context: Context, private val host: Host) : View(context), StatusTarget {

    interface Host {
        fun launchApp(app: AppEntry, bounds: Rect)
        fun showAppInfo(app: AppEntry, bounds: Rect)
        fun uninstallApp(app: AppEntry)
        fun applet(id: Int)
        fun openPlazaSettings()
        fun expandNotifications()
        fun savePlazaLayout(slots: List<String?>)
        fun plazaSfx(id: Int)
        fun switchMode()
    }

    companion object {
        const val MIN_ROWS = 3
        const val MAX_ROWS = 5
        const val COLS = 4
        const val MAX_SPOTS = 6

        private const val B_SWITCH = 200
        private const val B_HOME = 201
        private const val B_SETTINGS = 202
        private const val B_OPEN = 203
        private const val B_TRAY = 300 // + index

        private const val M_NONE = 0
        private const val M_PRESS = 1
        private const val M_SCROLL = 2
        private const val M_DRAG = 3
        private const val M_BUTTON = 4
        private const val M_TV = 5

        private const val Z_NONE = 0
        private const val Z_INFO = 1
        private const val Z_UNINSTALL = 2

        /** The pad's quick buttons: glyph to applet. */
        private val TRAY = arrayOf(
            Glyphs.BELL to HomeView.APPLET_NOTIFS,
            Glyphs.PHONE to HomeView.APPLET_PHONE,
            Glyphs.MESSAGE to HomeView.APPLET_MESSAGES,
            Glyphs.GLOBE to HomeView.APPLET_BROWSER,
            Glyphs.CAMERA to HomeView.APPLET_CAMERA,
            Glyphs.MUSIC to HomeView.APPLET_MUSIC,
            Glyphs.NOTES to HomeView.APPLET_NOTES,
        )

        /** Where the app spots stand on the square (u: -1 left..1 right, v: 0 back..1 front). */
        private val SPOT_POS = arrayOf(
            -0.52f to 0.22f, 0.52f to 0.22f, -0.66f to 0.62f, 0.66f to 0.62f, -0.30f to 0.90f, 0.32f to 0.90f,
        )
        private const val FOUNTAIN_U = 0f
        private const val FOUNTAIN_V = 0.40f
    }

    private val dens = resources.displayMetrics.density
    private fun dp(v: Float) = v * dens

    private val fontBold: Typeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/nunito_800.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
    private val fontReg: Typeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/nunito_700.ttf") }.getOrDefault(Typeface.DEFAULT)

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val tmp = RectF(); private val tmp2 = RectF()
    private val path = Path()

    // ---------------------------------------------------------------- settings

    var theme: PlazaTheme = PlazaThemes.ALL[0]; private set
    private var padDark = false
    var rows = 4; private set
    private var oneTap = false
    private var crowd = 2

    fun applySettings(theme: PlazaTheme, padDark: Boolean, rows: Int, oneTap: Boolean, crowd: Int) {
        val look = theme !== this.theme || padDark != this.padDark
        val grid = rows != this.rows
        val people = crowd != this.crowd
        this.theme = theme; this.padDark = padDark; this.rows = rows.coerceIn(MIN_ROWS, MAX_ROWS)
        this.oneTap = oneTap; this.crowd = crowd
        if (width > 0 && (look || grid)) layoutAll()
        if (people) rebuildSpots()
        invalidate()
    }

    // ---------------------------------------------------------------- status

    private var timeText = "12:00"; private var dateLong = ""
    private var battery = 100; private var charging = false
    private var net = ConsoleView.NET_NONE; private var netLevel = 0
    var notifCount = -1
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun setStatus(time: String, dShort: String, dLong: String, batt: Int, chg: Boolean, netKind: Int, level: Int) {
        timeText = time; dateLong = dLong; battery = batt; charging = chg; net = netKind; netLevel = level
        invalidate()
    }

    private var insetTop = 0; private var insetBottom = 0
    fun setInsets(top: Int, bottom: Int) {
        if (top == insetTop && bottom == insetBottom) return
        insetTop = top; insetBottom = bottom
        if (width > 0) layoutAll()
        invalidate()
    }

    private var running = false
    fun setRunning(on: Boolean) { running = on; lastStep = 0L; if (on) invalidate() }

    // ---------------------------------------------------------------- apps

    private var apps: Map<String, AppEntry> = emptyMap()
    private var slots: MutableList<String?> = ArrayList()
    private var usage: Map<String, Float> = emptyMap()

    fun setApps(newApps: Map<String, AppEntry>, newSlots: MutableList<String?>) {
        apps = newApps; slots = newSlots
        if (selectedKey != null && selectedKey !in apps) selectedKey = null
        clampScroll(); rebuildSpots(); invalidate()
    }

    fun setUsage(u: Map<String, Float>) { usage = u; rebuildSpots(); invalidate() }

    // ---------------------------------------------------------------- geometry

    private val tv = RectF()
    private val stand = RectF()
    private val pad = RectF()
    private val padScreen = RectF()
    private val tray = RectF()
    private val gridArea = RectF()
    private val dotsRow = RectF()
    private val bar = RectF()
    private val openR = RectF()
    private val btnSwitch = RectF(); private val btnHome = RectF(); private val btnSettings = RectF()
    private val trayRects = Array(TRAY.size) { RectF() }
    private val zoneInfo = RectF(); private val zoneUninstall = RectF()

    private var horizon = 0f
    private var plazaCx = 0f; private var plazaCy = 0f; private var plazaRx = 0f; private var plazaRy = 0f

    private var cellW = 0f; private var cellH = 0f; private var tile = 0f

    private var tvBg: Bitmap? = null
    private var padBg: Bitmap? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) layoutAll()
    }

    private fun layoutAll() {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val usable = h - insetBottom
        tv.set(0f, 0f, w, (usable * 0.41f).coerceAtLeast(dp(200f)))
        stand.set(0f, tv.bottom, w, tv.bottom + dp(16f))
        pad.set(0f, stand.bottom - dp(2f), w, h)
        val rowH = dp(68f)
        padScreen.set(dp(12f), pad.top + dp(16f), w - dp(12f), usable - rowH)
        tray.set(padScreen.left, padScreen.top, padScreen.right, padScreen.top + dp(54f))
        bar.set(padScreen.left, padScreen.bottom - dp(54f), padScreen.right, padScreen.bottom)
        dotsRow.set(padScreen.left, bar.top - dp(22f), padScreen.right, bar.top)
        gridArea.set(padScreen.left, tray.bottom + dp(6f), padScreen.right, dotsRow.top)

        cellW = gridArea.width() / COLS
        cellH = gridArea.height() / rows
        tile = min(cellW, cellH) * 0.80f

        // quick buttons along the tray
        val b = dp(38f); val cy = tray.centerY()
        val n = TRAY.size
        val gap = ((tray.width() - dp(24f) - n * b) / (n - 1f)).coerceAtLeast(dp(2f))
        val total = n * b + (n - 1) * gap
        val sx = tray.centerX() - total / 2f
        for (i in 0 until n) trayRects[i].set(sx + i * (b + gap), cy - b / 2, sx + i * (b + gap) + b, cy + b / 2)
        zoneInfo.set(tray.left + dp(8f), tray.top + dp(6f), tray.centerX() - dp(4f), tray.bottom - dp(6f))
        zoneUninstall.set(tray.centerX() + dp(4f), tray.top + dp(6f), tray.right - dp(8f), tray.bottom - dp(6f))

        val oh = dp(36f)
        openR.set(bar.right - dp(10f) - dp(104f), bar.centerY() - oh / 2, bar.right - dp(10f), bar.centerY() + oh / 2)

        val rowCy = padScreen.bottom + rowH / 2 + dp(2f)
        val hr = dp(21f); val sr = dp(17f)
        btnHome.set(w / 2 - hr, rowCy - hr, w / 2 + hr, rowCy + hr)
        btnSwitch.set(dp(52f) - sr, rowCy - sr, dp(52f) + sr, rowCy + sr)
        btnSettings.set(w - dp(52f) - sr, rowCy - sr, w - dp(52f) + sr, rowCy + sr)

        horizon = tv.top + tv.height() * 0.40f
        val floorH = tv.bottom - horizon
        plazaCx = w / 2f
        plazaCy = horizon + floorH * 0.58f
        plazaRx = w * 0.60f
        plazaRy = floorH * 0.50f

        buildTvBackground()
        buildPadBackground()
        clampScroll()
        rebuildSpots()
    }

    // ---------------------------------------------------------------- the square: world <-> screen

    private fun wx(u: Float, v: Float) = plazaCx + u * plazaRx * (0.74f + 0.26f * v)
    private fun wy(v: Float) = plazaCy - plazaRy + v * 2f * plazaRy * 0.94f
    private fun wscale(v: Float) = 0.62f + 0.58f * v

    // ---------------------------------------------------------------- backgrounds

    private fun buildTvBackground() {
        val w = tv.width().toInt().coerceAtLeast(1); val h = tv.height().toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val t = theme
        val q = Paint(Paint.ANTI_ALIAS_FLAG)
        val hz = horizon - tv.top

        // sky
        q.color = Color.BLACK; q.shader = LinearGradient(0f, 0f, 0f, hz + dp(30f), t.skyTop, t.skyBottom, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), hz + dp(40f), q); q.shader = null

        val rnd = Random(42)
        if (t.night) {
            for (i in 0 until 90) {
                q.color = Style.alpha(Color.WHITE, 0.3f + rnd.nextFloat() * 0.6f)
                c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * hz * 0.95f, dp(0.6f + rnd.nextFloat() * 1.1f), q)
            }
        }
        // sun or moon, with a soft glow
        val sx = w * if (t.night) 0.68f else 0.34f
        val sy = hz * if (t.night) 0.50f else 0.56f
        val sr = dp(if (t.night) 17f else 24f)
        q.color = Color.BLACK; q.shader = RadialGradient(sx, sy, sr * 4f, Style.alpha(t.sun, 0.45f), Style.alpha(t.sun, 0f), Shader.TileMode.CLAMP)
        c.drawCircle(sx, sy, sr * 4f, q); q.shader = null
        q.color = t.sun; c.drawCircle(sx, sy, sr, q)
        if (t.night) { q.color = t.skyTop; c.drawCircle(sx + sr * 0.45f, sy - sr * 0.25f, sr * 0.86f, q) }

        // far hills, near hills
        fun hills(base: Float, amp: Float, color: Int, seed: Int, bumps: Int) {
            val r = Random(seed)
            path.reset(); path.moveTo(0f, h.toFloat()); path.lineTo(0f, base)
            val step = w / bumps.toFloat()
            var x = 0f
            for (i in 0 until bumps) {
                val peak = base - amp * (0.5f + r.nextFloat() * 0.5f)
                path.quadTo(x + step * 0.5f, peak, x + step, base - amp * 0.15f * r.nextFloat())
                x += step
            }
            path.lineTo(w.toFloat(), h.toFloat()); path.close()
            q.color = color; c.drawPath(path, q)
        }
        hills(hz + dp(2f), dp(34f), t.hillFar, 3, 4)
        hills(hz + dp(10f), dp(20f), t.hillNear, 9, 6)

        // trees along the back
        val tr = Random(5)
        for (i in 0 until 9) {
            val x = (i + 0.3f + tr.nextFloat() * 0.4f) * w / 9f
            if (abs(x - w / 2f) < w * 0.14f) continue
            val y = hz + dp(14f) + tr.nextFloat() * dp(6f)
            val r = dp(9f + tr.nextFloat() * 6f)
            q.color = Style.mix(t.grassDark, Color.BLACK, 0.35f); c.drawRect(x - dp(1.6f), y - r * 0.2f, x + dp(1.6f), y + r * 0.9f, q)
            q.color = Style.mix(t.grassDark, t.hillNear, 0.3f); c.drawCircle(x, y - r * 0.4f, r, q)
            q.color = Style.alpha(Color.WHITE, if (t.night) 0.05f else 0.12f); c.drawCircle(x - r * 0.3f, y - r * 0.7f, r * 0.45f, q)
        }

        // the lawn
        q.color = Color.BLACK; q.shader = LinearGradient(0f, hz + dp(12f), 0f, h.toFloat(), t.grass, t.grassDark, Shader.TileMode.CLAMP)
        c.drawRect(0f, hz + dp(12f), w.toFloat(), h.toFloat(), q); q.shader = null

        // the paved square: an oval of rings with a soft edge
        val cx = plazaCx - tv.left; val cy = plazaCy - tv.top
        tmp.set(cx - plazaRx - dp(6f), cy - plazaRy - dp(3f), cx + plazaRx + dp(6f), cy + plazaRy + dp(5f))
        q.color = Style.alpha(Color.BLACK, 0.12f); c.drawOval(tmp, q)
        tmp.set(cx - plazaRx, cy - plazaRy, cx + plazaRx, cy + plazaRy)
        q.color = Color.BLACK; q.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, t.paveB, t.paveA, Shader.TileMode.CLAMP)
        c.drawOval(tmp, q); q.shader = null
        q.style = Paint.Style.STROKE; q.strokeWidth = dp(1.2f); q.color = t.paveLine
        for (k in 1..5) {
            val f = k / 6f
            tmp2.set(cx - plazaRx * f, cy - plazaRy * f, cx + plazaRx * f, cy + plazaRy * f)
            c.drawOval(tmp2, q)
        }
        for (k in 0 until 16) {
            val a = k * PI.toFloat() * 2f / 16f
            c.drawLine(cx + cos(a) * plazaRx * 1f / 6f, cy + sin(a) * plazaRy * 1f / 6f, cx + cos(a) * plazaRx, cy + sin(a) * plazaRy, q)
        }
        q.style = Paint.Style.FILL
        // light from above, darker toward the front edge
        q.color = Color.BLACK; q.shader = RadialGradient(cx, cy - plazaRy * 0.4f, plazaRx, Style.alpha(Color.WHITE, if (t.night) 0.06f else 0.22f), 0x00FFFFFF, Shader.TileMode.CLAMP)
        tmp.set(cx - plazaRx, cy - plazaRy, cx + plazaRx, cy + plazaRy); c.drawOval(tmp, q); q.shader = null

        // lamp posts on the square's edge
        for (u in floatArrayOf(-0.92f, 0.92f)) {
            val lx = wx(u, 0.12f) - tv.left; val ly = wy(0.12f) - tv.top
            val s = wscale(0.12f)
            q.color = Style.mix(t.paveLine or 0xFF000000.toInt(), Color.DKGRAY, 0.6f)
            c.drawRect(lx - dp(1.6f) * s, ly - dp(46f) * s, lx + dp(1.6f) * s, ly, q)
            tmp.set(lx - dp(5f) * s, ly - dp(54f) * s, lx + dp(5f) * s, ly - dp(44f) * s); c.drawRoundRect(tmp, dp(2f), dp(2f), q)
            if (t.night) {
                q.color = Color.BLACK; q.shader = RadialGradient(lx, ly - dp(49f) * s, dp(40f) * s, 0x88FFE7A8.toInt(), 0x00FFE7A8, Shader.TileMode.CLAMP)
                c.drawCircle(lx, ly - dp(49f) * s, dp(40f) * s, q); q.shader = null
                q.color = 0xFFFFF0C2.toInt()
            } else q.color = 0xFFF6F2E2.toInt()
            tmp.set(lx - dp(3.6f) * s, ly - dp(52.5f) * s, lx + dp(3.6f) * s, ly - dp(45.5f) * s); c.drawRoundRect(tmp, dp(1.5f), dp(1.5f), q)
        }

        // the screen's soft vignette
        q.color = Color.BLACK; q.shader = RadialGradient(w / 2f, h / 2f, max(w, h) * 0.75f, intArrayOf(0x00000000, 0x00000000, 0x3A000000), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), q); q.shader = null

        tvBg?.recycle(); tvBg = bmp
    }

    // pad body + screen colours
    private val padBase get() = if (padDark) 0xFF25282D.toInt() else 0xFFF3F4F6.toInt()
    private val padHi get() = if (padDark) 0xFF4A4F57.toInt() else 0xFFFFFFFF.toInt()
    private val padLo get() = if (padDark) 0xFF0F1013.toInt() else 0xFFC6CCD4.toInt()
    private val padInk get() = if (padDark) 0xFFDDE2E8.toInt() else 0xFF5B636D.toInt()
    private val scrDark get() = theme.night
    private val scrText get() = if (scrDark) 0xFFF1F4F8.toInt() else 0xFF3B434C.toInt()
    private val scrSub get() = if (scrDark) 0xFF9AA6B4.toInt() else 0xFF8B949E.toInt()
    private val accent = 0xFF27B8F2.toInt()

    private fun buildPadBackground() {
        val w = width; val h = height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val q = Paint(Paint.ANTI_ALIAS_FLAG)

        // the room behind everything
        q.color = Color.BLACK; q.shader = LinearGradient(0f, stand.top, 0f, h.toFloat(), 0xFF2E3440.toInt(), 0xFF1B1F27.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, stand.top, w.toFloat(), h.toFloat(), q); q.shader = null

        // the TV's lower bezel
        q.color = Color.BLACK; q.shader = LinearGradient(0f, stand.top, 0f, stand.bottom, 0xFF26292F.toInt(), 0xFF101114.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(stand, q); q.shader = null
        q.color = 0x30FFFFFF; c.drawRect(stand.left, stand.top, stand.right, stand.top + dp(1f), q)

        // pad body
        val r = dp(28f)
        q.color = 0x66000000; tmp.set(pad.left + dp(2f), pad.top + dp(3f), pad.right - dp(2f), pad.bottom + r); c.drawRoundRect(tmp, r, r, q)
        tmp.set(pad.left, pad.top, pad.right, pad.bottom + r)
        q.color = Color.BLACK; q.shader = LinearGradient(0f, pad.top, 0f, pad.bottom, intArrayOf(padHi, padBase, Style.mix(padBase, padLo, 0.4f)), floatArrayOf(0f, 0.12f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, r, r, q); q.shader = null
        q.style = Paint.Style.STROKE; q.strokeWidth = dp(1f); q.color = Style.alpha(padHi, 0.8f)
        tmp.inset(dp(1f), dp(1f)); c.drawRoundRect(tmp, r, r, q); q.style = Paint.Style.FILL
        // speaker holes either side of the buttons
        q.color = Style.alpha(padLo, 0.55f)
        for (side in intArrayOf(-1, 1)) {
            val bx = if (side < 0) dp(100f) else w - dp(100f)
            val by = btnHome.centerY()
            for (i in -2..2) for (j in -1..1) if (abs(i) + abs(j) < 3) c.drawCircle(bx + i * dp(5f), by + j * dp(5f), dp(1.3f), q)
        }

        // screen bezel + glass
        val sr = dp(12f)
        tmp.set(padScreen); tmp.inset(-dp(5f), -dp(5f))
        q.color = 0xFF14161A.toInt(); c.drawRoundRect(tmp, sr + dp(4f), sr + dp(4f), q)
        q.color = Color.BLACK
        if (scrDark) q.shader = LinearGradient(0f, padScreen.top, 0f, padScreen.bottom, 0xFF2A3346.toInt(), 0xFF171C27.toInt(), Shader.TileMode.CLAMP)
        else q.shader = LinearGradient(0f, padScreen.top, 0f, padScreen.bottom, 0xFFFDFEFF.toInt(), 0xFFE4E9EF.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(padScreen, sr, sr, q); q.shader = null
        // diagonal pinstripes on the screen background
        c.save(); path.reset(); path.addRoundRect(padScreen, sr, sr, Path.Direction.CW); c.clipPath(path)
        q.color = if (scrDark) 0x0AFFFFFF else 0x0B2B5A7A
        q.strokeWidth = dp(1.5f)
        var x = padScreen.left - padScreen.height()
        while (x < padScreen.right) { c.drawLine(x, padScreen.bottom, x + padScreen.height(), padScreen.top, q); x += dp(9f) }
        // tray + bottom bar bands
        q.color = if (scrDark) 0x33000000 else 0x99FFFFFF.toInt(); c.drawRect(tray, q)
        q.color = if (scrDark) 0x1FFFFFFF else 0x14000000; c.drawRect(tray.left, tray.bottom - dp(1f), tray.right, tray.bottom, q)
        q.color = if (scrDark) 0x33000000 else 0x99FFFFFF.toInt(); c.drawRect(bar, q)
        q.color = if (scrDark) 0x1FFFFFFF else 0x14000000; c.drawRect(bar.left, bar.top, bar.right, bar.top + dp(1f), q)
        c.restore()

        padBg?.recycle(); padBg = bmp
    }

    // ---------------------------------------------------------------- spots and pals

    private class Spot(val key: String, val u: Float, val v: Float, val seed: Int) { var bornAt = 0L }

    private class Pal(val look: PalLook, var spot: Int, var u: Float, var v: Float) {
        var tu = u; var tv = v
        var walking = false
        var wait = 0f
        var phase = 0f
        var facing = 1f
        var emote = -1
        var emoteUntil = 0L
        var hopAt = -100000L
        var blinkAt = 0L
        var bornAt = 0L
    }

    private val spots = ArrayList<Spot>()
    private val pals = ArrayList<Pal>()
    private val rnd = Random(SystemClock.uptimeMillis())

    private fun rebuildSpots() {
        val ranked = usage.entries.filter { it.key in apps }.sortedByDescending { it.value }.map { it.key }.toMutableList()
        for (k in slots) { if (ranked.size >= MAX_SPOTS) break; if (k != null && k in apps && k !in ranked) ranked.add(k) }
        val keys = ranked.take(MAX_SPOTS)
        val same = keys == spots.map { it.key } && pals.size == keys.size * crowd
        if (same) return
        val now = SystemClock.uptimeMillis()
        val old = spots.associateBy { it.key }
        spots.clear(); spotRect.clear()
        for ((i, k) in keys.withIndex()) {
            val (u, v) = SPOT_POS[i]
            spots.add(Spot(k, u, v, k.hashCode()).also { it.bornAt = old[k]?.bornAt ?: now })
        }
        val oldPals = pals.groupBy { p -> old.values.toList().getOrNull(p.spot)?.key }
        pals.clear()
        for ((si, s) in spots.withIndex()) {
            val mine = oldPals[s.key]
            for (j in 0 until crowd) {
                val prev = mine?.getOrNull(j)
                val pal = prev?.also { it.spot = si } ?: Pal(PalLook(s.seed * 31 + j * 977), si,
                    s.u + (rnd.nextFloat() - 0.5f) * 0.3f, (s.v + (rnd.nextFloat() - 0.5f) * 0.2f).coerceIn(0.05f, 0.98f)).also {
                    it.bornAt = now + j * 120L + si * 90L; it.wait = rnd.nextFloat() * 2f; it.facing = if (rnd.nextBoolean()) 1f else -1f
                }
                pals.add(pal)
            }
        }
    }

    private fun keepOnSquare(u: Float, v: Float): Pair<Float, Float> {
        var uu = u; var vv = v.coerceIn(0.04f, 0.98f)
        val dv = (vv - 0.5f) * 2f
        val r = sqrt(uu * uu + dv * dv)
        if (r > 0.95f) { uu *= 0.95f / r; vv = 0.5f + dv * 0.95f / r / 2f }
        // don't walk into the fountain
        val fu = uu - FOUNTAIN_U; val fv = (vv - FOUNTAIN_V) * 2.2f
        val fd = sqrt(fu * fu + fv * fv)
        if (fd < 0.24f) { val k = 0.24f / max(fd, 0.001f); uu = FOUNTAIN_U + fu * k; vv = FOUNTAIN_V + fv * k / 2.2f }
        return uu to vv
    }

    private var lastStep = 0L

    private fun stepPals(now: Long) {
        val dt = if (lastStep == 0L) 0f else ((now - lastStep) / 1000f).coerceAtMost(0.1f)
        lastStep = now
        if (dt <= 0f) return
        val sel = selectedKey
        for (pal in pals) {
            val s = spots.getOrNull(pal.spot) ?: continue
            if (now < pal.bornAt) continue
            if (pal.walking) {
                val du = pal.tu - pal.u; val dv = (pal.tv - pal.v) * 1.6f
                val d = hypot(du, dv)
                val speed = 0.16f * dt
                if (d <= speed) {
                    pal.u = pal.tu; pal.v = pal.tv; pal.walking = false
                    pal.wait = 1.2f + rnd.nextFloat() * 3.5f
                    if (rnd.nextFloat() < 0.3f) { pal.emote = rnd.nextInt(6); pal.emoteUntil = now + 1800L }
                } else {
                    pal.u += du / d * speed; pal.v += dv / d * speed / 1.6f
                    if (abs(du) > 0.002f) pal.facing = if (du > 0) 1f else -1f
                    pal.phase += dt * 11f
                }
            } else {
                pal.wait -= dt
                if (sel != null && s.key == sel) {
                    // everyone in the chosen group turns to look at the fountain
                    pal.facing = if (FOUNTAIN_U > pal.u) 1f else -1f
                } else if (pal.wait <= 0f) {
                    val roam = rnd.nextFloat()
                    val (bu, bv) = when {
                        roam < 0.08f && spots.size > 1 -> spots[rnd.nextInt(spots.size)].let { it.u to it.v }
                        roam < 0.14f -> FOUNTAIN_U + (rnd.nextFloat() - 0.5f) * 0.6f to FOUNTAIN_V + 0.18f
                        else -> s.u to s.v
                    }
                    val (nu, nv) = keepOnSquare(bu + (rnd.nextFloat() - 0.5f) * 0.36f, bv + (rnd.nextFloat() - 0.5f) * 0.22f)
                    pal.tu = nu; pal.tv = nv; pal.walking = true
                }
            }
        }
    }

    // ---------------------------------------------------------------- selection + launch

    var selectedKey: String? = null; private set
    private var selectAt = -100000L
    private var launchingKey: String? = null
    private var launchAt = -100000L
    private var tvOnAt = -100000L

    private fun select(key: String?, fromTv: Boolean = false) {
        if (key == selectedKey) return
        selectedKey = key
        selectAt = SystemClock.uptimeMillis()
        if (key != null) {
            host.plazaSfx(PlazaSfx.SELECT)
            val si = spots.indexOfFirst { it.key == key }
            if (si >= 0) for (pal in pals) if (pal.spot == si) { pal.hopAt = selectAt + rnd.nextInt(160); pal.emote = 0; pal.emoteUntil = selectAt + 1500L }
            if (fromTv) slots.indexOf(key).takeIf { it >= 0 }?.let { goToPage(it / perPage()) }
        }
        invalidate()
    }

    private fun launch(key: String) {
        val app = apps[key] ?: return
        if (launchingKey != null) return
        selectedKey = key
        launchingKey = key
        launchAt = SystemClock.uptimeMillis()
        host.plazaSfx(PlazaSfx.LAUNCH)
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val i = slots.indexOf(key)
        val bounds = Rect()
        if (i >= 0) { tileRect(i, tmp); tmp.roundOut(bounds) } else tv.roundOut(bounds)
        postDelayed({ host.launchApp(app, bounds) }, 280L)
        invalidate()
    }

    /** Back from an app. */
    fun onReturn() { launchingKey = null; pressedSlot = -1; invalidate() }

    /** The TV flicks on (used when switching to the Plaza). */
    fun powerOn() { tvOnAt = SystemClock.uptimeMillis(); lastStep = 0L; invalidate() }

    fun homePressed() {
        if (mode == M_DRAG) cancelDrag()
        if (selectedKey != null) { select(null); host.plazaSfx(PlazaSfx.BACK) }
        else if (page() != 0) goToPage(0)
        invalidate()
    }

    fun handleBack(): Boolean {
        if (mode == M_DRAG) { cancelDrag(); return true }
        if (selectedKey != null) { select(null); host.plazaSfx(PlazaSfx.BACK); return true }
        return false
    }

    // ---------------------------------------------------------------- pages

    private fun perPage() = COLS * rows
    private fun pageCount(): Int {
        val used = (slots.indexOfLast { it != null } + 1).coerceAtLeast(1)
        val n = ceil(used / perPage().toFloat()).toInt().coerceAtLeast(1)
        return if (mode == M_DRAG) n + 1 else n
    }

    private var scroll = 0f
    private var snapFrom = 0f; private var snapTo = 0f; private var snapAt = -100000L

    private fun page() = (scroll / gridArea.width().coerceAtLeast(1f) + 0.5f).toInt().coerceIn(0, pageCount() - 1)
    private fun maxScroll() = (pageCount() - 1) * gridArea.width()
    private fun clampScroll() { scroll = scroll.coerceIn(0f, max(0f, maxScroll())) }

    private fun goToPage(pg: Int) {
        val target = pg.coerceIn(0, pageCount() - 1) * gridArea.width()
        if (abs(target - scroll) < 1f) { scroll = target; return }
        if (page() != pg) host.plazaSfx(PlazaSfx.PAGE)
        snapFrom = scroll; snapTo = target; snapAt = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun tileRect(i: Int, out: RectF) {
        val pp = perPage()
        val pg = i / pp; val k = i % pp
        val col = k % COLS; val row = k / COLS
        val cx = gridArea.left + pg * gridArea.width() - scroll + (col + 0.5f) * cellW
        val cy = gridArea.top + (row + 0.5f) * cellH
        out.set(cx - tile / 2, cy - tile / 2, cx + tile / 2, cy + tile / 2)
    }

    private fun slotAt(x: Float, y: Float): Int {
        if (!gridArea.contains(x, y)) return -1
        val gx = x - gridArea.left + scroll
        val pg = (gx / gridArea.width()).toInt()
        val col = ((gx - pg * gridArea.width()) / cellW).toInt().coerceIn(0, COLS - 1)
        val row = ((y - gridArea.top) / cellH).toInt().coerceIn(0, rows - 1)
        return pg * perPage() + row * COLS + col
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        val pbg = padBg ?: return
        val now = SystemClock.uptimeMillis()
        stepPals(now)
        if (now - snapAt < 320L) {
            val t = easeOutCubic((now - snapAt) / 320f)
            scroll = snapFrom + (snapTo - snapFrom) * t
        } else if (snapAt > 0 && mode != M_SCROLL) { scroll = snapTo.coerceIn(0f, max(0f, maxScroll())); snapAt = 0 }

        c.drawBitmap(pbg, 0f, 0f, null)
        drawTv(c, now)
        drawPadScreen(c, now)
        drawPadButtons(c)

        if (running) {
            val busy = mode == M_DRAG || mode == M_SCROLL || now - snapAt < 340L || now - selectAt < 900L ||
                    now - launchAt < 700L || now - tvOnAt < 900L
            if (busy) postInvalidateOnAnimation() else postInvalidateDelayed(33)
        }
    }

    // ---- TV

    private fun drawTv(c: Canvas, now: Long) {
        c.save(); c.clipRect(tv)
        tvBg?.let { c.drawBitmap(it, tv.left, tv.top, null) }
        val t = (now % 3_600_000L) / 1000f
        drawClouds(c, t)
        if (theme.night) drawTwinkles(c, t)
        drawFountain(c, t)
        drawCrowd(c, now, t)
        drawWeather(c, t)
        drawHologram(c, now, t)
        drawTvStatus(c)
        drawTvPower(c, now)
        c.restore()
    }

    private fun drawClouds(c: Canvas, t: Float) {
        p.style = Paint.Style.FILL; p.shader = null
        p.color = theme.cloud
        val w = tv.width()
        for (i in 0 until 4) {
            val speed = dp(5f + i * 2.2f)
            val span = w + dp(160f)
            val x = ((i * 0.27f * span + t * speed) % span) - dp(80f)
            val y = tv.top + (horizon - tv.top) * (0.18f + 0.17f * ((i * 37) % 3))
            val s = dp(14f + (i % 3) * 5f)
            c.drawCircle(x, y, s, p); c.drawCircle(x + s * 1.1f, y - s * 0.35f, s * 1.2f, p)
            c.drawCircle(x + s * 2.2f, y, s * 0.95f, p)
            tmp.set(x - s * 0.2f, y - s * 0.2f, x + s * 2.6f, y + s * 0.8f); c.drawRoundRect(tmp, s * 0.5f, s * 0.5f, p)
        }
    }

    private fun drawTwinkles(c: Canvas, t: Float) {
        val r = Random(77)
        for (i in 0 until 14) {
            val x = r.nextFloat() * tv.width(); val y = tv.top + r.nextFloat() * (horizon - tv.top) * 0.8f
            val a = (0.5f + 0.5f * sin(t * (1.5f + r.nextFloat() * 2f) + i)).coerceIn(0f, 1f)
            p.color = Style.alpha(Color.WHITE, a); val s = dp(2.2f)
            c.drawLine(x - s, y, x + s, y, p.apply { strokeWidth = dp(0.8f) }); c.drawLine(x, y - s, x, y + s, p)
        }
    }

    private fun drawFountain(c: Canvas, t: Float) {
        val x = wx(FOUNTAIN_U, FOUNTAIN_V); val y = wy(FOUNTAIN_V); val s = wscale(FOUNTAIN_V)
        val rx = dp(44f) * s; val ry = dp(15f) * s
        p.style = Paint.Style.FILL; p.shader = null
        // basin wall
        val stone = if (theme.night) 0xFF7B88A6.toInt() else 0xFFD9D3C7.toInt()
        val stoneDark = Style.mix(stone, Color.BLACK, 0.22f)
        tmp.set(x - rx, y - ry + dp(6f) * s, x + rx, y + ry + dp(6f) * s); p.color = stoneDark; c.drawOval(tmp, p)
        c.drawRect(x - rx, y, x + rx, y + dp(6f) * s, p)
        tmp.set(x - rx, y - ry, x + rx, y + ry); p.color = stone; c.drawOval(tmp, p)
        // water
        tmp.set(x - rx * 0.86f, y - ry * 0.8f, x + rx * 0.86f, y + ry * 0.8f)
        p.color = Color.BLACK; p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, 0xFF7FD6F7.toInt(), 0xFF3AA6E0.toInt(), Shader.TileMode.CLAMP)
        c.drawOval(tmp, p); p.shader = null
        // ripples
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f)
        for (k in 0 until 2) {
            val f = ((t * 0.5f + k * 0.5f) % 1f)
            p.color = Style.alpha(Color.WHITE, 0.55f * (1f - f))
            tmp.set(x - rx * 0.8f * f, y - ry * 0.7f * f, x + rx * 0.8f * f, y + ry * 0.7f * f); c.drawOval(tmp, p)
        }
        p.style = Paint.Style.FILL
        // centre column and the jet
        p.color = stone; c.drawRect(x - dp(3.5f) * s, y - dp(16f) * s, x + dp(3.5f) * s, y, p)
        tmp.set(x - dp(9f) * s, y - dp(20f) * s, x + dp(9f) * s, y - dp(14f) * s); c.drawOval(tmp, p)
        for (k in 0 until 10) {
            val f = ((t * 0.9f + k / 10f) % 1f)
            val dir = if (k % 2 == 0) 1f else -1f
            val spread = (k % 5) / 5f + 0.3f
            val px = x + dir * spread * dp(22f) * s * f
            val py = y - dp(18f) * s - (dp(26f) * s) * (4f * f * (1f - f)) + dp(18f) * s * f
            p.color = Style.alpha(0xFFDFF6FF.toInt(), 0.9f * (1f - f * 0.6f))
            c.drawCircle(px, py, dp(1.8f) * s, p)
        }
    }

    private fun drawCrowd(c: Canvas, now: Long, t: Float) {
        // spots and pals together, back to front
        depthItems.clear()
        for ((i, s) in spots.withIndex()) depthItems.add(DepthItem(s.v - 0.001f, i, null))
        for (pl in pals) if (now >= pl.bornAt) depthItems.add(DepthItem(pl.v, pl.spot, pl))
        depthItems.sortBy { it.v }
        for (it in depthItems) {
            val pal = it.pal
            if (pal == null) drawSpotIcon(c, now, t, it.spot) else drawPal(c, now, t, pal)
        }
    }

    private class DepthItem(val v: Float, val spot: Int, val pal: Pal?)
    private val depthItems = ArrayList<DepthItem>()
    private val spotRect = HashMap<Int, RectF>()

    private fun drawSpotIcon(c: Canvas, now: Long, t: Float, i: Int) {
        val s = spots[i]
        val app = apps[s.key] ?: return
        val sc = wscale(s.v)
        val x = wx(s.u, s.v); val ground = wy(s.v)
        val size = dp(38f) * sc
        val bob = sin(t * 2f + i) * dp(2.5f) * sc
        val y = ground - dp(54f) * sc + bob
        val born = ((now - s.bornAt) / 400f).coerceIn(0f, 1f)
        val chosen = s.key == selectedKey
        val pop = if (chosen) 1f + 0.12f * easeOutBack(((now - selectAt) / 350f).coerceIn(0f, 1f)) else 1f
        val k = easeOutBack(born) * pop
        if (k <= 0.01f) return
        // shadow on the ground
        p.color = Style.alpha(Color.BLACK, 0.16f); tmp.set(x - size * 0.4f, ground - dp(3f) * sc, x + size * 0.4f, ground + dp(3f) * sc); c.drawOval(tmp, p)
        c.save(); c.scale(k, k, x, y)
        val r = RectF(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
        val hit = (size / 2 + dp(6f)) * k
        spotRect.getOrPut(i) { RectF() }.set(x - hit, y - hit, x + hit, y + hit)
        // a little bubble with a tail
        val pad = dp(4f) * sc
        tmp.set(r); tmp.inset(-pad, -pad)
        p.color = Style.alpha(Color.BLACK, 0.18f); tmp2.set(tmp); tmp2.offset(0f, dp(2f)); c.drawRoundRect(tmp2, size * 0.3f, size * 0.3f, p)
        p.color = if (chosen) accent else Color.WHITE
        c.drawRoundRect(tmp, size * 0.3f, size * 0.3f, p)
        path.reset(); path.moveTo(x - dp(5f) * sc, tmp.bottom - dp(1f)); path.lineTo(x, tmp.bottom + dp(6f) * sc); path.lineTo(x + dp(5f) * sc, tmp.bottom - dp(1f)); path.close()
        c.drawPath(path, p)
        c.drawBitmap(app.icon, null, r, bmpPaint)
        c.restore()
    }

    private fun drawPal(c: Canvas, now: Long, t: Float, pal: Pal) {
        val sc = wscale(pal.v)
        val x = wx(pal.u, pal.v); val ground = wy(pal.v)
        val look = pal.look
        val h = dp(30f) * sc * look.height
        val w = dp(15f) * sc * look.width
        val born = easeOutBack(((now - pal.bornAt) / 380f).coerceIn(0f, 1f))
        if (born <= 0.01f) return
        val hopT = (now - pal.hopAt) / 520f
        val hop = if (hopT in 0f..1f) sin(hopT * PI.toFloat()) * dp(12f) * sc else 0f
        val walkBob = if (pal.walking) abs(sin(pal.phase)) * dp(2.2f) * sc else sin(t * 2.4f + pal.look.height * 9f) * dp(0.6f) * sc
        val by = ground - hop - walkBob

        // shadow
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(Color.BLACK, 0.2f * (1f - hop / (dp(30f) * sc)))
        tmp.set(x - w * 0.62f, ground - dp(2.2f) * sc, x + w * 0.62f, ground + dp(2.2f) * sc); c.drawOval(tmp, p)

        c.save(); c.scale(born, born, x, ground)
        // feet
        val step = if (pal.walking) sin(pal.phase) * w * 0.22f else 0f
        p.color = 0xFF3A3F47.toInt()
        tmp.set(x - w * 0.42f + step, by - dp(3.2f) * sc, x - w * 0.04f + step, by + dp(0.6f) * sc); c.drawRoundRect(tmp, dp(2f), dp(2f), p)
        tmp.set(x + w * 0.04f - step, by - dp(3.2f) * sc, x + w * 0.42f - step, by + dp(0.6f) * sc); c.drawRoundRect(tmp, dp(2f), dp(2f), p)
        // body
        val bodyTop = by - h * 0.62f
        tmp.set(x - w / 2, bodyTop, x + w / 2, by - dp(2.4f) * sc)
        p.color = Color.BLACK; p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, Style.mix(look.shirt, Color.WHITE, 0.18f), Style.mix(look.shirt, Color.BLACK, 0.12f), Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, w * 0.45f, w * 0.45f, p); p.shader = null
        // arms (swing while walking, wave when picked)
        val chosen = spots.getOrNull(pal.spot)?.key == selectedKey && selectedKey != null
        val swing = if (pal.walking) sin(pal.phase) * w * 0.18f else 0f
        p.color = Style.mix(look.shirt, Color.BLACK, 0.08f)
        c.drawCircle(x - w * 0.55f, bodyTop + h * 0.26f + swing, w * 0.17f, p)
        val wave = if (chosen) -h * 0.32f + sin(t * 14f) * w * 0.1f else -swing
        c.drawCircle(x + w * 0.55f, bodyTop + h * 0.26f + wave, w * 0.17f, p)
        // head
        val hr = w * 0.62f
        val hx = x; val hy = bodyTop - hr * 0.72f
        p.color = look.skin; c.drawCircle(hx, hy, hr, p)
        // hair
        p.color = look.hair
        when (look.hairStyle) {
            0 -> { tmp.set(hx - hr, hy - hr * 1.05f, hx + hr, hy + hr * 0.2f); c.drawArc(tmp, 180f, 180f, true, p) }
            1 -> { tmp.set(hx - hr * 1.05f, hy - hr * 1.1f, hx + hr * 1.05f, hy + hr * 0.4f); c.drawArc(tmp, 170f, 200f, true, p) }
            2 -> { tmp.set(hx - hr, hy - hr * 1.05f, hx + hr, hy + hr * 0.1f); c.drawArc(tmp, 180f, 180f, true, p); c.drawCircle(hx, hy - hr * 1.05f, hr * 0.38f, p) }
            3 -> {
                path.reset(); path.moveTo(hx - hr, hy - hr * 0.1f)
                for (k in 0..3) { val a = hx - hr + k * hr * 0.5f; path.lineTo(a + hr * 0.25f, hy - hr * 1.35f); path.lineTo(a + hr * 0.5f, hy - hr * 0.55f) }
                path.lineTo(hx + hr, hy - hr * 0.1f); path.close(); c.drawPath(path, p)
            }
            else -> {
                // a cap in the shirt colour
                p.color = Style.mix(look.shirt, Color.BLACK, 0.15f)
                tmp.set(hx - hr, hy - hr * 1.05f, hx + hr, hy + hr * 0.15f); c.drawArc(tmp, 180f, 180f, true, p)
                tmp.set(hx + pal.facing * hr * 0.1f - hr * 0.2f, hy - hr * 0.32f, hx + pal.facing * hr * 1.35f, hy - hr * 0.08f)
                if (pal.facing < 0) tmp.set(hx - hr * 1.35f, hy - hr * 0.32f, hx + hr * 0.2f, hy - hr * 0.08f)
                c.drawRoundRect(tmp, hr * 0.12f, hr * 0.12f, p)
            }
        }
        // face: eyes look where they're going
        val ex = hx + pal.facing * hr * 0.18f
        val blink = ((now / 3200L + pal.look.hashCode()) % 7L == 0L) && (now % 3200L) < 140L
        p.color = 0xFF2A2A30.toInt()
        if (blink) {
            c.drawRect(ex - hr * 0.42f, hy + hr * 0.05f, ex - hr * 0.18f, hy + hr * 0.13f, p)
            c.drawRect(ex + hr * 0.18f, hy + hr * 0.05f, ex + hr * 0.42f, hy + hr * 0.13f, p)
        } else {
            tmp.set(ex - hr * 0.38f, hy - hr * 0.1f, ex - hr * 0.2f, hy + hr * 0.26f); c.drawOval(tmp, p)
            tmp.set(ex + hr * 0.2f, hy - hr * 0.1f, ex + hr * 0.38f, hy + hr * 0.26f); c.drawOval(tmp, p)
        }
        if (look.glasses) {
            p.style = Paint.Style.STROKE; p.strokeWidth = max(dp(0.8f) * sc, 1f)
            c.drawCircle(ex - hr * 0.29f, hy + hr * 0.08f, hr * 0.24f, p); c.drawCircle(ex + hr * 0.29f, hy + hr * 0.08f, hr * 0.24f, p)
            p.style = Paint.Style.FILL
        }
        p.color = Style.alpha(0xFFFF7A8A.toInt(), 0.45f)
        c.drawCircle(ex - hr * 0.55f, hy + hr * 0.42f, hr * 0.16f, p); c.drawCircle(ex + hr * 0.55f, hy + hr * 0.42f, hr * 0.16f, p)
        // smile
        p.style = Paint.Style.STROKE; p.strokeWidth = max(dp(0.9f) * sc, 1f); p.color = 0xFF2A2A30.toInt(); p.strokeCap = Paint.Cap.ROUND
        tmp.set(ex - hr * 0.2f, hy + hr * 0.22f, ex + hr * 0.2f, hy + hr * 0.5f)
        c.drawArc(tmp, 20f, 140f, false, p)
        p.style = Paint.Style.FILL; p.strokeCap = Paint.Cap.BUTT
        c.restore()

        if (pal.emote >= 0 && now < pal.emoteUntil) drawEmote(c, hx, hy - hr * 1.6f - dp(8f) * sc, sc, pal.emote, ((pal.emoteUntil - now) / 1800f))
    }

    private fun drawEmote(c: Canvas, x: Float, y: Float, sc: Float, kind: Int, life: Float) {
        val a = (life * 4f).coerceIn(0f, 1f)
        val s = dp(15f) * sc
        p.color = Style.alpha(Color.WHITE, 0.95f * a)
        tmp.set(x - s * 0.75f, y - s * 0.62f, x + s * 0.75f, y + s * 0.62f); c.drawRoundRect(tmp, s * 0.4f, s * 0.4f, p)
        path.reset(); path.moveTo(x - s * 0.18f, tmp.bottom - 1f); path.lineTo(x, tmp.bottom + s * 0.28f); path.lineTo(x + s * 0.18f, tmp.bottom - 1f); path.close(); c.drawPath(path, p)
        val ink = when (kind) { 0 -> 0xFFFF4F79.toInt(); 1 -> 0xFF5B6BFF.toInt(); 2 -> 0xFFFFB300.toInt(); else -> 0xFF4A535C.toInt() }
        val col = Style.alpha(ink, a)
        when (kind) {
            0 -> { // heart
                val r = s * 0.17f
                p.color = col
                c.drawCircle(x - r * 0.95f, y - r * 0.4f, r * 1.05f, p); c.drawCircle(x + r * 0.95f, y - r * 0.4f, r * 1.05f, p)
                path.reset(); path.moveTo(x - r * 1.95f, y - r * 0.15f); path.lineTo(x, y + r * 1.9f); path.lineTo(x + r * 1.95f, y - r * 0.15f); path.close(); c.drawPath(path, p)
            }
            1 -> Glyphs.draw(c, Glyphs.MUSIC, x, y, s * 0.8f, col, Color.WHITE)
            2 -> Glyphs.draw(c, Glyphs.STAR, x, y, s * 0.85f, col, Color.WHITE)
            else -> {
                tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textAlign = Paint.Align.CENTER; tp.textSize = s * 0.72f; tp.color = col
                c.drawText(if (kind == 3) "!" else if (kind == 4) "?" else "…", x, y + s * 0.25f, tp)
            }
        }
    }

    private fun drawWeather(c: Canvas, t: Float) {
        val w = tv.width(); val h = tv.height()
        when (theme.weather) {
            PlazaTheme.SNOW -> {
                val r = Random(9)
                p.color = 0xEEFFFFFF.toInt()
                for (i in 0 until 60) {
                    val sp = 14f + r.nextFloat() * 22f
                    val x0 = r.nextFloat() * w; val y0 = r.nextFloat() * h
                    val y = tv.top + ((y0 + t * dp(sp)) % (h + dp(10f))) - dp(5f)
                    val x = (x0 + sin(t * 0.8f + i) * dp(10f)) % w
                    c.drawCircle(x, y, dp(1.2f + r.nextFloat() * 1.6f), p)
                }
            }
            PlazaTheme.FIREFLIES -> {
                val r = Random(13)
                for (i in 0 until 18) {
                    val x = (r.nextFloat() * w + sin(t * 0.4f + i * 1.7f) * dp(30f) + w) % w
                    val y = horizon + r.nextFloat() * (tv.bottom - horizon) * 0.9f + cos(t * 0.6f + i) * dp(8f)
                    val a = (0.5f + 0.5f * sin(t * 2.5f + i * 2.1f)).coerceIn(0f, 1f)
                    p.color = Color.BLACK; p.shader = RadialGradient(x, y, dp(7f), Style.alpha(0xFFE8FF8A.toInt(), 0.6f * a), 0x00E8FF8A, Shader.TileMode.CLAMP)
                    c.drawCircle(x, y, dp(7f), p); p.shader = null
                    p.color = Style.alpha(0xFFF8FFD0.toInt(), a); c.drawCircle(x, y, dp(1.4f), p)
                }
            }
            PlazaTheme.PETALS -> {
                val r = Random(21)
                for (i in 0 until 26) {
                    val sp = 10f + r.nextFloat() * 14f
                    val x0 = r.nextFloat() * w; val y0 = r.nextFloat() * h
                    val y = tv.top + ((y0 + t * dp(sp)) % (h + dp(10f))) - dp(5f)
                    val x = (x0 + t * dp(9f) + sin(t + i) * dp(12f)) % w
                    p.color = if (i % 3 == 0) 0xE6FFD7A1.toInt() else 0xE6FFB7C9.toInt()
                    c.save(); c.rotate((t * 90f + i * 40f) % 360f, x, y)
                    tmp.set(x - dp(3f), y - dp(1.6f), x + dp(3f), y + dp(1.6f)); c.drawOval(tmp, p)
                    c.restore()
                }
            }
        }
    }

    private fun drawHologram(c: Canvas, now: Long, t: Float) {
        val key = selectedKey ?: return
        val app = apps[key] ?: return
        val x = wx(FOUNTAIN_U, FOUNTAIN_V); val base = wy(FOUNTAIN_V) - dp(20f) * wscale(FOUNTAIN_V)
        val inT = ((now - selectAt) / 420f).coerceIn(0f, 1f)
        val launching = launchingKey == key
        val lt = if (launching) ((now - launchAt) / 450f).coerceIn(0f, 1f) else 0f
        val size = dp(64f) * (0.4f + 0.6f * easeOutBack(inT)) * (1f + lt * 1.6f)
        val y = base - dp(46f) * easeOutCubic(inT) + sin(t * 2.2f) * dp(3f)
        // beam of light from the fountain
        p.color = Color.BLACK; p.shader = LinearGradient(0f, y, 0f, base, Style.alpha(accent, 0f), Style.alpha(accent, 0.35f * inT), Shader.TileMode.CLAMP)
        path.reset(); path.moveTo(x - size * 0.5f, y); path.lineTo(x + size * 0.5f, y); path.lineTo(x + dp(8f), base); path.lineTo(x - dp(8f), base); path.close()
        c.drawPath(path, p); p.shader = null
        // glow + spinning ring
        p.color = Color.BLACK; p.shader = RadialGradient(x, y, size * 1.1f, Style.alpha(Color.WHITE, 0.55f * inT), 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, size * 1.1f, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f); p.color = Style.alpha(accent, 0.7f * inT)
        tmp.set(x - size * 0.78f, y + size * 0.38f, x + size * 0.78f, y + size * 0.62f)
        c.drawArc(tmp, (t * 120f) % 360f, 260f, false, p)
        p.style = Paint.Style.FILL
        val r = RectF(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
        p.color = Style.alpha(Color.WHITE, 0.95f * (1f - lt)); tmp.set(r); tmp.inset(-dp(4f), -dp(4f)); c.drawRoundRect(tmp, size * 0.24f, size * 0.24f, p)
        bmpPaint.alpha = (255 * (1f - lt * 0.8f)).toInt()
        c.drawBitmap(app.icon, null, r, bmpPaint)
        bmpPaint.alpha = 255
        // name plate along the bottom of the TV
        if (!launching) {
            tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textAlign = Paint.Align.CENTER; tp.textSize = dp(16f)
            val name = TextUtils.ellipsize(app.label, tp, tv.width() * 0.7f, TextUtils.TruncateAt.END).toString()
            val tw = tp.measureText(name) + dp(30f)
            val py = tv.bottom - dp(24f) + (1f - easeOutCubic(inT)) * dp(30f)
            tmp.set(tv.centerX() - tw / 2, py - dp(15f), tv.centerX() + tw / 2, py + dp(15f))
            p.color = 0x33000000; tmp2.set(tmp); tmp2.offset(0f, dp(2f)); c.drawRoundRect(tmp2, dp(15f), dp(15f), p)
            p.color = 0xF2FFFFFF.toInt(); c.drawRoundRect(tmp, dp(15f), dp(15f), p)
            tp.color = 0xFF333A42.toInt(); c.drawText(name, tv.centerX(), py + dp(5.5f), tp)
        }
        // white flash as it opens
        if (launching) {
            val f = ((now - launchAt) / 280f).coerceIn(0f, 1f)
            p.color = Style.alpha(Color.WHITE, f * 0.85f); c.drawRect(tv, p)
        }
    }

    private fun drawTvStatus(c: Canvas) {
        val top = tv.top + max(insetTop.toFloat(), dp(6f))
        tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textAlign = Paint.Align.LEFT
        tp.setShadowLayer(dp(3f), 0f, dp(1f), 0x66000000)
        tp.color = Color.WHITE; tp.textSize = dp(22f)
        val x = tv.left + dp(14f)
        c.drawText(timeText, x, top + dp(22f), tp)
        tp.typeface = fontReg; tp.textSize = dp(12.5f)
        c.drawText(dateLong, x, top + dp(39f), tp)

        // battery + network on the right
        tp.typeface = fontBold; tp.textSize = dp(12.5f); tp.textAlign = Paint.Align.RIGHT
        val right = tv.right - dp(14f)
        val cy = top + dp(14f)
        c.drawText("$battery%", right, cy + dp(4.5f), tp)
        tp.clearShadowLayer()
        val bw = dp(22f); val bh = dp(11f)
        val bx = right - tp.measureText("$battery%") - dp(6f) - bw
        tmp.set(bx, cy - bh / 2, bx + bw, cy + bh / 2)
        p.color = 0x55000000; tmp2.set(tmp); tmp2.offset(0f, dp(1f)); c.drawRoundRect(tmp2, dp(3f), dp(3f), p)
        p.color = 0xE6FFFFFF.toInt(); c.drawRoundRect(tmp, dp(3f), dp(3f), p)
        c.drawRect(tmp.right, cy - dp(2.5f), tmp.right + dp(2f), cy + dp(2.5f), p)
        tmp.inset(dp(2f), dp(2f)); tmp.right = tmp.left + tmp.width() * (battery / 100f).coerceIn(0.06f, 1f)
        p.color = when { charging -> 0xFF35C759.toInt(); battery <= 15 -> 0xFFFF4D4D.toInt(); else -> 0xFF2F9BFF.toInt() }
        c.drawRoundRect(tmp, dp(1.5f), dp(1.5f), p)
        var nx = bx - dp(10f)
        if (net != ConsoleView.NET_NONE) {
            val bars = when (net) { ConsoleView.NET_WIFI -> (netLevel + 1).coerceIn(1, 4); else -> netLevel.coerceIn(0, 4) }
            for (i in 3 downTo 0) {
                val bh2 = dp(4f) + i * dp(2.4f)
                p.color = if (i < bars) Color.WHITE else 0x66FFFFFF
                tmp.set(nx - dp(3f), cy + dp(5.5f) - bh2, nx, cy + dp(5.5f)); c.drawRoundRect(tmp, dp(1f), dp(1f), p)
                nx -= dp(4.4f)
            }
            nx -= dp(6f)
        }
        if (notifCount > 0) {
            val r = dp(9f)
            p.color = 0xFFFF5A5F.toInt(); c.drawCircle(nx - r, cy, r, p)
            tp.textAlign = Paint.Align.CENTER; tp.color = Color.WHITE; tp.textSize = dp(11f)
            c.drawText(if (notifCount > 99) "99" else notifCount.toString(), nx - r, cy + dp(4f), tp)
        }
    }

    /** Old-TV switch-on: a bright line that opens into the picture. */
    private fun drawTvPower(c: Canvas, now: Long) {
        val e = now - tvOnAt
        if (e >= 650L) return
        val cy = tv.centerY()
        if (e < 220L) {
            p.color = Color.BLACK; c.drawRect(tv, p)
            val f = e / 220f
            val w = tv.width() * easeOutCubic(f)
            p.color = Color.WHITE; c.drawRect(tv.centerX() - w / 2, cy - dp(1.5f), tv.centerX() + w / 2, cy + dp(1.5f), p)
        } else {
            val f = easeOutCubic((e - 220L) / 430f)
            val half = tv.height() / 2 * f
            p.color = Color.BLACK
            c.drawRect(tv.left, tv.top, tv.right, cy - half, p); c.drawRect(tv.left, cy + half, tv.right, tv.bottom, p)
            p.color = Style.alpha(Color.WHITE, 0.6f * (1f - f)); c.drawRect(tv.left, cy - half, tv.right, cy + half, p)
        }
    }

    // ---- pad screen

    private fun drawPadScreen(c: Canvas, now: Long) {
        c.save()
        path.reset(); path.addRoundRect(padScreen, dp(12f), dp(12f), Path.Direction.CW); c.clipPath(path)
        if (mode == M_DRAG) drawZones(c) else drawTray(c)
        drawGrid(c, now)
        drawDots(c)
        drawBar(c)
        drawDragged(c, now)
        c.restore()
    }

    private fun drawRoundButton(c: Canvas, r: RectF, pressed: Boolean, glyph: Int, light: Boolean, dot: Boolean = false) {
        val cx = r.centerX(); val cy = r.centerY() + if (pressed) dp(1f) else 0f; val rad = r.width() / 2
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(Color.BLACK, if (light) 0.12f else 0.35f); c.drawCircle(cx, r.centerY() + dp(1.6f), rad, p)
        val top = if (light) Color.WHITE else 0xFF4A505A.toInt()
        val bot = if (light) 0xFFDFE4EA.toInt() else 0xFF2E333B.toInt()
        p.color = Color.BLACK; p.shader = LinearGradient(0f, cy - rad, 0f, cy + rad, if (pressed) bot else top, if (pressed) top else bot, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rad, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = if (light) 0xFFC5CDD6.toInt() else 0xFF1C1F24.toInt()
        c.drawCircle(cx, cy, rad, p); p.style = Paint.Style.FILL
        val ink = if (pressed) accent else if (light) 0xFF56606B.toInt() else 0xFFE4E9EF.toInt()
        Glyphs.draw(c, glyph, cx, cy, rad * 1.05f, ink, bot)
        if (dot) { p.color = 0xFFFF5A5F.toInt(); c.drawCircle(cx + rad * 0.68f, cy - rad * 0.68f, dp(4f), p) }
    }

    private fun drawTray(c: Canvas) {
        for ((i, r) in trayRects.withIndex()) {
            val (glyph, applet) = TRAY[i]
            drawRoundButton(c, r, pressedButton == B_TRAY + i, glyph, !scrDark, applet == HomeView.APPLET_NOTIFS && notifCount > 0)
        }
    }

    private fun drawZones(c: Canvas) {
        fun zone(r: RectF, glyph: Int, label: String, hot: Boolean, warn: Boolean) {
            val col = if (warn) 0xFFFF5A5F.toInt() else accent
            p.color = if (hot) Style.alpha(col, 0.9f) else Style.alpha(if (scrDark) Color.WHITE else Color.BLACK, 0.06f)
            c.drawRoundRect(r, dp(12f), dp(12f), p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = Style.alpha(col, if (hot) 1f else 0.6f)
            c.drawRoundRect(r, dp(12f), dp(12f), p); p.style = Paint.Style.FILL
            val ink = if (hot) Color.WHITE else col
            tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(14f); tp.textAlign = Paint.Align.LEFT; tp.color = ink
            val tw = tp.measureText(label) + dp(26f)
            val sx = r.centerX() - tw / 2
            Glyphs.draw(c, glyph, sx + dp(9f), r.centerY(), dp(18f), ink, Color.WHITE)
            c.drawText(label, sx + dp(24f), r.centerY() + dp(5f), tp)
        }
        zone(zoneInfo, Glyphs.INFO, "App info", hoverZone == Z_INFO, false)
        zone(zoneUninstall, Glyphs.TRASH, "Uninstall", hoverZone == Z_UNINSTALL, true)
    }

    private fun drawGrid(c: Canvas, now: Long) {
        c.save(); c.clipRect(gridArea.left, gridArea.top - dp(6f), gridArea.right, gridArea.bottom)
        val pp = perPage()
        val first = (scroll / gridArea.width()).toInt().coerceAtLeast(0) * pp
        val last = first + pp * 2
        val emptyCol = if (scrDark) 0x14FFFFFF else 0x0F1E3246
        for (i in first until last) {
            tileRect(i, tmp)
            if (tmp.right < gridArea.left || tmp.left > gridArea.right) continue
            val key = slots.getOrNull(i)
            if (key == null || key == dragKey) {
                p.color = emptyCol; c.drawRoundRect(tmp, tile * 0.2f, tile * 0.2f, p)
                if (mode == M_DRAG && i == hoverSlot) drawHover(c, tmp)
                continue
            }
            val app = apps[key] ?: continue
            var s = 1f
            if (i == pressedSlot && mode == M_PRESS) s = 0.93f
            val sel = key == selectedKey
            if (sel) s *= 1f + 0.06f * easeOutBack(((now - selectAt) / 300f).coerceIn(0f, 1f))
            if (key == launchingKey) s *= 1f + 0.35f * easeOutCubic(((now - launchAt) / 280f).coerceIn(0f, 1f))
            drawTile(c, app, tmp, s, sel, now)
            if (mode == M_DRAG && i == hoverSlot) drawHover(c, tmp)
        }
        c.restore()
    }

    private fun drawTile(c: Canvas, app: AppEntry, r: RectF, scale: Float, selected: Boolean, now: Long) {
        c.save(); c.scale(scale, scale, r.centerX(), r.centerY())
        val rad = r.width() * 0.2f
        // drop shadow
        p.color = if (scrDark) 0x66000000 else 0x2A1E3246
        tmp2.set(r); tmp2.offset(0f, dp(2.5f)); c.drawRoundRect(tmp2, rad, rad, p)
        // the frame
        if (selected) {
            val pulse = 0.5f + 0.5f * sin(now / 180f)
            p.color = Style.mix(accent, Color.WHITE, 0.25f * pulse)
            tmp2.set(r); tmp2.inset(-dp(3f), -dp(3f)); c.drawRoundRect(tmp2, rad + dp(3f), rad + dp(3f), p)
        }
        p.color = if (scrDark) 0xFF3B4250.toInt() else Color.WHITE
        c.drawRoundRect(r, rad, rad, p)
        val inset = r.width() * 0.075f
        tmp2.set(r); tmp2.inset(inset, inset)
        c.drawBitmap(app.icon, null, tmp2, bmpPaint)
        // gloss on the upper half
        p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.centerY(), 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp2, rad * 0.7f, rad * 0.7f, p); p.shader = null
        c.restore()
    }

    private fun drawHover(c: Canvas, r: RectF) {
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.5f); p.color = accent
        tmp2.set(r); tmp2.inset(-dp(3f), -dp(3f)); c.drawRoundRect(tmp2, tile * 0.24f, tile * 0.24f, p)
        p.style = Paint.Style.FILL
    }

    private fun drawDots(c: Canvas) {
        val n = pageCount()
        if (n <= 1) return
        val cur = scroll / gridArea.width().coerceAtLeast(1f)
        val gap = dp(14f)
        val sx = dotsRow.centerX() - (n - 1) * gap / 2
        val cy = dotsRow.centerY()
        for (i in 0 until n) {
            val near = (1f - abs(cur - i)).coerceIn(0f, 1f)
            p.color = Style.mix(if (scrDark) 0x55FFFFFF else 0x401E3246, accent, near)
            val w = dp(3.5f) + near * dp(5f)
            tmp.set(sx + i * gap - w, cy - dp(3.5f), sx + i * gap + w, cy + dp(3.5f)); c.drawRoundRect(tmp, dp(3.5f), dp(3.5f), p)
        }
    }

    private fun drawBar(c: Canvas) {
        val key = selectedKey
        val app = key?.let { apps[it] }
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.LEFT
        val left = bar.left + dp(16f)
        val maxW = openR.left - left - dp(10f)
        if (app != null) {
            tp.typeface = fontBold; tp.textSize = dp(16f); tp.color = scrText
            c.drawText(TextUtils.ellipsize(app.label, tp, maxW, TextUtils.TruncateAt.END).toString(), left, bar.centerY() - dp(1f), tp)
            tp.typeface = fontReg; tp.textSize = dp(11.5f); tp.color = scrSub
            c.drawText(TextUtils.ellipsize(app.subtitle, tp, maxW, TextUtils.TruncateAt.END).toString(), left, bar.centerY() + dp(14f), tp)
        } else {
            tp.typeface = fontReg; tp.textSize = dp(13.5f); tp.color = scrSub
            val n = pageCount()
            val hint = if (n > 1) "Page ${page() + 1} of $n · pick an app" else "Pick an app to play"
            c.drawText(hint, left, bar.centerY() + dp(5f), tp)
        }
        // Open pill
        val enabled = app != null
        val pressed = pressedButton == B_OPEN
        val rr = openR.height() / 2
        p.color = Style.alpha(Color.BLACK, 0.15f); tmp.set(openR); tmp.offset(0f, dp(1.5f)); c.drawRoundRect(tmp, rr, rr, p)
        tmp.set(openR); if (pressed) tmp.offset(0f, dp(1f))
        if (enabled) { p.color = Color.BLACK; p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, Style.mix(accent, Color.WHITE, 0.3f), Style.mix(accent, Color.BLACK, if (pressed) 0.15f else 0f), Shader.TileMode.CLAMP) }
        else p.color = if (scrDark) 0x33FFFFFF else 0x1A1E3246
        c.drawRoundRect(tmp, rr, rr, p); p.shader = null
        tp.typeface = fontBold; tp.textSize = dp(15f); tp.textAlign = Paint.Align.CENTER
        tp.color = if (enabled) Color.WHITE else scrSub
        c.drawText("Open", tmp.centerX(), tmp.centerY() + dp(5f), tp)
    }

    private fun drawPadButtons(c: Canvas) {
        val light = !padDark
        drawRoundButton(c, btnSwitch, pressedButton == B_SWITCH, Glyphs.CLAMSHELL, light)
        drawRoundButton(c, btnHome, pressedButton == B_HOME, Glyphs.HOME, light)
        drawRoundButton(c, btnSettings, pressedButton == B_SETTINGS, Glyphs.GEAR, light)
        tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(8.5f); tp.textAlign = Paint.Align.CENTER
        tp.letterSpacing = 0.16f; tp.color = Style.alpha(padInk, 0.8f)
        val ly = btnHome.bottom + dp(11f)
        if (ly < height - insetBottom + dp(4f)) {
            c.drawText("CLAMSHELL", btnSwitch.centerX(), btnSwitch.bottom + dp(11f), tp)
            c.drawText("SETTINGS", btnSettings.centerX(), btnSettings.bottom + dp(11f), tp)
        }
        tp.letterSpacing = 0f
    }

    // ---- the icon being dragged

    private fun drawDragged(c: Canvas, now: Long) {
        if (mode != M_DRAG) return
        val app = dragKey?.let { apps[it] } ?: return
        val s = tile * 1.12f
        tmp.set(dragX - s / 2, dragY - s / 2, dragX + s / 2, dragY + s / 2)
        c.save(); c.rotate(sin(now / 120f) * 3f, dragX, dragY)
        drawTile(c, app, tmp, 1f, false, now)
        c.restore()
    }

    // ---------------------------------------------------------------- touch

    private var mode = M_NONE
    private var downX = 0f; private var downY = 0f
    private var lastX = 0f
    private var downAt = 0L
    private var pressedSlot = -1
    private var pressedButton = -1
    private var scrollStart = 0f
    private var dragKey: String? = null
    private var dragFrom = -1
    private var dragX = 0f; private var dragY = 0f
    private var hoverSlot = -1
    private var hoverZone = Z_NONE
    private var edgeSince = 0L
    private var velocity: VelocityTracker? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val longPress = Runnable { if (mode == M_PRESS && pressedSlot >= 0) startDrag() }

    private fun buttonAt(x: Float, y: Float): Int {
        fun hit(r: RectF, extra: Float) = x >= r.left - extra && x <= r.right + extra && y >= r.top - extra && y <= r.bottom + extra
        if (mode != M_DRAG) for (i in trayRects.indices) if (hit(trayRects[i], dp(3f))) return B_TRAY + i
        if (hit(openR, dp(4f))) return B_OPEN
        if (hit(btnSwitch, dp(10f))) return B_SWITCH
        if (hit(btnHome, dp(10f))) return B_HOME
        if (hit(btnSettings, dp(10f))) return B_SETTINGS
        return -1
    }

    private fun onButton(id: Int) {
        when (id) {
            B_OPEN -> selectedKey?.let { launch(it) } ?: host.plazaSfx(PlazaSfx.NOPE)
            B_HOME -> { host.plazaSfx(PlazaSfx.TAP); homePressed() }
            B_SWITCH -> host.switchMode()
            B_SETTINGS -> { host.plazaSfx(PlazaSfx.TAP); host.openPlazaSettings() }
            else -> if (id >= B_TRAY) {
                host.plazaSfx(PlazaSfx.TAP)
                host.applet(TRAY[id - B_TRAY].second)
            }
        }
    }

    private fun tvHit(x: Float, y: Float): String? {
        for ((i, r) in spotRect) if (r.contains(x, y)) spots.getOrNull(i)?.let { return it.key }
        // a pal: its body box
        var best: String? = null; var bestD = Float.MAX_VALUE
        for (pal in pals) {
            val sc = wscale(pal.v)
            val px = wx(pal.u, pal.v); val py = wy(pal.v) - dp(18f) * sc
            val d = hypot(px - x, py - y)
            if (d < dp(22f) * sc + dp(6f) && d < bestD) { bestD = d; best = spots.getOrNull(pal.spot)?.key }
        }
        if (best != null) return best
        // the hologram
        if (selectedKey != null) {
            val hx = wx(FOUNTAIN_U, FOUNTAIN_V); val hy = wy(FOUNTAIN_V) - dp(66f) * wscale(FOUNTAIN_V)
            if (hypot(hx - x, hy - y) < dp(48f)) return selectedKey
        }
        return null
    }

    private fun onSlotTap(i: Int) {
        val key = slots.getOrNull(i)
        if (key == null || key !in apps) { if (selectedKey != null) { select(null); host.plazaSfx(PlazaSfx.BACK) }; return }
        if (oneTap || key == selectedKey) launch(key) else select(key)
    }

    private fun startDrag() {
        val key = slots.getOrNull(pressedSlot) ?: return
        mode = M_DRAG
        dragKey = key; dragFrom = pressedSlot
        dragX = lastX; dragY = downY
        hoverSlot = pressedSlot
        if (selectedKey != key) { selectedKey = key; selectAt = SystemClock.uptimeMillis() }
        host.plazaSfx(PlazaSfx.PICK)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun updateDrag(now: Long) {
        hoverZone = when {
            zoneInfo.contains(dragX, dragY) -> Z_INFO
            zoneUninstall.contains(dragX, dragY) -> Z_UNINSTALL
            else -> Z_NONE
        }
        val prev = hoverSlot
        hoverSlot = if (hoverZone == Z_NONE) slotAt(dragX, dragY) else -1
        if (hoverSlot != prev && hoverSlot >= 0) host.plazaSfx(PlazaSfx.TAP)
        // hold near the side to flip pages
        val nearEdge = gridArea.contains(gridArea.centerX(), dragY) && (dragX < gridArea.left + dp(22f) || dragX > gridArea.right - dp(22f))
        if (nearEdge) {
            if (edgeSince == 0L) edgeSince = now
            else if (now - edgeSince > 600L) {
                edgeSince = now
                goToPage(page() + if (dragX < gridArea.centerX()) -1 else 1)
            }
        } else edgeSince = 0L
    }

    private fun drop() {
        val key = dragKey ?: return cancelDrag()
        val app = apps[key]
        when {
            hoverZone == Z_INFO && app != null -> { host.plazaSfx(PlazaSfx.DROP); tileRect(dragFrom, tmp); val b = Rect(); tmp.roundOut(b); host.showAppInfo(app, b) }
            hoverZone == Z_UNINSTALL && app != null -> { host.plazaSfx(PlazaSfx.DROP); host.uninstallApp(app) }
            hoverSlot >= 0 && hoverSlot != dragFrom -> {
                while (slots.size <= hoverSlot) slots.add(null)
                val other = slots[hoverSlot]
                slots[hoverSlot] = key
                slots[dragFrom] = other
                while (slots.isNotEmpty() && slots.last() == null) slots.removeAt(slots.size - 1)
                host.savePlazaLayout(ArrayList(slots))
                host.plazaSfx(PlazaSfx.DROP)
            }
            else -> host.plazaSfx(PlazaSfx.DROP)
        }
        endDrag()
    }

    private fun cancelDrag() { endDrag() }

    private fun endDrag() {
        mode = M_NONE; dragKey = null; dragFrom = -1; hoverSlot = -1; hoverZone = Z_NONE; edgeSince = 0L
        clampScroll(); goToPage(page())
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                velocity?.recycle(); velocity = VelocityTracker.obtain(); velocity?.addMovement(e)
                downX = x; downY = y; lastX = x; downAt = now
                pressedSlot = -1; pressedButton = -1
                if (launchingKey != null) { mode = M_NONE; return true }
                val b = buttonAt(x, y)
                when {
                    b >= 0 -> { mode = M_BUTTON; pressedButton = b; performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                    tv.contains(x, y) -> mode = M_TV
                    gridArea.contains(x, y) -> {
                        snapAt = 0L; scrollStart = scroll
                        val i = slotAt(x, y)
                        mode = M_PRESS; pressedSlot = i
                        if (slots.getOrNull(i) != null) postDelayed(longPress, 430L)
                    }
                    else -> mode = M_NONE
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                when (mode) {
                    M_PRESS -> if (abs(x - downX) > slop || abs(y - downY) > slop) {
                        removeCallbacks(longPress)
                        if (abs(x - downX) > abs(y - downY)) { mode = M_SCROLL; pressedSlot = -1 } else { mode = M_NONE; pressedSlot = -1 }
                    }
                    M_SCROLL -> {
                        val raw = scrollStart - (x - downX)
                        val ms = max(0f, maxScroll())
                        scroll = when { raw < 0f -> raw * 0.35f; raw > ms -> ms + (raw - ms) * 0.35f; else -> raw }
                    }
                    M_DRAG -> { dragX = x; dragY = y; updateDrag(now) }
                    M_BUTTON -> if (buttonAt(x, y) != pressedButton) pressedButton = -1
                }
                lastX = x
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                velocity?.addMovement(e); velocity?.computeCurrentVelocity(1000)
                val vx = velocity?.xVelocity ?: 0f
                when (mode) {
                    M_PRESS -> if (pressedSlot >= 0) onSlotTap(pressedSlot)
                    M_SCROLL -> {
                        val cur = scroll / gridArea.width()
                        val target = when {
                            vx < -dp(400f) -> ceil(cur).toInt()
                            vx > dp(400f) -> cur.toInt()
                            else -> (cur + 0.5f).toInt()
                        }
                        mode = M_NONE
                        goToPage(target)
                    }
                    M_DRAG -> drop()
                    M_BUTTON -> { val b = pressedButton; pressedButton = -1; if (b >= 0) onButton(b) }
                    M_TV -> {
                        val dy = y - downY
                        if (dy > dp(60f) && abs(x - downX) < dy) host.expandNotifications()
                        else if (abs(x - downX) < slop * 2 && abs(dy) < slop * 2) {
                            val k = tvHit(x, y)
                            when {
                                k == null -> if (selectedKey != null) { select(null); host.plazaSfx(PlazaSfx.BACK) }
                                k == selectedKey || oneTap -> launch(k)
                                else -> select(k, fromTv = true)
                            }
                        }
                    }
                }
                if (mode != M_DRAG) mode = M_NONE
                pressedSlot = -1
                velocity?.recycle(); velocity = null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (mode == M_DRAG) cancelDrag()
                if (mode == M_SCROLL) { mode = M_NONE; goToPage(page()) }
                mode = M_NONE; pressedSlot = -1; pressedButton = -1
                velocity?.recycle(); velocity = null
                invalidate()
            }
        }
        return true
    }

    // ---------------------------------------------------------------- for the screenshot tests

    fun debugSelect(key: String?) { selectedKey = key; selectAt = -100000L }
    fun debugAdvance(ms: Long, stepMs: Long = 50L) {
        for (s in spots) s.bornAt = -100000L
        for (pl in pals) pl.bornAt = -100000L
        tvOnAt = -100000L
        var t = SystemClock.uptimeMillis()
        lastStep = t
        var left = ms
        while (left > 0) { t += stepMs; left -= stepMs; stepPals(t) }
        lastStep = 0L
    }
    fun debugDrag(slot: Int, x: Float, y: Float) {
        pressedSlot = slot; lastX = x; downY = y; startDrag(); dragX = x; dragY = y; updateDrag(SystemClock.uptimeMillis())
    }
    fun debugSlotCenter(slot: Int): Pair<Float, Float> { tileRect(slot, tmp); return tmp.centerX() to tmp.centerY() }
}
