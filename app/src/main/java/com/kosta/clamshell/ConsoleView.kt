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
abstract class ConsoleView(context: Context) : View(context) {

    companion object {
        const val NET_NONE = 0
        const val NET_WIFI = 1
        const val NET_CELL = 2
        const val B_SELECT = 100
        const val B_HOME = 101
        const val B_START = 102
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
        val changed = shell != this.shell || newPal != pal || theme !== this.theme
        this.shell = shell
        this.theme = theme
        this.pal = newPal
        this.tiltEnabled = tilt
        if (!tilt) { tiltTX = 0f; tiltTY = 0f }
        if (changed && width > 0) layoutAll()
        invalidate()
        return changed
    }

    fun currentPalette() = pal

    fun setInsets(top: Int, bottom: Int) {
        if (top == insetTop && bottom == insetBottom) return
        insetTop = top; insetBottom = bottom
        if (width > 0) layoutAll()
        invalidate()
    }

    fun setStatus(time: String, dShort: String, dLong: String, batt: Int, chg: Boolean, netKind: Int, level: Int) {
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
        val pad = dp(10f)
        val top0 = insetTop + dp(8f)
        val sm = dp(7f)
        val ratio = TOP_RATIOS[topSize.coerceIn(0, TOP_RATIOS.size - 1)]
        val topH = min((w - 2 * pad - 2 * sm) * ratio, h * TOP_CAPS[topSize.coerceIn(0, TOP_CAPS.size - 1)])
        topGlass.set(pad, top0, w - pad, top0 + topH + 2 * sm)
        topScreen.set(topGlass.left + sm, topGlass.top + sm, topGlass.right - sm, topGlass.bottom - sm)
        hinge.set(pad + dp(2f), topGlass.bottom + dp(7f), w - pad - dp(2f), topGlass.bottom + dp(27f))

        val rowH = dp(44f)
        val bottomLimit = h - insetBottom - dp(4f)
        btnRow.set(0f, bottomLimit - rowH, w, bottomLimit)
        val bpad = dp(16f)
        botGlass.set(bpad, hinge.bottom + dp(9f), w - bpad, btnRow.top - dp(2f))
        val bm = dp(5f)
        botScreen.set(botGlass.left + bm, botGlass.top + bm, botGlass.right - bm, botGlass.bottom - bm)

        status.set(topScreen.left, topScreen.top, topScreen.right, topScreen.top + dp(22f))
        stage.set(topScreen.left, status.bottom, topScreen.right, topScreen.bottom)

        val sw = dp(52f); val sh = dp(17f); val hw = dp(74f); val hh = dp(25f)
        val gap2 = dp(26f); val by = btnRow.top + dp(17f)
        btnHome.set(w / 2 - hw / 2, by - hh / 2, w / 2 + hw / 2, by + hh / 2)
        btnSelect.set(btnHome.left - gap2 - sw, by - sh / 2, btnHome.left - gap2, by + sh / 2)
        btnStart.set(btnHome.right + gap2, by - sh / 2, btnHome.right + gap2 + sw, by + sh / 2)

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

        // speaker grilles above the top screen, if there is room
        val room = topGlass.top
        if (room > dp(14f)) {
            val cy = room / 2f + dp(1f)
            for (side in 0..1) {
                val cx = if (side == 0) w * 0.13f else w * 0.87f
                for (rr in -1..1) for (cc in -2..2) {
                    val x = cx + cc * dp(5f); val y = cy + rr * dp(4.6f)
                    q.color = Style.alpha(shell.hi, 0.6f); c.drawCircle(x, y + dp(0.7f), dp(1f), q)
                    q.color = Style.alpha(shell.lo, 0.95f); c.drawCircle(x, y, dp(1f), q)
                }
            }
        }

        // top glass
        val r = dp(14f)
        q.color = Style.alpha(shell.lo, 0.75f)
        tmp.set(topGlass); tmp.inset(-dp(1.5f), -dp(1.5f)); c.drawRoundRect(tmp, r + dp(1.5f), r + dp(1.5f), q)
        q.color = 0xFF0B0D10.toInt(); c.drawRoundRect(topGlass, r, r, q)
        q.color = Color.BLACK; q.shader = LinearGradient(topGlass.left, topGlass.top, topGlass.left + topGlass.width() * 0.6f, topGlass.bottom,
            intArrayOf(0x2EFFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(topGlass, r, r, q); q.shader = null

        // bottom screen well
        val r2 = dp(9f)
        q.color = Style.alpha(shell.hi, 0.55f)
        tmp.set(botGlass); tmp.offset(0f, dp(1.2f)); tmp.inset(-dp(1f), -dp(1f)); c.drawRoundRect(tmp, r2, r2, q)
        q.color = Style.alpha(shell.lo, 0.9f)
        tmp.set(botGlass); tmp.inset(-dp(1f), -dp(1f)); c.drawRoundRect(tmp, r2, r2, q)
        q.color = 0xFF111317.toInt(); c.drawRoundRect(botGlass, r2, r2, q)

        // hinge
        val hr = hinge.height() / 2
        q.color = 0x38000000; tmp.set(hinge); tmp.offset(0f, dp(2.5f)); c.drawRoundRect(tmp, hr, hr, q)
        q.color = Color.BLACK; q.shader = LinearGradient(0f, hinge.top, 0f, hinge.bottom,
            intArrayOf(shell.hi, shell.base, Style.mix(shell.base, shell.lo, 0.5f), shell.lo),
            floatArrayOf(0f, 0.35f, 0.72f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(hinge, hr, hr, q)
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
        val px = -tiltX * dp(8f); val py = -tiltY * dp(6f)
        topBg?.let { c.drawBitmap(it, topScreen.left - m + px, topScreen.top - m + py, null) }
        if (theme.animatedTop) {
            c.save(); c.translate(px * 0.5f, py * 0.5f)
            runCatching { theme.drawTop(c, topScreen, themeTime(now), dens) }
            c.restore()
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
        tp.letterSpacing = 0f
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

    protected fun drawStatus(c: Canvas) {
        p.style = Paint.Style.FILL; p.shader = null
        p.color = pal.statusBg; c.drawRect(status, p)
        p.color = pal.statusLine; c.drawRect(status.left, status.bottom - dp(1f), status.right, status.bottom, p)
        val ink = pal.statusText
        val cy = status.centerY()

        // signal
        val x0 = status.left + dp(10f)
        if (net == NET_WIFI) {
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.8f); p.strokeCap = Paint.Cap.ROUND
            val ox = x0 + dp(8f); val oy = cy + dp(5.5f)
            for (i in 1..3) {
                p.color = if (netLevel >= i) ink else Style.alpha(ink, 0.25f)
                val rr = dp(3.3f) * i
                tmp.set(ox - rr, oy - rr, ox + rr, oy + rr)
                c.drawArc(tmp, -135f, 90f, false, p)
            }
            p.style = Paint.Style.FILL; p.color = ink; c.drawCircle(ox, oy, dp(1.4f), p)
            p.strokeCap = Paint.Cap.BUTT
        } else {
            for (i in 0 until 4) {
                val bh = dp(3.5f) + i * dp(2.4f)
                p.color = if (net == NET_CELL && netLevel > i) ink else Style.alpha(ink, 0.25f)
                tmp.set(x0 + i * dp(4.2f), cy + dp(5f) - bh, x0 + i * dp(4.2f) + dp(2.8f), cy + dp(5f))
                c.drawRoundRect(tmp, dp(0.8f), dp(0.8f), p)
            }
            if (net == NET_NONE) {
                tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(10f); tp.color = Style.alpha(ink, 0.6f)
                c.drawText("OFFLINE", x0 + dp(21f), cy + dp(3.5f), tp)
            }
        }

        // battery
        val bw = dp(23f); val bh = dp(11.5f)
        val bx = status.right - dp(10f) - bw - dp(2f)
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

        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(12f)
        tp.color = ink; tp.textAlign = Paint.Align.RIGHT
        val textRight = bx - if (charging) dp(17f) else dp(8f)
        val ty = cy + dp(4.2f)
        c.drawText(timeText, textRight, ty, tp)
        val tw = tp.measureText(timeText)
        tp.typeface = fontReg; tp.color = Style.alpha(ink, 0.8f)
        c.drawText(dateShort, textRight - tw - dp(9f), ty, tp)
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
