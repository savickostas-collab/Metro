package com.kosta.clamshell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

internal fun easeOutCubic(t: Float): Float { val u = 1f - t; return 1f - u * u * u }
internal fun easeOutBack(t: Float): Float {
    val c1 = 1.70158f; val c3 = c1 + 1f; val u = t - 1f
    return 1f + c3 * u * u * u + c1 * u * u
}

/**
 * The handheld itself: shell, hinge lights, SELECT/HOME/START, the two screens with the
 * theme's backgrounds and the top-screen status bar. Subclasses fill the screens.
 */
abstract class ConsoleView(context: Context) : View(context), StatusTarget {

    companion object {
        const val NET_NONE = 0
        const val NET_WIFI = 1
        const val NET_CELL = 2
        const val B_SELECT = 100
        const val B_HOME = 101
        const val B_START = 102
        /** Round button at the left of the button row that swaps to the other launcher. */
        const val B_SWITCH = 110
        /** Top screen height as a share of its width: Normal, Tall, Taller. */
        val TOP_RATIOS = floatArrayOf(0.58f, 0.72f, 0.86f)
        val TOP_CAPS = floatArrayOf(0.33f, 0.38f, 0.43f)
    }

    /** 0 = Normal, 1 = Tall, 2 = Taller. */
    var topSize = 1
        private set

    fun setTopSize(s: Int) {
        val v = s.coerceIn(0, TOP_RATIOS.size - 1)
        if (v == topSize) return
        topSize = v
        if (width > 0) layoutAll()
        invalidate()
    }

    protected val dens = resources.displayMetrics.density
    protected fun dp(v: Float) = v * dens
    protected fun dp(v: Int) = v * dens

    protected val fontBold: Typeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/nunito_800.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
    protected val fontReg: Typeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/nunito_700.ttf") }.getOrDefault(Typeface.DEFAULT)

    protected var shell: Shell = Style.SHELLS[1]
    protected var pal: Palette = Style.LIGHT
    protected var theme: HomeTheme = Themes.BUILTIN[0]
    protected var tiltEnabled = true
    /** 0..1: how deep the top screen looks. */
    var depth3d = 0.65f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    /** Depth actually in use (none without the tilt sensor). */
    protected val depthNow get() = if (tiltEnabled) depth3d else 0f
    private val boxBack = RectF()
    /** Wall colours for the 3D box (ceiling, left, right, floor), taken from the top picture's edges. */
    private val wallCols = IntArray(4) { Color.GRAY }

    private fun sampleWalls(b: Bitmap, m: Int) {
        val w = b.width; val h = b.height
        fun avg(x0: Int, y0: Int, x1: Int, y1: Int): Int {
            var r = 0L; var g = 0L; var bl = 0L; var n = 0
            val sx = ((x1 - x0) / 24).coerceAtLeast(1); val sy = ((y1 - y0) / 24).coerceAtLeast(1)
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    val c = b.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
                    r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++
                    x += sx
                }
                y += sy
            }
            if (n == 0) return pal.topB
            return Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
        }
        val band = ((minOf(w, h) - 2 * m) * 0.08f).toInt().coerceAtLeast(2)
        runCatching {
            wallCols[0] = avg(m, m, w - m, m + band)              // ceiling: top edge
            wallCols[1] = avg(m, m, m + band, h - m)              // left
            wallCols[2] = avg(w - m - band, m, w - m, h - m)      // right
            wallCols[3] = avg(m, h - m - band, w - m, h - m)      // floor: bottom edge
        }.onFailure { for (i in 0..3) wallCols[i] = pal.topB }
    }
    private val wallPath = android.graphics.Path()
    var updateAvailable = false
        set(v) { field = v; invalidate() }

    protected var timeText = "12:00"
    protected var dateShort = ""
    protected var dateLong = ""
    protected var battery = 100
    protected var charging = false
    protected var net = NET_NONE
    protected var netLevel = 0

    protected var insetTop = 0
    protected var insetBottom = 0
    protected val topGlass = RectF(); protected val topScreen = RectF()
    protected val hinge = RectF()
    protected val botGlass = RectF(); protected val botScreen = RectF()
    protected val btnRow = RectF()
    protected val status = RectF(); protected val stage = RectF()
    protected val btnSelect = RectF(); protected val btnHome = RectF(); protected val btnStart = RectF()
    protected val btnSwitch = RectF()

    /** Shows the round switch-launcher button in the button row (HOME only). */
    var showSwitch = false
        set(v) { field = v; invalidate() }

    protected var shellBmp: Bitmap? = null
    protected var topBg: Bitmap? = null
    protected var botBg: Bitmap? = null
    protected val topParallaxMargin get() = dp(12f)

    protected val p = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    protected val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    protected val tmp = RectF(); protected val tmp2 = RectF()

    protected var tiltX = 0f; protected var tiltY = 0f
    protected var tiltTX = 0f; protected var tiltTY = 0f
    protected var lastFrame = 0L
    protected var runningNow = false
    /** Which button is held down (shell buttons use B_SELECT/B_HOME/B_START). */
    protected var pressedButton = -1

    private val epoch = SystemClock.uptimeMillis()
    protected fun themeTime(now: Long) = ((now - epoch) % 3_600_000L) / 1000f

    /** Applies shell colour + theme; rebuilds artwork when something changed. Returns true if it did. */
    fun applyTheme(shell: Shell, theme: HomeTheme, systemDark: Boolean, tilt: Boolean): Boolean {
        val newPal = theme.palette(systemDark)
        val classic = Prefs(context).basicPattern != "tiles"
        ThemeOptions.classic = classic
        val changed = shell != this.shell || newPal != pal || theme !== this.theme || classic != variantClassic
        variantClassic = classic
        this.shell = shell
        this.theme = theme
        this.pal = newPal
        this.tiltEnabled = tilt
        if (!tilt) { tiltTX = 0f; tiltTY = 0f }
        if (changed && width > 0) layoutAll()
        invalidate()
        return changed
    }

    private var variantClassic = true

    fun debugTilt(x: Float, y: Float) { tiltTX = x; tiltTY = y; tiltX = x; tiltY = y }

    fun currentPalette() = pal

    /**
     * The top screen as a window into a box: the picture sits at the back, and tilting the
     * phone slides it against the opening so you see the inside walls.
     */
    private fun drawTopBox(c: Canvas, now: Long, d: Float) {
        val s = topScreen
        val inset = dp(20f) * d
        val sx = (-tiltX * inset).coerceIn(-inset, inset)
        val sy = (-tiltY * inset * 0.8f).coerceIn(-inset, inset)
        val b = boxBack
        b.set(s.left + inset + sx, s.top + inset + sy, s.right - inset + sx, s.bottom - inset + sy)
        val k = b.width() / s.width()
        val m = topParallaxMargin
        topBg?.let { bg ->
            tmp.set(b.left - m * k, b.top - m * k * (b.height() / s.height()) / k, b.right + m * k, b.bottom + m * k * (b.height() / s.height()) / k)
            c.drawBitmap(bg, null, tmp, null)
        }
        if (theme.animatedTop) {
            c.save(); c.clipRect(b)
            c.translate(b.left, b.top); c.scale(k, b.height() / s.height()); c.translate(-s.left, -s.top)
            runCatching { theme.drawTop(c, s, themeTime(now), dens) }
            c.restore()
        }
        // soft shadow where the back meets the walls
        val ao = dp(12f) * d
        p.style = Paint.Style.FILL
        fun edge(x0: Float, y0: Float, x1: Float, y1: Float, l: Float, t: Float, r: Float, bt: Float) {
            p.color = Color.BLACK; p.shader = LinearGradient(x0, y0, x1, y1, 0x38000000, 0x00000000, Shader.TileMode.CLAMP)
            c.drawRect(l, t, r, bt, p); p.shader = null
        }
        edge(0f, b.top, 0f, b.top + ao, b.left, b.top, b.right, b.top + ao)
        edge(b.left, 0f, b.left + ao, 0f, b.left, b.top, b.left + ao, b.bottom)
        edge(b.right, 0f, b.right - ao, 0f, b.right - ao, b.top, b.right, b.bottom)
        // the four inside walls
        fun wall(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, dark: Float, base: Int) {
            wallPath.reset(); wallPath.moveTo(x0, y0); wallPath.lineTo(x1, y1); wallPath.lineTo(x2, y2); wallPath.lineTo(x3, y3); wallPath.close()
            p.color = Color.BLACK
            p.shader = LinearGradient((x0 + x1) / 2f, (y0 + y1) / 2f, (x2 + x3) / 2f, (y2 + y3) / 2f,
                Style.mix(base, Color.BLACK, (dark - 0.1f).coerceAtLeast(0f)), Style.mix(base, Color.BLACK, dark + 0.12f), Shader.TileMode.CLAMP)
            c.drawPath(wallPath, p); p.shader = null
        }
        wall(s.left, s.top, s.right, s.top, b.right, b.top, b.left, b.top, 0.42f, wallCols[0])          // ceiling
        wall(s.left, s.top, s.left, s.bottom, b.left, b.bottom, b.left, b.top, 0.28f, wallCols[1])       // left
        wall(s.right, s.top, s.right, s.bottom, b.right, b.bottom, b.right, b.top, 0.34f, wallCols[2])   // right
        wall(s.left, s.bottom, s.right, s.bottom, b.right, b.bottom, b.left, b.bottom, 0.12f, wallCols[3]) // floor
        // creases
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = if (pal.dark) 0x18FFFFFF else 0x30FFFFFF
        c.drawRect(b, p)
        c.drawLine(s.left, s.top, b.left, b.top, p); c.drawLine(s.right, s.top, b.right, b.top, p)
        c.drawLine(s.left, s.bottom, b.left, b.bottom, p); c.drawLine(s.right, s.bottom, b.right, b.bottom, p)
        p.style = Paint.Style.FILL
    }

    fun setInsets(top: Int, bottom: Int) {
        if (top == insetTop && bottom == insetBottom) return
        insetTop = top; insetBottom = bottom
        if (width > 0) layoutAll()
        invalidate()
    }

    override fun setStatus(time: String, dShort: String, dLong: String, batt: Int, chg: Boolean, netKind: Int, level: Int) {
        timeText = time; dateShort = dShort; dateLong = dLong
        battery = batt; charging = chg; net = netKind; netLevel = level
        invalidate()
    }

    fun setTilt(x: Float, y: Float) {
        if (!tiltEnabled) return
        tiltTX = x.coerceIn(-1f, 1f); tiltTY = y.coerceIn(-1f, 1f)
    }

    fun setRunning(on: Boolean) {
        runningNow = on
        if (on) invalidate()
    }

    fun shellIsLight() = shell.isLight


    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) layoutAll()
    }

    protected fun layoutAll() {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // Two equal screens, edge to edge; the shell is just the hinge and the button row.
        val hingeH = dp(20f)
        val rowH = dp(46f)
        val bottomLimit = h - insetBottom
        btnRow.set(0f, bottomLimit - rowH, w, bottomLimit)
        val half = (btnRow.top - hingeH) / 2f
        topGlass.set(0f, 0f, w, half)
        topScreen.set(topGlass)
        hinge.set(0f, topScreen.bottom, w, topScreen.bottom + hingeH)
        botGlass.set(0f, hinge.bottom, w, hinge.bottom + half)
        botScreen.set(botGlass)

        status.set(topScreen.left, topScreen.top, topScreen.right, topScreen.top + max(dp(24f), insetTop + dp(4f)))
        stage.set(topScreen.left, status.bottom, topScreen.right, topScreen.bottom)

        val sw = dp(52f); val sh = dp(17f); val hw = dp(74f); val hh = dp(25f)
        val gap2 = dp(26f); val by = btnRow.top + dp(18f)
        btnHome.set(w / 2 - hw / 2, by - hh / 2, w / 2 + hw / 2, by + hh / 2)
        btnSelect.set(btnHome.left - gap2 - sw, by - sh / 2, btnHome.left - gap2, by + sh / 2)
        btnStart.set(btnHome.right + gap2, by - sh / 2, btnHome.right + gap2 + sw, by + sh / 2)
        val swr = dp(14f); val swx = (btnSelect.left - dp(18f)).coerceAtMost(dp(40f))
        btnSwitch.set(swx - swr, by - swr + dp(2f), swx + swr, by + swr + dp(2f))

        layoutContent()
        buildShell()
        buildScreens()
    }

    /** Lay out whatever lives inside the screens. */
    protected open fun layoutContent() {}

    protected fun buildShell() {
        val w = width; val h = height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val split = hinge.centerY()
        val q = Paint(Paint.ANTI_ALIAS_FLAG)

        q.color = Color.BLACK; q.shader = LinearGradient(0f, 0f, 0f, split,
            intArrayOf(shell.hi, shell.base, Style.mix(shell.base, shell.lo, 0.22f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), split, q)
        q.color = Color.BLACK; q.shader = LinearGradient(0f, split, 0f, h.toFloat(),
            intArrayOf(Style.mix(shell.base, shell.hi, 0.3f), shell.base, Style.mix(shell.base, shell.lo, 0.45f)),
            floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, split, w.toFloat(), h.toFloat(), q)

        // glossy lid sheen
        q.color = Color.BLACK; q.shader = LinearGradient(0f, 0f, w * 0.75f, split,
            intArrayOf(0x40FFFFFF, 0x0CFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), split, q)
        q.shader = null

        // matte speckle on the lower half
        val rnd = Random(7)
        val n = (w * (h - split) / (dp(6f) * dp(6f))).toInt().coerceAtMost(30000)
        for (i in 0 until n) {
            q.color = if (rnd.nextBoolean()) 0x0BFFFFFF else 0x0B000000
            c.drawCircle(rnd.nextFloat() * w, split + rnd.nextFloat() * (h - split), dp(0.6f), q)
        }

        // hinge: a straight bar across the whole width
        q.color = 0x40000000; c.drawRect(hinge.left, hinge.bottom, hinge.right, hinge.bottom + dp(3f), q)
        q.color = Color.BLACK; q.shader = LinearGradient(0f, hinge.top, 0f, hinge.bottom,
            intArrayOf(shell.hi, shell.base, Style.mix(shell.base, shell.lo, 0.5f), shell.lo),
            floatArrayOf(0f, 0.35f, 0.72f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(hinge, q)
        val segL = hinge.left + hinge.width() * 0.2f; val segR = hinge.right - hinge.width() * 0.2f
        q.color = Color.BLACK; q.shader = LinearGradient(0f, hinge.top, 0f, hinge.bottom,
            intArrayOf(Style.mix(shell.hi, shell.lo, 0.25f), Style.mix(shell.base, shell.lo, 0.3f), Style.mix(shell.base, shell.lo, 0.8f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(segL, hinge.top, segR, hinge.bottom, q); q.shader = null
        q.strokeWidth = dp(1f)
        for (x in floatArrayOf(segL, segR)) {
            q.color = Style.alpha(shell.lo, 0.9f); c.drawLine(x, hinge.top + dp(1f), x, hinge.bottom - dp(1f), q)
            q.color = Style.alpha(shell.hi, 0.5f); c.drawLine(x + dp(1f), hinge.top + dp(1f), x + dp(1f), hinge.bottom - dp(1f), q)
        }
        q.color = Style.alpha(Color.BLACK, 0.35f); c.drawRect(0f, hinge.top, w.toFloat(), hinge.top + dp(1f), q)
        // tiny embossed name on the centre segment
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(8.5f)
        tp.letterSpacing = 0.35f; tp.textAlign = Paint.Align.CENTER
        val ty = hinge.centerY() + dp(3f)
        tp.color = Style.alpha(shell.hi, 0.55f); c.drawText("CLAMSHELL", hinge.centerX(), ty + dp(0.8f), tp)
        tp.color = Style.alpha(shell.lo, 0.85f); c.drawText("CLAMSHELL", hinge.centerX(), ty, tp)
        tp.letterSpacing = 0f

        shellBmp?.recycle()
        shellBmp = bmp
    }

    protected fun buildScreens() {
        val m = topParallaxMargin
        val tw = (topScreen.width() + 2 * m).toInt().coerceAtLeast(1)
        val th = (topScreen.height() + 2 * m).toInt().coerceAtLeast(1)
        val tb = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        runCatching { theme.buildTop(Canvas(tb), tw.toFloat(), th.toFloat(), pal, dens) }
        topBg?.recycle(); topBg = tb
        sampleWalls(tb, m.toInt())

        val bw = botScreen.width().toInt().coerceAtLeast(1)
        val bh = botScreen.height().toInt().coerceAtLeast(1)
        val bb = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        runCatching { theme.buildBottom(Canvas(bb), bw.toFloat(), bh.toFloat(), pal, dens) }
        botBg?.recycle(); botBg = bb
    }

    // ------------------------------------------------------------------ frame

    override fun onDraw(c: Canvas) {
        val shellB = shellBmp ?: return
        val now = SystemClock.uptimeMillis()
        val k = 0.12f
        tiltX += (tiltTX - tiltX) * k
        tiltY += (tiltTY - tiltY) * k
        step(now)
        lastFrame = now

        c.drawBitmap(shellB, 0f, 0f, null)
        drawLeds(c)
        drawShellButtons(c)

        c.save()
        c.clipRect(topScreen)
        val m = topParallaxMargin
        if (depthNow > 0.01f) drawTopBox(c, now, depthNow)
        else {
            val px = -tiltX * dp(8f); val py = -tiltY * dp(6f)
            topBg?.let { c.drawBitmap(it, topScreen.left - m + px, topScreen.top - m + py, null) }
            if (theme.animatedTop) {
                c.save(); c.translate(px * 0.5f, py * 0.5f)
                runCatching { theme.drawTop(c, topScreen, themeTime(now), dens) }
                c.restore()
            }
        }
        drawTopContent(c, now)
        if (showStatusBar()) drawStatus(c)
        c.restore()

        c.save()
        c.clipRect(botScreen)
        botBg?.let { c.drawBitmap(it, botScreen.left, botScreen.top, null) }
        if (theme.animatedBottom) {
            val area = bottomThemeArea()
            c.save(); c.clipRect(area)
            runCatching { theme.drawBottom(c, area, themeTime(now), bottomScroll(), dens) }
            c.restore()
        }
        drawBottomContent(c, now)
        c.restore()

        drawOverlay(c, now)

        if (runningNow) {
            val tiltMoving = abs(tiltX - tiltTX) > 0.01f || abs(tiltY - tiltTY) > 0.01f
            if (isBusy(now) || tiltMoving) postInvalidateOnAnimation()
            else if (isAmbient() || tiltEnabled || charging || theme.animatedTop || theme.animatedBottom || updateAvailable) postInvalidateDelayed(33)
        }
    }

    /** Per-frame state update (lastFrame still holds the previous frame time). */
    protected open fun step(now: Long) {}
    protected abstract fun drawTopContent(c: Canvas, now: Long)
    protected abstract fun drawBottomContent(c: Canvas, now: Long)
    protected open fun drawOverlay(c: Canvas, now: Long) {}
    protected open fun showStatusBar() = true
    protected open fun bottomThemeArea(): RectF = botScreen
    protected open fun bottomScroll(): Float = 0f
    /** Needs every frame (something is moving). */
    protected open fun isBusy(now: Long) = false
    /** Needs ~30 fps (gentle idle animation). */
    protected open fun isAmbient() = false

    protected fun shellButtonAt(x: Float, y: Float): Int {
        for ((id, r) in arrayOf(B_SELECT to btnSelect, B_HOME to btnHome, B_START to btnStart)) {
            tmp.set(r); tmp.inset(-dp(8f), -dp(9f)); if (tmp.contains(x, y)) return id
        }
        if (showSwitch) { tmp.set(btnSwitch); tmp.inset(-dp(10f), -dp(8f)); if (tmp.contains(x, y)) return B_SWITCH }
        return -1
    }

    // ------------------------------------------------------------------ shell parts

    protected fun drawLeds(c: Canvas) {
        val r = hinge.height() / 2
        val y = hinge.centerY()
        val powerColor = if (battery <= 10 && !charging) 0xFFFF3B30.toInt() else 0xFF2E9BFF.toInt()
        val leds = arrayOf(
            powerColor to true,
            0xFFFF8A1F.toInt() to charging,
            0xFFFFC21A.toInt() to (net == NET_WIFI),
        )
        for ((i, led) in leds.withIndex()) {
            val x = hinge.right - r - dp(4f) - i * dp(13f)
            drawLed(c, x, y, led.first, led.second)
        }
        // notification LED: pulses when an update is waiting
        val pulse = 0.5f + 0.5f * sin(SystemClock.uptimeMillis() / 1000f * 2f * PI.toFloat() / 1.6f)
        drawLed(c, hinge.left + r + dp(4f), y, Style.alpha(0xFF33D6FF.toInt(), 0.45f + 0.55f * pulse), updateAvailable)
    }

    protected fun drawLed(c: Canvas, x: Float, y: Float, color: Int, on: Boolean) {
        val rr = dp(2.6f)
        p.shader = null; p.style = Paint.Style.FILL
        if (on) {
            p.color = Color.BLACK; p.shader = RadialGradient(x, y, rr * 3.4f, Style.alpha(color, 0.55f), Style.alpha(color, 0f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, rr * 3.4f, p); p.shader = null
            p.color = color; c.drawCircle(x, y, rr, p)
            p.color = 0xCCFFFFFF.toInt(); c.drawCircle(x - rr * 0.3f, y - rr * 0.3f, rr * 0.38f, p)
        } else {
            p.color = Style.alpha(shell.lo, 0.9f); c.drawCircle(x, y, rr, p)
            p.color = Style.alpha(shell.hi, 0.35f); c.drawCircle(x - rr * 0.25f, y - rr * 0.3f, rr * 0.4f, p)
        }
    }

    protected fun drawShellButtons(c: Canvas) {
        drawShellButton(c, btnSelect, pressedButton == B_SELECT, -1)
        drawShellButton(c, btnHome, pressedButton == B_HOME, Glyphs.HOME)
        drawShellButton(c, btnStart, pressedButton == B_START, -1)
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(8.5f)
        tp.letterSpacing = 0.18f; tp.textAlign = Paint.Align.CENTER
        tp.color = Style.alpha(shell.ink, 0.85f)
        val ly = btnHome.bottom + dp(12f)
        c.drawText("SELECT", btnSelect.centerX(), ly, tp)
        c.drawText("HOME", btnHome.centerX(), ly, tp)
        c.drawText("START", btnStart.centerX(), ly, tp)
        if (showSwitch) c.drawText("PLAZA", btnSwitch.centerX(), ly, tp)
        tp.letterSpacing = 0f
        if (showSwitch) drawSwitchButton(c)
    }

    private fun drawSwitchButton(c: Canvas) {
        val r = btnSwitch
        val pressed = pressedButton == B_SWITCH
        val rad = r.width() / 2
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(shell.hi, 0.6f); c.drawCircle(r.centerX(), r.centerY() + dp(1f), rad + dp(1.6f), p)
        p.color = Style.alpha(shell.lo, 0.95f); c.drawCircle(r.centerX(), r.centerY(), rad + dp(1.6f), p)
        val cy = r.centerY() + if (pressed) dp(1f) else 0f
        val top = if (pressed) Style.mix(shell.base, shell.lo, 0.5f) else Style.mix(shell.hi, shell.base, 0.25f)
        val bot = if (pressed) Style.mix(shell.base, shell.lo, 0.25f) else Style.mix(shell.base, shell.lo, 0.35f)
        p.color = Color.BLACK; p.shader = LinearGradient(0f, cy - rad, 0f, cy + rad, top, bot, Shader.TileMode.CLAMP)
        c.drawCircle(r.centerX(), cy, rad, p); p.shader = null
        Glyphs.draw(c, Glyphs.TV, r.centerX(), cy, rad * 1.25f, Style.alpha(shell.ink, 0.95f), Style.mix(top, bot, 0.5f))
    }

    protected fun drawShellButton(c: Canvas, r: RectF, pressed: Boolean, glyph: Int) {
        val rad = r.height() / 2
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(shell.hi, 0.6f)
        tmp.set(r); tmp.inset(-dp(1.6f), -dp(1.6f)); tmp.offset(0f, dp(1f)); c.drawRoundRect(tmp, rad + dp(1.6f), rad + dp(1.6f), p)
        p.color = Style.alpha(shell.lo, 0.95f)
        tmp.set(r); tmp.inset(-dp(1.6f), -dp(1.6f)); c.drawRoundRect(tmp, rad + dp(1.6f), rad + dp(1.6f), p)
        tmp.set(r); if (pressed) tmp.offset(0f, dp(1f))
        val top = if (pressed) Style.mix(shell.base, shell.lo, 0.5f) else Style.mix(shell.hi, shell.base, 0.25f)
        val bot = if (pressed) Style.mix(shell.base, shell.lo, 0.25f) else Style.mix(shell.base, shell.lo, 0.35f)
        p.color = Color.BLACK; p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, top, bot, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, rad, rad, p); p.shader = null
        if (glyph >= 0) Glyphs.draw(c, glyph, tmp.centerX(), tmp.centerY(), r.height() * 0.66f, Style.alpha(shell.ink, 0.95f), shell.base)
    }

    /** Unread notifications to show in the status bar; -1 hides it. */
    var notifCount = -1
        set(v) { if (field != v) { field = v; invalidate() } }

    protected fun drawStatus(c: Canvas) {
        p.style = Paint.Style.FILL; p.shader = null
        p.color = pal.statusBg; c.drawRect(status, p)
        p.color = pal.statusLine; c.drawRect(status.left, status.bottom - dp(1f), status.right, status.bottom, p)
        val ink = pal.statusText
        val cy = status.centerY()

        // signal bars
        var x = status.left + dp(18f)
        val bars = when (net) { NET_WIFI -> (netLevel + 1).coerceIn(1, 4); NET_CELL -> netLevel.coerceIn(0, 4); else -> 0 }
        for (i in 0 until 4) {
            val bh = dp(4f) + i * dp(2.6f)
            p.color = if (i < bars) pal.accent else Style.alpha(ink, 0.22f)
            tmp.set(x + i * dp(4.6f), cy + dp(6f) - bh, x + i * dp(4.6f) + dp(3.2f), cy + dp(6f))
            c.drawRoundRect(tmp, dp(1f), dp(1f), p)
        }
        x += dp(24f)

        // connection pill
        val label = when (net) { NET_WIFI -> "Wi-Fi"; NET_CELL -> "Mobile"; else -> "Offline" }
        tp.reset(); tp.textAlign = Paint.Align.CENTER; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(11.5f)
        val pw = tp.measureText(label) + dp(18f); val ph = dp(19f)
        tmp.set(x, cy - ph / 2, x + pw, cy + ph / 2)
        if (net != NET_NONE) {
            p.color = Color.BLACK
            p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, Style.mix(pal.accent, Color.WHITE, 0.3f), pal.accent, Shader.TileMode.CLAMP)
            c.drawRoundRect(tmp, ph / 2, ph / 2, p); p.shader = null
            tp.color = Color.WHITE
        } else {
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.2f); p.color = Style.alpha(ink, 0.4f)
            c.drawRoundRect(tmp, ph / 2, ph / 2, p); p.style = Paint.Style.FILL
            tp.color = Style.alpha(ink, 0.6f)
        }
        c.drawText(label, tmp.centerX(), cy + dp(4f), tp)
        x = tmp.right + dp(10f)

        // notifications
        if (notifCount >= 0) {
            Glyphs.draw(c, Glyphs.BELL, x + dp(7f), cy, dp(14f), if (notifCount > 0) pal.accent else Style.alpha(ink, 0.5f), pal.statusBg)
            tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(12.5f); tp.color = ink
            c.drawText(notifCount.toString(), x + dp(16f), cy + dp(4.4f), tp)
        }

        // battery + percent
        tp.reset(); tp.textAlign = Paint.Align.RIGHT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(11.5f); tp.color = ink
        val pct = "$battery%"
        val right = status.right - dp(18f)
        c.drawText(pct, right, cy + dp(4f), tp)
        val bw = dp(24f); val bh = dp(12f)
        val bx = right - tp.measureText(pct) - dp(6f) - bw - dp(2.5f)
        tmp.set(bx, cy - bh / 2, bx + bw, cy + bh / 2)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.4f); p.color = ink
        c.drawRoundRect(tmp, dp(2.6f), dp(2.6f), p)
        p.style = Paint.Style.FILL
        c.drawRoundRect(tmp.right + dp(0.6f), cy - dp(2.6f), tmp.right + dp(2.6f), cy + dp(2.6f), dp(1f), dp(1f), p)
        val inner = RectF(tmp); inner.inset(dp(2.3f), dp(2.3f))
        val segs = 4
        val sg = dp(1.2f)
        val segW = (inner.width() - (segs - 1) * sg) / segs
        val lit = if (charging) {
            val phase = ((SystemClock.uptimeMillis() / 450L) % (segs + 1)).toInt()
            max(ceil(battery / 25f).toInt().coerceIn(1, segs) - 1, phase)
        } else ceil(battery / 25f).toInt().coerceIn(1, segs)
        val segColor = if (battery <= 15 && !charging) 0xFFFF4D4D.toInt() else 0xFF2F9BFF.toInt()
        for (i in 0 until segs) {
            p.color = if (i < lit) segColor else Style.alpha(ink, 0.12f)
            val l = inner.left + i * (segW + sg)
            c.drawRect(l, inner.top, l + segW, inner.bottom, p)
        }
        if (charging) Glyphs.draw(c, Glyphs.BOLT, bx - dp(8f), cy, dp(13f), 0xFFFFB300.toInt(), pal.statusBg)

        // time + date
        tp.reset(); tp.textAlign = Paint.Align.RIGHT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(13.5f); tp.color = ink
        val textRight = bx - if (charging) dp(18f) else dp(9f)
        val ty = cy + dp(4.8f)
        val date = dateShort.substringBefore(" (")
        tp.typeface = fontReg; tp.color = Style.alpha(ink, 0.85f)
        c.drawText(date, textRight, ty, tp)
        val dw = tp.measureText(date)
        tp.typeface = fontBold; tp.color = ink
        c.drawText(timeText, textRight - dw - dp(7f), ty, tp)
    }

    protected fun drawClock(c: Canvas, alpha: Float, scale: Float) {
        val cx = stage.centerX() + tiltX * dp(10f)
        val cy = stage.centerY() + tiltY * dp(5f)
        c.save(); c.scale(scale, scale, cx, cy)
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold
        tp.textSize = min(stage.height() * 0.40f, dp(96f))
        val base = cy + tp.textSize * 0.22f
        val lightText = theme.topIsDark ?: pal.dark
        val clockInk = if (lightText) 0xFFF6F8FA.toInt() else pal.text
        if (theme.busy) tp.setShadowLayer(dp(8f), 0f, dp(2f), Style.alpha(if (lightText) Color.BLACK else Color.WHITE, alpha * 0.9f))
        tp.color = Style.alpha(pal.shadow, alpha * 0.55f)
        c.drawText(timeText, cx, base + dp(2.5f), tp)
        tp.color = Style.alpha(clockInk, alpha)
        c.drawText(timeText, cx, base, tp)
        tp.typeface = fontReg; tp.textSize = dp(15f)
        tp.color = Style.alpha(if (theme.busy) clockInk else pal.subtext, alpha)
        c.drawText(dateLong, cx, base + dp(28f), tp)
        tp.clearShadowLayer()
        c.restore()
    }

    protected fun drawPanelButton(c: Canvas, r: RectF, pressed: Boolean, glyph: Int, enabled: Boolean) {
        val rad = dp(9f)
        p.style = Paint.Style.FILL; p.shader = null
        p.color = if (pal.dark) 0x40000000 else 0x1A000000
        tmp.set(r); tmp.offset(0f, dp(1.2f)); c.drawRoundRect(tmp, rad, rad, p)
        p.color = pal.btnEdge; c.drawRoundRect(r, rad, rad, p)
        tmp.set(r); tmp.inset(dp(1f), dp(1f))
        p.color = Color.BLACK; p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom,
            if (pressed) pal.btnBot else pal.btnTop, if (pressed) pal.btnTop else pal.btnBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, rad - dp(1f), rad - dp(1f), p); p.shader = null
        val ink = when { !enabled -> Style.alpha(pal.glyph, 0.3f); pressed -> pal.accent; else -> pal.glyph }
        Glyphs.draw(c, glyph, r.centerX(), r.centerY() + if (pressed) dp(0.8f) else 0f, min(r.width(), r.height()) * 0.58f, ink, pal.btnBot)
    }

}
