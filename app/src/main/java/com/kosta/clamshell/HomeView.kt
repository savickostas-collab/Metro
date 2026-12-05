package com.kosta.clamshell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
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
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random

/**
 * The whole launcher: a clamshell handheld drawn edge to edge. The top screen shows the
 * selected app (or a clock), the bottom screen holds a horizontally scrolling icon grid.
 */
@SuppressLint("ViewConstructor")
class HomeView(context: Context, private val host: Host) : View(context) {

    interface Host {
        fun launchApp(app: AppEntry, bounds: Rect)
        fun showAppInfo(app: AppEntry, bounds: Rect)
        fun uninstallApp(app: AppEntry)
        fun applet(id: Int)
        fun openSettings()
        fun expandNotifications()
        fun saveLayout(slots: List<String?>)
        fun saveRows(rows: Int)
        fun sfx(id: Int)
        fun bannerIcon(app: AppEntry, px: Int): Bitmap?
    }

    companion object {
        const val MIN_ROWS = 2
        const val MAX_ROWS = 7

        const val APPLET_QS = 0
        const val APPLET_PHONE = 1
        const val APPLET_MESSAGES = 2
        const val APPLET_CONTACTS = 3
        const val APPLET_BROWSER = 4
        const val APPLET_CAMERA = 5
        const val APPLET_NOTIFS = 6
        const val APPLET_CLOCK = 7

        const val NET_NONE = 0
        const val NET_WIFI = 1
        const val NET_CELL = 2

        private val APPLET_GLYPH = intArrayOf(
            Glyphs.SUN, Glyphs.PHONE, Glyphs.MESSAGE, Glyphs.CONTACTS, Glyphs.GLOBE, Glyphs.CAMERA, Glyphs.BELL
        )

        private const val B_SELECT = 100
        private const val B_HOME = 101
        private const val B_START = 102
        private const val B_ZOOM_OUT = 103
        private const val B_ZOOM_IN = 104

        private const val M_NONE = 0
        private const val M_PRESS = 1
        private const val M_SCROLL = 2
        private const val M_DRAG = 3
        private const val M_SCRUB = 4
        private const val M_BUTTON = 5
        private const val M_TOP = 6
        private const val M_PINCH = 7

        private const val Z_NONE = 0
        private const val Z_INFO = 1
        private const val Z_UNINSTALL = 2

        private fun easeOutCubic(t: Float): Float { val u = 1f - t; return 1f - u * u * u }
        private fun easeOutBack(t: Float): Float {
            val c1 = 1.70158f; val c3 = c1 + 1f; val u = t - 1f
            return 1f + c3 * u * u * u + c1 * u * u
        }
    }

    // ------------------------------------------------------------------ units & fonts
    private val dens = resources.displayMetrics.density
    private fun dp(v: Float) = v * dens
    private fun dp(v: Int) = v * dens

    private val fontBold: Typeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/nunito_800.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
    private val fontReg: Typeface =
        runCatching { Typeface.createFromAsset(context.assets, "fonts/nunito_700.ttf") }.getOrDefault(Typeface.DEFAULT)

    // ------------------------------------------------------------------ data
    private var apps: Map<String, AppEntry> = emptyMap()
    private var slots: MutableList<String?> = ArrayList()
    private var selectedKey: String? = null
    private var bannerBmp: Bitmap? = null
    private var bannerBmpKey: String? = null
    private var prevKey: String? = null
    private var prevBanner: Bitmap? = null
    private var bannerAt = 0L

    // ------------------------------------------------------------------ settings
    private var shell: Shell = Style.SHELLS[1]
    private var pal: Palette = Style.LIGHT
    private var theme: HomeTheme = Themes.BUILTIN[0]
    var updateAvailable = false
        set(v) { field = v; invalidate() }
    private var tiltEnabled = true
    private var oneTap = false
    var rows = 4
        private set

    // ------------------------------------------------------------------ status
    private var timeText = "12:00"
    private var dateShort = ""
    private var dateLong = ""
    private var battery = 100
    private var charging = false
    private var net = NET_NONE
    private var netLevel = 0

    // ------------------------------------------------------------------ geometry
    private var insetTop = 0
    private var insetBottom = 0
    private val topGlass = RectF(); private val topScreen = RectF()
    private val hinge = RectF()
    private val botGlass = RectF(); private val botScreen = RectF()
    private val btnRow = RectF()
    private val status = RectF(); private val stage = RectF(); private val plate = RectF()
    private val strip = RectF(); private val grid = RectF(); private val footer = RectF()
    private val appletRects = Array(7) { RectF() }
    private val zoomOut = RectF(); private val zoomIn = RectF(); private val track = RectF()
    private val btnSelect = RectF(); private val btnHome = RectF(); private val btnStart = RectF()
    private val zoneInfo = RectF(); private val zoneUninstall = RectF()

    private var cell = 1f
    private var inset = 0f
    private var frame = 1f
    private var gridPadX = 0f
    private var gridPadY = 0f
    private var shadowMargin = 0f
    private var artInset = 0f

    // ------------------------------------------------------------------ cached bitmaps
    private var shellBmp: Bitmap? = null
    private var topBg: Bitmap? = null
    private var botBg: Bitmap? = null
    private var frameBmp: Bitmap? = null
    private var emptyBmp: Bitmap? = null
    private var glossBmp: Bitmap? = null
    private var bigFrameBmp: Bitmap? = null
    private var bigGlossBmp: Bitmap? = null
    private var bigSize = 0
    private val topParallaxMargin get() = dp(12f)

    // ------------------------------------------------------------------ paints
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val tmp = RectF(); private val tmp2 = RectF()

    // ------------------------------------------------------------------ motion state
    private val scroller = OverScroller(context)
    private var scrollPos = 0f
    private var lastTickCol = 0
    private var tiltX = 0f; private var tiltY = 0f
    private var tiltTX = 0f; private var tiltTY = 0f
    private var lastFrame = 0L
    private var running = false

    private class Anim(val from: RectF, val start: Long, val dur: Long, val clip: Boolean)
    private val anims = HashMap<String, Anim>()

    private var launchKey: String? = null
    private var launchStart = 0L
    private var returnStart = 0L

    // ------------------------------------------------------------------ touch state
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var mode = M_NONE
    private var downX = 0f; private var downY = 0f
    private var lastX = 0f; private var lastY = 0f
    private var pressSlot = -1
    private var pressedButton = -1
    private var velocity: VelocityTracker? = null
    private var dragKey: String? = null
    private var dragFrom = -1
    private var dragX = 0f; private var dragY = 0f
    private var dragStart = 0L
    private var hoverSlot = -1
    private var hoverZone = Z_NONE
    private var pinchAcc = 1f

    private val longPress = Runnable { startDrag() }
    private val launchTimeout = Runnable {
        if (running && launchKey != null) { launchKey = null; returnStart = SystemClock.uptimeMillis(); invalidate() }
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            if (mode == M_DRAG || !grid.contains(d.focusX, d.focusY)) return false
            removeCallbacks(longPress)
            mode = M_PINCH; pinchAcc = 1f; pressSlot = -1
            return true
        }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            pinchAcc *= d.scaleFactor
            if (pinchAcc > 1.28f) { setRows(rows - 1); pinchAcc = 1f }
            else if (pinchAcc < 0.78f) { setRows(rows + 1); pinchAcc = 1f }
            return true
        }
    })

    init {
        isHapticFeedbackEnabled = true
        contentDescription = "Home"
    }

    // ================================================================== public API

    fun setApps(newApps: Map<String, AppEntry>, newSlots: MutableList<String?>) {
        apps = newApps
        slots = newSlots
        if (selectedKey != null && selectedKey !in apps) { selectedKey = null; bannerAt = 0L }
        bannerBmp = null; bannerBmpKey = null
        anims.keys.retainAll(apps.keys)
        clampScroll()
        invalidate()
    }

    fun applySettings(shell: Shell, theme: HomeTheme, systemDark: Boolean, tilt: Boolean, oneTap: Boolean, rows: Int) {
        val newPal = theme.palette(systemDark)
        val changed = shell != this.shell || newPal != pal || rows != this.rows || theme !== this.theme
        this.shell = shell
        this.theme = theme
        this.pal = newPal
        this.tiltEnabled = tilt
        this.oneTap = oneTap
        this.rows = rows.coerceIn(MIN_ROWS, MAX_ROWS)
        if (!tilt) { tiltTX = 0f; tiltTY = 0f }
        if (changed && width > 0) { layoutAll(); bigSize = 0 }
        invalidate()
    }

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
        running = on
        if (on) invalidate()
    }

    fun shellIsLight() = shell.isLight

    /** Called when we come back to the foreground after launching something. */
    fun onReturn() {
        removeCallbacks(launchTimeout)
        if (launchKey != null) {
            launchKey = null
            returnStart = SystemClock.uptimeMillis()
            host.sfx(Sfx.RETURN)
        }
        invalidate()
    }

    /** HOME pressed while already home: clear the selection and go back to the start. */
    fun homePressed() {
        cancelDrag()
        if (selectedKey != null || scrollPos > 1f) host.sfx(Sfx.BACK)
        select(null)
        snapTo(0f)
        invalidate()
    }

    fun handleBack(): Boolean {
        if (mode == M_DRAG) { cancelDrag(); return true }
        if (selectedKey != null) { host.sfx(Sfx.BACK); select(null); invalidate(); return true }
        return false
    }

    // debug hooks used by the screenshot test
    fun debugSelect(key: String?) { select(key); bannerAt = -100000L }
    fun debugSettle() { bannerAt = -100000L }
    fun debugSelectAged(key: String, ageMs: Long) { select(key); bannerAt = SystemClock.uptimeMillis() - ageMs; sparkFor = Long.MIN_VALUE }
    fun debugDrag(slot: Int, x: Float, y: Float) {
        val key = slots.getOrNull(slot) ?: return
        mode = M_DRAG; dragKey = key; dragFrom = slot; dragX = x; dragY = y; dragStart = -100000L
        updateHover()
    }
    fun debugScrollTo(col: Int) { scrollPos = (col * cell).coerceIn(0f, maxScroll()) }
    fun debugSlotCenter(slot: Int): Pair<Float, Float> { slotFrame(slot, tmp); return tmp.centerX() to tmp.centerY() }
    fun debugZoneCenter(info: Boolean): Pair<Float, Float> { layoutZones(); val r = if (info) zoneInfo else zoneUninstall; return r.centerX() to r.centerY() }

    // ================================================================== layout

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) layoutAll()
    }

    private fun layoutAll() {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = dp(10f)
        val top0 = insetTop + dp(8f)
        val sm = dp(7f)
        val topH = min((w - 2 * pad - 2 * sm) * 0.58f, h * 0.33f)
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

        strip.set(botScreen.left, botScreen.top, botScreen.right, botScreen.top + dp(48f))
        footer.set(botScreen.left, botScreen.bottom - dp(42f), botScreen.right, botScreen.bottom)
        grid.set(botScreen.left, strip.bottom, botScreen.right, footer.top)

        val b = dp(34f); val cy = strip.centerY()
        appletRects[0].set(strip.left + dp(8f), cy - b / 2, strip.left + dp(8f) + b, cy + b / 2)
        appletRects[6].set(strip.right - dp(8f) - b, cy - b / 2, strip.right - dp(8f), cy + b / 2)
        val midL = appletRects[0].right + dp(12f); val midR = appletRects[6].left - dp(12f)
        val gap = ((midR - midL - 5 * b) / 4f).coerceIn(dp(2f), dp(14f))
        val total = 5 * b + 4 * gap
        val sx = (midL + midR) / 2f - total / 2f
        for (i in 0 until 5) {
            val l = sx + i * (b + gap)
            appletRects[i + 1].set(l, cy - b / 2, l + b, cy + b / 2)
        }

        val zw = dp(32f); val zh = dp(28f); val fy = footer.centerY()
        zoomOut.set(footer.left + dp(8f), fy - zh / 2, footer.left + dp(8f) + zw, fy + zh / 2)
        zoomIn.set(zoomOut.right + dp(5f), fy - zh / 2, zoomOut.right + dp(5f) + zw, fy + zh / 2)
        track.set(zoomIn.right + dp(16f), fy - dp(4f), footer.right - dp(16f), fy + dp(4f))

        val sw = dp(52f); val sh = dp(17f); val hw = dp(74f); val hh = dp(25f)
        val gap2 = dp(26f); val by = btnRow.top + dp(17f)
        btnHome.set(w / 2 - hw / 2, by - hh / 2, w / 2 + hw / 2, by + hh / 2)
        btnSelect.set(btnHome.left - gap2 - sw, by - sh / 2, btnHome.left - gap2, by + sh / 2)
        btnStart.set(btnHome.right + gap2, by - sh / 2, btnHome.right + gap2 + sw, by + sh / 2)

        layoutZones()
        layoutGrid()
        buildShell()
        buildScreens()
        bigSize = 0
    }

    private fun layoutZones() {
        val m = dp(14f); val g = dp(12f)
        val top = stage.top + m; val bot = stage.bottom - m
        val mid = stage.centerX()
        zoneInfo.set(stage.left + m, top, mid - g / 2, bot)
        zoneUninstall.set(mid + g / 2, top, stage.right - m, bot)
    }

    private fun layoutGrid() {
        gridPadY = dp(8f); gridPadX = dp(8f)
        cell = ((grid.height() - 2 * gridPadY) / rows).coerceAtLeast(dp(20f))
        inset = cell * 0.075f
        frame = cell - 2 * inset
        buildCellBitmaps()
        clampScroll()
        lastTickCol = round(scrollPos / cell).toInt()
    }

    // ================================================================== bitmap builders

    private fun buildShell() {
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
        tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(8.5f)
        tp.letterSpacing = 0.35f; tp.textAlign = Paint.Align.CENTER
        val ty = hinge.centerY() + dp(3f)
        tp.color = Style.alpha(shell.hi, 0.55f); c.drawText("CLAMSHELL", hinge.centerX(), ty + dp(0.8f), tp)
        tp.color = Style.alpha(shell.lo, 0.85f); c.drawText("CLAMSHELL", hinge.centerX(), ty, tp)
        tp.letterSpacing = 0f

        shellBmp?.recycle()
        shellBmp = bmp
    }

    private fun buildScreens() {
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

    private fun buildCellBitmaps() {
        shadowMargin = dp(6f)
        artInset = frame * 0.08f
        frameBmp?.recycle(); emptyBmp?.recycle(); glossBmp?.recycle()
        frameBmp = makeFrame(frame, shadowMargin, dp(2.6f), dp(1.3f))
        emptyBmp = makeEmpty(frame, shadowMargin)
        glossBmp = makeGloss(frame - 2 * artInset)
    }

    private fun makeFrame(f: Float, sm: Float, blur: Float, dy: Float): Bitmap {
        val s = (f + 2 * sm).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val q = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = RectF(sm, sm, sm + f, sm + f)
        val fr = f * 0.16f
        q.color = pal.frameTop
        q.setShadowLayer(blur, 0f, dy, pal.shadow)
        c.drawRoundRect(r, fr, fr, q)
        q.clearShadowLayer()
        q.color = Color.BLACK; q.shader = LinearGradient(0f, r.top, 0f, r.bottom, pal.frameTop, pal.frameBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, fr, fr, q); q.shader = null
        q.style = Paint.Style.STROKE; q.strokeWidth = dp(1f); q.color = pal.frameEdge
        r.inset(dp(0.5f), dp(0.5f)); c.drawRoundRect(r, fr, fr, q)
        return b
    }

    private fun makeEmpty(f: Float, sm: Float): Bitmap {
        val s = (f + 2 * sm).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val q = Paint(Paint.ANTI_ALIAS_FLAG)
        val e = f * 0.07f
        val r = RectF(sm + e, sm + e, sm + f - e, sm + f - e)
        val fr = (f - 2 * e) * 0.16f
        q.color = Color.BLACK; q.shader = LinearGradient(0f, r.top, 0f, r.bottom, pal.emptyTop, pal.emptyBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, fr, fr, q)
        q.color = Color.BLACK; q.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.3f,
            if (pal.dark) 0x30000000 else 0x18000000, 0x00000000, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, fr, fr, q); q.shader = null
        q.style = Paint.Style.STROKE; q.strokeWidth = dp(1f)
        q.color = pal.emptyEdge; c.drawRoundRect(r, fr, fr, q)
        return b
    }

    private fun makeGloss(a: Float): Bitmap {
        val s = a.toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val q = Paint(Paint.ANTI_ALIAS_FLAG)
        val rad = s * 0.17f
        q.color = Color.BLACK; q.shader = LinearGradient(0f, 0f, 0f, s * 0.52f,
            intArrayOf(0x5CFFFFFF, 0x1AFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.85f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, 0f, s.toFloat(), s.toFloat()), rad, rad, q)
        q.shader = null
        q.style = Paint.Style.STROKE; q.strokeWidth = s * 0.012f + 1f; q.color = 0x40FFFFFF
        c.drawRoundRect(RectF(1f, 1f, s - 1f, s - 1f), rad, rad, q)
        return b
    }

    // ================================================================== grid maths

    private fun totalCols(): Int {
        val last = slots.indexOfLast { it != null }
        val used = if (last < 0) 0 else last / rows + 1
        val visible = ceil((grid.width() - 2 * gridPadX) / cell).toInt()
        val extra = if (mode == M_DRAG) 2 else 1
        return max(used + extra, visible)
    }

    private fun contentWidth() = 2 * gridPadX + totalCols() * cell
    private fun maxScroll() = max(0f, contentWidth() - grid.width())
    private fun clampScroll() { scrollPos = scrollPos.coerceIn(0f, maxScroll()) }

    private fun slotFrame(i: Int, out: RectF) {
        val l = grid.left + gridPadX + (i / rows) * cell - scrollPos + inset
        val t = grid.top + gridPadY + (i % rows) * cell + inset
        out.set(l, t, l + frame, t + frame)
    }

    private fun slotAt(x: Float, y: Float): Int {
        if (!grid.contains(x, y)) return -1
        val col = floor((x - grid.left - gridPadX + scrollPos) / cell).toInt()
        val row = floor((y - grid.top - gridPadY) / cell).toInt()
        if (col < 0 || row < 0 || row >= rows) return -1
        return col * rows + row
    }

    private fun snapTo(x: Float) {
        val target = (round(x / cell) * cell).coerceIn(0f, maxScroll())
        val dist = abs(target - scrollPos)
        scroller.forceFinished(true)
        scroller.startScroll(scrollPos.toInt(), 0, (target - scrollPos).toInt(), 0,
            (200 + dist / dens * 1.1f).toInt().coerceAtMost(650))
        invalidate()
    }

    private fun ensureVisible(i: Int) {
        val col = i / rows
        val left = col * cell
        val right = (col + 1) * cell + 2 * gridPadX
        if (left < scrollPos) snapTo(left)
        else if (right - scrollPos > grid.width()) snapTo(ceil((right - grid.width()) / cell) * cell)
    }

    // ================================================================== drawing

    override fun onDraw(c: Canvas) {
        val shellB = shellBmp ?: return
        val now = SystemClock.uptimeMillis()
        step(now)

        c.drawBitmap(shellB, 0f, 0f, null)
        drawLeds(c)
        drawShellButtons(c)
        drawTop(c, now)
        drawBottom(c, now)
        drawFloating(c, now)
        drawFlash(c, now)

        schedule(now)
    }

    private val epoch = SystemClock.uptimeMillis()
    private fun themeTime(now: Long) = ((now - epoch) % 3_600_000L) / 1000f

    private fun step(now: Long) {
        val dt = if (lastFrame == 0L) 16L else (now - lastFrame).coerceIn(0L, 64L)
        lastFrame = now
        if (scroller.computeScrollOffset()) scrollPos = scroller.currX.toFloat()
        if (mode == M_DRAG) {
            val edge = cell * 0.5f
            val speed = dp(0.9f) * dt
            if (dragY > grid.top && dragY < grid.bottom + dp(40f)) {
                if (dragX < grid.left + edge) scrollPos -= speed
                else if (dragX > grid.right - edge) scrollPos += speed
            }
            clampScroll()
            updateHover()
        }
        val col = round(scrollPos / cell).toInt()
        if (col != lastTickCol) {
            lastTickCol = col
            if (mode == M_SCROLL || mode == M_SCRUB || !scroller.isFinished) host.sfx(Sfx.TICK)
        }
        val k = 0.12f
        tiltX += (tiltTX - tiltX) * k
        tiltY += (tiltTY - tiltY) * k
    }

    private fun schedule(now: Long) {
        if (!running) return
        val busy = mode == M_DRAG || mode == M_SCROLL || mode == M_SCRUB || mode == M_PINCH ||
                !scroller.isFinished || anims.isNotEmpty() || launchKey != null || returnStart != 0L ||
                now - bannerAt < 2200 || sparks.isNotEmpty() || abs(tiltX - tiltTX) > 0.01f || abs(tiltY - tiltTY) > 0.01f
        val ambient = selectedKey != null || tiltEnabled || charging || theme.animatedTop || theme.animatedBottom || updateAvailable || sparks.isNotEmpty()
        if (busy) postInvalidateOnAnimation()
        else if (ambient) postInvalidateDelayed(33)
    }

    // ---------------------------------------------------------------- shell parts

    private fun drawLeds(c: Canvas) {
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

    private fun drawLed(c: Canvas, x: Float, y: Float, color: Int, on: Boolean) {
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

    private fun drawShellButtons(c: Canvas) {
        drawShellButton(c, btnSelect, pressedButton == B_SELECT, -1)
        drawShellButton(c, btnHome, pressedButton == B_HOME, Glyphs.HOME)
        drawShellButton(c, btnStart, pressedButton == B_START, -1)
        tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(8.5f)
        tp.letterSpacing = 0.18f; tp.textAlign = Paint.Align.CENTER
        tp.color = Style.alpha(shell.ink, 0.85f)
        val ly = btnHome.bottom + dp(12f)
        c.drawText("SELECT", btnSelect.centerX(), ly, tp)
        c.drawText("HOME", btnHome.centerX(), ly, tp)
        c.drawText("START", btnStart.centerX(), ly, tp)
        tp.letterSpacing = 0f
    }

    private fun drawShellButton(c: Canvas, r: RectF, pressed: Boolean, glyph: Int) {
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

    // ---------------------------------------------------------------- top screen

    private fun drawTop(c: Canvas, now: Long) {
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

        if (mode == M_DRAG) {
            drawZones(c)
        } else {
            val age = (now - bannerAt) / 1000f
            val outT = (age / 0.24f).coerceIn(0f, 1f)
            if (outT < 1f) {
                val pa = prevKey?.let { apps[it] }
                if (pa != null) drawBannerOut(c, now, pa, prevBanner, outT)
                else drawClock(c, 1f - outT, 1f + 0.06f * outT)
            }
            val sa = selectedKey?.let { apps[it] }
            if (sa != null) drawBannerIn(c, now, sa, bannerFor(sa), age)
            else {
                val inT = ((age - 0.12f) / 0.3f).coerceIn(0f, 1f)
                if (inT > 0f) drawClock(c, inT, 0.9f + 0.1f * easeOutBack(inT))
            }
            drawSparks(c, now)
        }
        drawStatus(c)
        c.restore()
    }

    private fun bannerSize(): Float {
        val plateH = dp(48f)
        val area = stage.height() - plateH - dp(18f)
        return min(area * 0.78f, dp(128f))
    }

    private fun bannerFor(app: AppEntry): Bitmap? {
        if (bannerBmpKey != app.key || bannerBmp == null) {
            val px = (bannerSize() * 0.88f).toInt().coerceAtLeast(16)
            bannerBmp = host.bannerIcon(app, px) ?: app.icon
            bannerBmpKey = app.key
        }
        return bannerBmp
    }

    private fun ensureBigFrame(s: Float) {
        val si = s.toInt()
        if (si == bigSize && bigFrameBmp != null) return
        bigSize = si
        bigFrameBmp?.recycle(); bigGlossBmp?.recycle()
        bigFrameBmp = makeFrame(s, dp(14f), dp(7f), dp(4f))
        bigGlossBmp = makeGloss(s * (1f - 0.16f))
    }

    private val cam = android.graphics.Camera().apply { setLocation(0f, 0f, -14f) }
    private val camM = android.graphics.Matrix()
    private val clipPath = android.graphics.Path()

    private class Spark(val x: Float, val y: Float, val vx: Float, val vy: Float, val born: Long, val life: Float, val size: Float, val color: Int)
    private val sparks = ArrayList<Spark>()
    private var sparkFor = Long.MIN_VALUE
    private val rnd = Random(42)

    private fun easeOutBounce(x: Float): Float {
        val n1 = 7.5625f; val d1 = 2.75f
        return when {
            x < 1f / d1 -> n1 * x * x
            x < 2f / d1 -> { val y = x - 1.5f / d1; n1 * y * y + 0.75f }
            x < 2.5f / d1 -> { val y = x - 2.25f / d1; n1 * y * y + 0.9375f }
            else -> { val y = x - 2.625f / d1; n1 * y * y + 0.984375f }
        }
    }

    private fun bannerRest(): Float {
        val plateH = dp(48f)
        plate.set(stage.left + dp(14f), stage.bottom - plateH - dp(10f), stage.right - dp(14f), stage.bottom - dp(10f))
        return (stage.top + dp(6f) + plate.top - dp(4f)) / 2f - dp(2f)
    }

    private fun spawnSparks(x: Float, y: Float, s: Float, now: Long) {
        val cols = intArrayOf(pal.accent, Color.WHITE, 0xFFFFE066.toInt(), Style.mix(pal.accent, Color.WHITE, 0.5f))
        for (i in 0 until 16) {
            val ang = (PI * (1.0 + 0.08 + 0.84 * rnd.nextFloat())).toFloat()
            val sp = dp(110f + 170f * rnd.nextFloat())
            sparks.add(Spark(x + (rnd.nextFloat() - 0.5f) * s * 0.7f, y, kotlin.math.cos(ang) * sp, sin(ang) * sp,
                now, 0.55f + 0.45f * rnd.nextFloat(), dp(3.5f + 4.5f * rnd.nextFloat()), cols[i % cols.size]))
        }
    }

    private fun drawSparks(c: Canvas, now: Long) {
        if (sparks.isEmpty()) return
        val g = dp(520f)
        val it = sparks.iterator()
        while (it.hasNext()) {
            val sp = it.next()
            val t = (now - sp.born) / 1000f
            if (t > sp.life || t < 0f) { it.remove(); continue }
            val u = t / sp.life
            val x = sp.x + sp.vx * t
            val y = sp.y + sp.vy * t + 0.5f * g * t * t
            Art.sparkle(c, x, y, sp.size * (1f - 0.5f * u), Style.alpha(sp.color, 1f - u * u))
        }
    }

    /** Frame + art (or the card's back) for the big top-screen icon, centred on the origin. */
    private fun drawBigIcon(c: Canvas, s: Float, art: Bitmap?, angleY: Float, angleX: Float, alpha: Float, shineU: Float) {
        cam.save(); cam.rotateY(angleY); cam.rotateX(angleX); cam.getMatrix(camM); cam.restore()
        c.concat(camM)
        val a255 = (alpha * 255).toInt().coerceIn(0, 255)
        bmpPaint.alpha = a255
        bigFrameBmp?.let { c.drawBitmap(it, -it.width / 2f, -it.height / 2f, bmpPaint) }
        val ai = s * 0.08f
        tmp.set(-s / 2 + ai, -s / 2 + ai, s / 2 - ai, s / 2 - ai)
        val ry = Math.toRadians(angleY.toDouble()); val rx = Math.toRadians(angleX.toDouble())
        val facing = kotlin.math.cos(ry) * kotlin.math.cos(rx) >= 0
        if (facing) {
            if (art != null) c.drawBitmap(art, null, tmp, bmpPaint)
            bigGlossBmp?.let { c.drawBitmap(it, null, tmp, bmpPaint) }
            if (shineU in 0f..1f) {
                val rad = tmp.width() * 0.17f
                clipPath.reset(); clipPath.addRoundRect(tmp, rad, rad, android.graphics.Path.Direction.CW)
                c.save(); c.clipPath(clipPath)
                val bx = tmp.left - s * 0.6f + shineU * s * 1.9f
                p.style = Paint.Style.FILL; p.color = Color.BLACK
                p.shader = LinearGradient(bx - s * 0.22f, tmp.top, bx + s * 0.08f, tmp.bottom,
                    intArrayOf(0x00FFFFFF, Style.alpha(0x99FFFFFF.toInt(), alpha), 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                c.drawRect(tmp, p); p.shader = null
                c.restore()
            }
        } else {
            // the back of the card
            val rad = tmp.width() * 0.17f
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, Style.alpha(Style.mix(pal.accent, Color.WHITE, 0.35f), alpha),
                Style.alpha(pal.accent, alpha), Shader.TileMode.CLAMP)
            c.drawRoundRect(tmp, rad, rad, p); p.shader = null
            Art.sparkle(c, 0f, 0f, s * 0.22f, Style.alpha(Color.WHITE, alpha * 0.9f))
            Art.sparkle(c, s * 0.2f, -s * 0.18f, s * 0.08f, Style.alpha(Color.WHITE, alpha * 0.7f))
        }
        bmpPaint.alpha = 255
    }

    private fun drawFloorShadow(c: Canvas, x: Float, y: Float, w: Float, alpha: Float) {
        if (alpha <= 0f) return
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = RadialGradient(x, y, w, Style.alpha(pal.shadow, alpha), Style.alpha(pal.shadow, 0f), Shader.TileMode.CLAMP)
        c.save(); c.scale(1f, 0.18f, x, y); c.drawCircle(x, y, w, p); c.restore(); p.shader = null
    }

    private fun drawPlate(c: Canvas, app: AppEntry, alpha: Float, dy: Float, reveal: Float) {
        if (alpha <= 0f) return
        c.save(); c.translate(0f, dy)
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(pal.plate, alpha)
        p.setShadowLayer(dp(4f), 0f, dp(1.5f), Style.alpha(pal.shadow, alpha * 0.8f))
        val pr = dp(12f)
        c.drawRoundRect(plate, pr, pr, p)
        p.clearShadowLayer()
        p.color = Style.alpha(pal.accent, alpha)
        tmp.set(plate.left + dp(8f), plate.top + dp(10f), plate.left + dp(12f), plate.bottom - dp(10f))
        c.drawRoundRect(tmp, dp(2f), dp(2f), p)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold; tp.textSize = dp(17f); tp.color = Style.alpha(pal.text, alpha)
        val avail = plate.width() - dp(40f)
        val label = TextUtils.ellipsize(app.label, tp, avail, TextUtils.TruncateAt.END).toString()
        val shown = if (reveal >= 1f) label else label.take(ceil(label.length * reveal).toInt())
        // keep the text centred as if fully shown, so letters pop in place
        val full = tp.measureText(label)
        tp.textAlign = Paint.Align.LEFT
        c.drawText(shown, plate.centerX() - full / 2f, plate.top + dp(23f), tp)
        tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontReg; tp.textSize = dp(11f); tp.color = Style.alpha(pal.subtext, alpha * reveal.coerceIn(0f, 1f))
        val sub = TextUtils.ellipsize(app.subtitle, tp, avail, TextUtils.TruncateAt.END).toString()
        c.drawText(sub, plate.centerX(), plate.top + dp(39f), tp)
        c.restore()
    }

    private fun drawBannerIn(c: Canvas, now: Long, app: AppEntry, art: Bitmap?, age: Float) {
        val s = bannerSize()
        ensureBigFrame(s)
        val restY = bannerRest()
        val sec = now / 1000f
        val dropDur = 0.6f
        val pDrop = (age / dropDur).coerceIn(0f, 1f)
        val fall = 1f - easeOutBounce(pDrop)
        val dropH = restY - stage.top + s * 0.9f
        val settle = ((age - 0.65f) / 0.6f).coerceIn(0f, 1f)
        val bob = sin(sec * 2f * PI.toFloat() / 3.2f) * dp(3.5f) * settle
        val cx = stage.centerX() + tiltX * dp(16f)
        val cy = restY - fall * dropH + bob + tiltY * dp(8f)
        val spin = 360f * (1f - easeOutCubic((age / 0.8f).coerceIn(0f, 1f)))
        val sway = sin(sec * 2f * PI.toFloat() / 4.6f) * 13f * settle
        val angleY = spin + sway + tiltX * 22f
        val angleX = (-tiltY * 12f + sin(sec * 2f * PI.toFloat() / 6.1f) * 4f) * settle
        val impact = dropDur / 2.75f
        val e = age - impact
        var squash = if (e > 0f) 0.17f * kotlin.math.exp(-e * 7f) * kotlin.math.cos(e * 24f) else -0.07f * pDrop / 0.36f
        if (age > 2f) squash = 0f
        var scale = 1f
        var alpha = (age / 0.12f).coerceIn(0f, 1f)
        if (launchKey == app.key) {
            val lt = ((now - launchStart) / 200f).coerceIn(0f, 1f)
            scale *= 1f + 0.55f * lt * lt
        }
        val floorY = restY + s / 2f + dp(9f)
        if (e >= 0f && sparkFor != bannerAt && age < 1.5f) {
            sparkFor = bannerAt
            spawnSparks(cx, floorY - dp(4f), s, now)
        }
        // shockwave ring on landing
        if (e in 0f..0.5f) {
            val u = e / 0.5f
            p.style = Paint.Style.STROKE; p.shader = null; p.strokeWidth = dp(3f) * (1f - u)
            p.color = Style.alpha(pal.accent, 0.7f * (1f - u))
            val rr = s * (0.35f + 0.75f * easeOutCubic(u))
            c.save(); c.scale(1f, 0.24f, stage.centerX(), floorY)
            c.drawCircle(stage.centerX(), floorY, rr, p); c.restore()
            p.style = Paint.Style.FILL
        }
        val hfac = 1f - fall * 0.85f
        drawFloorShadow(c, stage.centerX() + tiltX * dp(6f), floorY - bob * 0.3f, s * 0.42f * hfac * (1f - bob / dp(30f)), alpha * hfac)

        val shineCycle = 3.6f
        val st = age - 1.1f
        val shineU = if (st > 0f) ((st % shineCycle) / 0.75f) else -1f

        c.save()
        c.translate(cx, cy + s / 2f * squash)
        c.scale(scale * (1f + squash), scale * (1f - squash))
        drawBigIcon(c, s, art, angleY, angleX, alpha, if (shineU <= 1f) shineU else -1f)
        c.restore()

        val pt = ((age - 0.2f) / 0.45f).coerceIn(0f, 1f)
        drawPlate(c, app, pt, (1f - easeOutBack(pt)) * (plate.height() + dp(18f)), ((age - 0.32f) / 0.35f).coerceIn(0f, 1f))
    }

    private fun drawBannerOut(c: Canvas, now: Long, app: AppEntry, art: Bitmap?, t: Float) {
        val s = bannerSize()
        ensureBigFrame(s)
        val restY = bannerRest()
        val a = 1f - t
        c.save()
        c.translate(stage.centerX() + tiltX * dp(16f), restY - t * dp(10f))
        c.scale(1f - 0.35f * t, 1f - 0.35f * t)
        drawBigIcon(c, s, art, -80f * easeOutCubic(t), 0f, a, -1f)
        c.restore()
        drawPlate(c, app, a, t * dp(24f), 1f)
    }

    private fun drawClock(c: Canvas, alpha: Float, scale: Float) {
        val cx = stage.centerX() + tiltX * dp(10f)
        val cy = stage.centerY() + tiltY * dp(5f)
        c.save(); c.scale(scale, scale, cx, cy)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold
        tp.textSize = min(stage.height() * 0.40f, dp(78f))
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

    private fun drawZones(c: Canvas) {
        val app = dragKey?.let { apps[it] }
        drawZone(c, zoneInfo, Glyphs.INFO, "App info", hoverZone == Z_INFO, true)
        drawZone(c, zoneUninstall, Glyphs.TRASH, if (app?.isSystem == true) "Can't uninstall" else "Uninstall",
            hoverZone == Z_UNINSTALL, app?.isSystem != true)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontReg; tp.textSize = dp(11f); tp.color = pal.subtext
    }

    private fun drawZone(c: Canvas, r: RectF, glyph: Int, label: String, hot: Boolean, enabled: Boolean) {
        val rad = dp(16f)
        val a = if (enabled) 1f else 0.45f
        p.style = Paint.Style.FILL; p.shader = null; p.pathEffect = null
        if (hot && enabled) {
            p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.bottom, Style.mix(pal.accent, Color.WHITE, 0.25f), pal.accent, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, rad, rad, p); p.shader = null
        } else {
            p.color = Style.alpha(pal.zone, a); c.drawRoundRect(r, rad, rad, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f)
            p.pathEffect = DashPathEffect(floatArrayOf(dp(7f), dp(5f)), 0f)
            p.color = Style.alpha(pal.zoneEdge, a)
            tmp.set(r); tmp.inset(dp(1f), dp(1f)); c.drawRoundRect(tmp, rad, rad, p)
            p.pathEffect = null; p.style = Paint.Style.FILL
        }
        val ink = if (hot && enabled) Color.WHITE else Style.alpha(pal.text, a)
        Glyphs.draw(c, glyph, r.centerX(), r.centerY() - dp(10f), dp(38f), ink, if (hot) pal.accent else pal.topA)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold; tp.textSize = dp(14f); tp.color = ink
        c.drawText(label, r.centerX(), r.centerY() + dp(26f), tp)
    }

    private fun drawStatus(c: Canvas) {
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
                tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(10f); tp.color = Style.alpha(ink, 0.6f)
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

        tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(12f)
        tp.color = ink; tp.textAlign = Paint.Align.RIGHT
        val textRight = bx - if (charging) dp(17f) else dp(8f)
        val ty = cy + dp(4.2f)
        c.drawText(timeText, textRight, ty, tp)
        val tw = tp.measureText(timeText)
        tp.typeface = fontReg; tp.color = Style.alpha(ink, 0.8f)
        c.drawText(dateShort, textRight - tw - dp(9f), ty, tp)
    }

    // ---------------------------------------------------------------- bottom screen

    private fun drawBottom(c: Canvas, now: Long) {
        c.save()
        c.clipRect(botScreen)
        botBg?.let { c.drawBitmap(it, botScreen.left, botScreen.top, null) }
        if (theme.animatedBottom) {
            c.save(); c.clipRect(grid)
            val ms = maxScroll()
            runCatching { theme.drawBottom(c, grid, themeTime(now), if (ms > 0f) scrollPos / ms else 0f, dens) }
            c.restore()
        }
        drawGrid(c, now)
        drawStrip(c)
        drawFooter(c)
        c.restore()
    }

    private fun drawGrid(c: Canvas, now: Long) {
        val fb = frameBmp ?: return
        val eb = emptyBmp ?: return
        c.save()
        c.clipRect(grid)
        val cols = totalCols()
        val first = max(0, floor((scrollPos - gridPadX) / cell).toInt() - 1)
        val last = min(cols - 1, ceil((scrollPos + grid.width()) / cell).toInt() + 1)
        val sm = shadowMargin
        val launchT = if (launchKey != null) ((now - launchStart) / 180f).coerceIn(0f, 1f) else 0f
        for (col in first..last) {
            for (row in 0 until rows) {
                val i = col * rows + row
                slotFrame(i, tmp)
                val key = slots.getOrNull(i)
                val app = key?.let { apps[it] }
                if (app == null || key == dragKey || anims.containsKey(key)) {
                    c.drawBitmap(eb, tmp.left - sm, tmp.top - sm, null)
                } else {
                    var sc = 1f
                    if (mode == M_PRESS && i == pressSlot) sc = 0.93f
                    if (key == launchKey) sc = 1f + 0.16f * easeOutCubic(launchT)
                    else if (key == selectedKey && now - bannerAt in 0..380) {
                        val a = (now - bannerAt) / 380f
                        sc *= 1f + 0.13f * sin(PI.toFloat() * a) * (1f - a * 0.5f)
                    }
                    drawIcon(c, app, tmp, sc, fb)
                }
                if (mode == M_DRAG && i == hoverSlot) drawHover(c, tmp, app != null && key != dragKey)
            }
        }
        val sk = selectedKey
        if (sk != null && mode != M_DRAG && !anims.containsKey(sk)) {
            val i = slots.indexOf(sk)
            if (i >= 0) {
                slotFrame(i, tmp)
                if (mode == M_PRESS && i == pressSlot) { val k = frame * 0.035f; tmp.inset(k, k) }
                drawSelection(c, tmp, now)
            }
        }
        c.restore()
    }

    private fun drawIcon(c: Canvas, app: AppEntry, r: RectF, scale: Float, fb: Bitmap) {
        val sm = shadowMargin
        c.save()
        if (scale != 1f) c.scale(scale, scale, r.centerX(), r.centerY())
        val sx = r.width() / frame
        if (abs(sx - 1f) > 0.01f) {
            tmp2.set(r.left - sm * sx, r.top - sm * sx, r.right + sm * sx, r.bottom + sm * sx)
            c.drawBitmap(fb, null, tmp2, bmpPaint)
        } else {
            c.drawBitmap(fb, r.left - sm, r.top - sm, bmpPaint)
        }
        val ai = artInset * sx
        tmp2.set(r.left + ai, r.top + ai, r.right - ai, r.bottom - ai)
        c.drawBitmap(app.icon, null, tmp2, bmpPaint)
        glossBmp?.let { c.drawBitmap(it, null, tmp2, bmpPaint) }
        c.restore()
    }

    private fun drawSelection(c: Canvas, r: RectF, now: Long) {
        val pulse = 0.5f + 0.5f * sin(now / 1000f * 2f * PI.toFloat() / 1.15f)
        val e = dp(3.5f)
        tmp2.set(r); tmp2.inset(-e, -e)
        val rad = frame * 0.16f + e
        p.shader = null; p.style = Paint.Style.STROKE
        p.color = Style.alpha(pal.accent, 0.16f + 0.16f * pulse); p.strokeWidth = dp(9f)
        c.drawRoundRect(tmp2, rad, rad, p)
        p.color = Style.alpha(pal.accent, 0.78f + 0.22f * pulse); p.strokeWidth = dp(3.4f)
        c.drawRoundRect(tmp2, rad, rad, p)
        p.color = Style.alpha(Color.WHITE, 0.35f * pulse); p.strokeWidth = dp(1.2f)
        tmp2.inset(-dp(0.4f), -dp(0.4f))
        c.drawArc(RectF(tmp2.left, tmp2.top, tmp2.left + rad * 2, tmp2.top + rad * 2), 180f, 90f, false, p)
        p.style = Paint.Style.FILL
    }

    private fun drawHover(c: Canvas, r: RectF, occupied: Boolean) {
        val e = dp(3f)
        tmp2.set(r); tmp2.inset(-e, -e)
        val rad = frame * 0.16f + e
        p.shader = null
        p.style = Paint.Style.FILL; p.color = Style.alpha(pal.accent, if (occupied) 0.12f else 0.22f)
        c.drawRoundRect(tmp2, rad, rad, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.4f); p.color = pal.accent
        p.pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
        c.drawRoundRect(tmp2, rad, rad, p)
        p.pathEffect = null; p.style = Paint.Style.FILL
    }

    private fun drawStrip(c: Canvas) {
        p.style = Paint.Style.FILL
        p.color = Color.BLACK; p.shader = LinearGradient(0f, strip.top, 0f, strip.bottom, pal.stripTop, pal.stripBot, Shader.TileMode.CLAMP)
        c.drawRect(strip, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(strip.left, strip.bottom - dp(1f), strip.right, strip.bottom, p)
        p.color = if (pal.dark) 0x30000000 else 0x14000000
        c.drawRect(strip.left, strip.bottom, strip.right, strip.bottom + dp(3f), p)
        for (i in 0 until 7) drawPanelButton(c, appletRects[i], pressedButton == i, APPLET_GLYPH[i], true)
    }

    private fun drawPanelButton(c: Canvas, r: RectF, pressed: Boolean, glyph: Int, enabled: Boolean) {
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

    private fun drawFooter(c: Canvas) {
        p.style = Paint.Style.FILL
        p.color = Color.BLACK; p.shader = LinearGradient(0f, footer.top, 0f, footer.bottom, pal.stripBot, pal.stripTop, Shader.TileMode.CLAMP)
        c.drawRect(footer, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(footer.left, footer.top, footer.right, footer.top + dp(1f), p)
        drawPanelButton(c, zoomOut, pressedButton == B_ZOOM_OUT, Glyphs.MINUS, rows < MAX_ROWS)
        drawPanelButton(c, zoomIn, pressedButton == B_ZOOM_IN, Glyphs.PLUS, rows > MIN_ROWS)

        // scrollbar
        val tr = track.height() / 2
        p.color = pal.track; c.drawRoundRect(track, tr, tr, p)
        p.color = if (pal.dark) 0x40000000 else 0x18000000
        c.drawRoundRect(track.left, track.top, track.right, track.top + dp(2f), tr, tr, p)
        val ms = maxScroll()
        val cw = contentWidth()
        val thumbW = max(dp(30f), track.width() * (grid.width() / cw).coerceAtMost(1f))
        val frac = if (ms > 0f) scrollPos / ms else 0f
        val tx = track.left + (track.width() - thumbW) * frac
        val th = dp(18f)
        tmp.set(tx, track.centerY() - th / 2, tx + thumbW, track.centerY() + th / 2)
        p.color = pal.thumbEdge; c.drawRoundRect(tmp, th / 2, th / 2, p)
        tmp.inset(dp(1f), dp(1f))
        p.color = Color.BLACK; p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom,
            if (mode == M_SCRUB) pal.thumbBot else pal.thumbTop, if (mode == M_SCRUB) pal.thumbTop else pal.thumbBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, th / 2, th / 2, p); p.shader = null
        p.color = Style.alpha(pal.glyph, 0.45f)
        val gx = tmp.centerX()
        for (k in -1..1) c.drawRect(gx + k * dp(4f) - dp(0.7f), tmp.top + dp(5f), gx + k * dp(4f) + dp(0.7f), tmp.bottom - dp(5f), p)
    }

    // ---------------------------------------------------------------- floating & flash

    private fun drawFloating(c: Canvas, now: Long) {
        val fb = frameBmp ?: return
        if (anims.isNotEmpty()) {
            val it = anims.entries.iterator()
            while (it.hasNext()) {
                val (key, a) = it.next()
                val t = (now - a.start).toFloat() / a.dur
                val idx = slots.indexOf(key)
                val app = apps[key]
                if (t >= 1f || idx < 0 || app == null) { it.remove(); continue }
                slotFrame(idx, tmp)
                val e = easeOutCubic(t.coerceAtLeast(0f))
                val l = a.from.left + (tmp.left - a.from.left) * e
                val tt = a.from.top + (tmp.top - a.from.top) * e
                val w = a.from.width() + (tmp.width() - a.from.width()) * e
                if (a.clip) { c.save(); c.clipRect(grid) }
                drawIcon(c, app, RectF(l, tt, l + w, tt + w), 1f, fb)
                if (a.clip) c.restore()
            }
        }
        if (mode == M_DRAG) {
            val app = dragKey?.let { apps[it] } ?: return
            val lift = ((now - dragStart) / 140f).coerceIn(0f, 1f)
            val sz = frame * (1f + 0.14f * easeOutCubic(lift))
            val cx = dragX; val cy = dragY - cell * 0.4f * lift
            // drop shadow
            p.style = Paint.Style.FILL
            p.color = Color.BLACK; p.shader = RadialGradient(cx, cy + sz * 0.62f, sz * 0.55f, pal.shadow, Style.alpha(pal.shadow, 0f), Shader.TileMode.CLAMP)
            c.save(); c.scale(1f, 0.35f, cx, cy + sz * 0.62f)
            c.drawCircle(cx, cy + sz * 0.62f, sz * 0.55f, p); c.restore(); p.shader = null
            c.save(); c.rotate(sin(now / 160f) * 2.2f * lift, cx, cy)
            drawIcon(c, app, RectF(cx - sz / 2, cy - sz / 2, cx + sz / 2, cy + sz / 2), 1f, fb)
            c.restore()
        }
    }

    private fun drawFlash(c: Canvas, now: Long) {
        var a = 0f
        if (launchKey != null) {
            a = ((now - launchStart) / 200f).coerceIn(0f, 1f) * 0.94f
        } else if (returnStart != 0L) {
            val t = (now - returnStart) / 380f
            if (t >= 1f) returnStart = 0L else a = 0.94f * (1f - easeOutCubic(t))
        }
        if (a <= 0f) return
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(Color.WHITE, a)
        c.drawRect(topScreen, p)
        c.drawRect(botScreen, p)
    }

    // ================================================================== actions

    private fun select(key: String?) {
        if (key == selectedKey) return
        prevKey = selectedKey
        prevBanner = bannerBmp
        selectedKey = key
        bannerBmp = null; bannerBmpKey = null
        bannerAt = SystemClock.uptimeMillis()
    }

    private fun launch(key: String) {
        val app = apps[key] ?: return
        if (launchKey != null) return
        if (selectedKey != key) select(key)
        val idx = slots.indexOf(key)
        launchKey = key
        launchStart = SystemClock.uptimeMillis()
        host.sfx(Sfx.LAUNCH)
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val r = Rect()
        if (idx >= 0) { slotFrame(idx, tmp); tmp.roundOut(r) } else stage.roundOut(r)
        postDelayed({ host.launchApp(app, r) }, 190)
        postDelayed(launchTimeout, 2500)
        invalidate()
    }

    private fun onSlotTap(i: Int) {
        val key = slots.getOrNull(i)
        if (key == null || apps[key] == null) {
            if (selectedKey != null) { host.sfx(Sfx.BACK); select(null) } else host.sfx(Sfx.NOPE)
            invalidate(); return
        }
        if (oneTap || key == selectedKey) { launch(key); return }
        select(key)
        host.sfx(Sfx.SELECT)
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        ensureVisible(i)
        invalidate()
    }

    private fun setRows(n: Int) {
        val nr = n.coerceIn(MIN_ROWS, MAX_ROWS)
        if (nr == rows) { host.sfx(Sfx.NOPE); return }
        val now = SystemClock.uptimeMillis()
        // remember where visible icons are so they can glide to their new spots
        val firstCol = max(0, floor(scrollPos / cell).toInt())
        val lastCol = ceil((scrollPos + grid.width()) / cell).toInt()
        val anchor = selectedKey?.let { slots.indexOf(it) }?.takeIf { it >= 0 } ?: (firstCol * rows)
        val anchorX: Float
        run { slotFrame(anchor, tmp); anchorX = tmp.left - grid.left }
        for (col in firstCol..lastCol) for (row in 0 until rows) {
            val i = col * rows + row
            val key = slots.getOrNull(i) ?: continue
            slotFrame(i, tmp)
            anims[key] = Anim(RectF(tmp), now, 300L, true)
        }
        rows = nr
        layoutGrid()
        val col = anchor / rows
        scrollPos = (col * cell + gridPadX + inset - anchorX.coerceIn(0f, grid.width() - cell)).coerceIn(0f, maxScroll())
        scrollPos = (round(scrollPos / cell) * cell).coerceIn(0f, maxScroll())
        lastTickCol = round(scrollPos / cell).toInt()
        host.saveRows(rows)
        host.sfx(Sfx.BUTTON)
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        invalidate()
    }

    private fun startDrag() {
        if (mode != M_PRESS) return
        val key = slots.getOrNull(pressSlot) ?: return
        if (apps[key] == null) return
        mode = M_DRAG
        dragKey = key; dragFrom = pressSlot
        dragX = lastX; dragY = lastY
        dragStart = SystemClock.uptimeMillis()
        hoverSlot = pressSlot; hoverZone = Z_NONE
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        host.sfx(Sfx.PICK)
        invalidate()
    }

    private fun updateHover() {
        val oldS = hoverSlot; val oldZ = hoverZone
        hoverZone = when {
            zoneInfo.contains(dragX, dragY) -> Z_INFO
            zoneUninstall.contains(dragX, dragY) -> Z_UNINSTALL
            else -> Z_NONE
        }
        hoverSlot = if (hoverZone == Z_NONE) slotAt(dragX, dragY) else -1
        if ((oldS != hoverSlot && hoverSlot >= 0) || (oldZ != hoverZone && hoverZone != Z_NONE)) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    private fun dragRect(): RectF {
        val sz = frame * 1.14f
        val cy = dragY - cell * 0.4f
        return RectF(dragX - sz / 2, cy - sz / 2, dragX + sz / 2, cy + sz / 2)
    }

    private fun drop() {
        val key = dragKey ?: return
        val app = apps[key]
        val now = SystemClock.uptimeMillis()
        val from = dragRect()
        updateHover()
        when {
            hoverZone == Z_INFO && app != null -> {
                slotFrame(dragFrom, tmp); val r = Rect(); tmp.roundOut(r)
                anims[key] = Anim(from, now, 280L, false)
                host.sfx(Sfx.DROP); host.showAppInfo(app, r)
            }
            hoverZone == Z_UNINSTALL && app != null -> {
                anims[key] = Anim(from, now, 280L, false)
                if (app.isSystem) host.sfx(Sfx.NOPE) else { host.sfx(Sfx.DROP); host.uninstallApp(app) }
            }
            hoverSlot >= 0 && hoverSlot != dragFrom -> {
                while (slots.size <= hoverSlot) slots.add(null)
                val other = slots[hoverSlot]
                if (other != null) {
                    slotFrame(hoverSlot, tmp)
                    anims[other] = Anim(RectF(tmp), now, 260L, true)
                }
                slots[hoverSlot] = key
                slots[dragFrom] = other
                SlotLayout.trim(slots)
                anims[key] = Anim(from, now, 240L, false)
                host.saveLayout(ArrayList(slots))
                host.sfx(Sfx.DROP)
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            }
            else -> {
                anims[key] = Anim(from, now, 280L, false)
                host.sfx(Sfx.DROP)
            }
        }
        dragKey = null; dragFrom = -1; hoverSlot = -1; hoverZone = Z_NONE
        mode = M_NONE
        clampScroll()
        snapTo(scrollPos)
    }

    private fun cancelDrag() {
        if (mode != M_DRAG) return
        val key = dragKey
        if (key != null) anims[key] = Anim(dragRect(), SystemClock.uptimeMillis(), 280L, false)
        dragKey = null; dragFrom = -1; hoverSlot = -1; hoverZone = Z_NONE
        mode = M_NONE
        invalidate()
    }

    private fun buttonAt(x: Float, y: Float): Int {
        for (i in 0 until 7) { tmp.set(appletRects[i]); tmp.inset(-dp(3f), -dp(4f)); if (tmp.contains(x, y)) return i }
        tmp.set(zoomOut); tmp.inset(-dp(2f), -dp(6f)); if (tmp.contains(x, y)) return B_ZOOM_OUT
        tmp.set(zoomIn); tmp.inset(-dp(2f), -dp(6f)); if (tmp.contains(x, y)) return B_ZOOM_IN
        for ((id, r) in arrayOf(B_SELECT to btnSelect, B_HOME to btnHome, B_START to btnStart)) {
            tmp.set(r); tmp.inset(-dp(8f), -dp(9f)); if (tmp.contains(x, y)) return id
        }
        return -1
    }

    private fun onButton(id: Int) {
        when (id) {
            in 0..6 -> { host.sfx(Sfx.BUTTON); host.applet(id) }
            B_SELECT -> { host.sfx(Sfx.BUTTON); host.openSettings() }
            B_HOME -> homePressed()
            B_START -> { val k = selectedKey; if (k != null) launch(k) else host.sfx(Sfx.NOPE) }
            B_ZOOM_OUT -> setRows(rows + 1)
            B_ZOOM_IN -> setRows(rows - 1)
        }
    }

    private fun scrubTo(x: Float) {
        val cw = contentWidth()
        val thumbW = max(dp(30f), track.width() * (grid.width() / cw).coerceAtMost(1f))
        val frac = ((x - track.left - thumbW / 2) / (track.width() - thumbW).coerceAtLeast(1f)).coerceIn(0f, 1f)
        scroller.forceFinished(true)
        scrollPos = frac * maxScroll()
    }

    // ================================================================== touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        if (velocity == null) velocity = VelocityTracker.obtain()
        velocity?.addMovement(e)
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; lastX = x; lastY = y
                val wasFlinging = !scroller.isFinished
                scroller.forceFinished(true)
                pressSlot = -1; pressedButton = -1
                val b = buttonAt(x, y)
                when {
                    b >= 0 -> { mode = M_BUTTON; pressedButton = b; performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                    grid.contains(x, y) -> {
                        mode = M_PRESS
                        pressSlot = if (wasFlinging) -1 else slotAt(x, y)
                        if (pressSlot >= 0) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    RectF(track.left - dp(10f), footer.top, track.right + dp(10f), footer.bottom).contains(x, y) -> {
                        mode = M_SCRUB; scrubTo(x)
                    }
                    topScreen.contains(x, y) || stage.contains(x, y) -> mode = M_TOP
                    else -> mode = M_NONE
                }
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                if (mode == M_PRESS) { pressSlot = -1 }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - downX; val dy = y - downY
                when (mode) {
                    M_PRESS -> {
                        if (abs(dx) > slop && abs(dx) > abs(dy)) {
                            removeCallbacks(longPress); mode = M_SCROLL; pressSlot = -1
                            scrollPos = (scrollPos - (x - lastX)).coerceIn(0f, maxScroll())
                        } else if (dy > dp(56f) && dy > abs(dx) * 2f) {
                            removeCallbacks(longPress); mode = M_NONE; pressSlot = -1
                            host.expandNotifications()
                        } else if (abs(dy) > slop) {
                            removeCallbacks(longPress); pressSlot = -1
                        }
                    }
                    M_SCROLL -> scrollPos = (scrollPos - (x - lastX)).coerceIn(0f, maxScroll())
                    M_DRAG -> { dragX = x; dragY = y }
                    M_SCRUB -> scrubTo(x)
                    M_BUTTON -> if (buttonAt(x, y) != pressedButton) pressedButton = -1
                    M_TOP -> if (dy > dp(48f) && dy > abs(dx)) { mode = M_NONE; host.expandNotifications() }
                }
                lastX = x; lastY = y
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                when (mode) {
                    M_PRESS -> if (pressSlot >= 0) onSlotTap(pressSlot) else snapTo(scrollPos)
                    M_SCROLL -> {
                        velocity?.computeCurrentVelocity(1000)
                        val vx = velocity?.xVelocity ?: 0f
                        scroller.forceFinished(true)
                        scroller.fling(scrollPos.toInt(), 0, (-vx).toInt(), 0, 0, maxScroll().toInt(), 0, 0)
                        val fx = scroller.finalX.toFloat()
                        scroller.forceFinished(true)
                        snapTo(fx)
                    }
                    M_DRAG -> drop()
                    M_SCRUB -> snapTo(scrollPos)
                    M_BUTTON -> { val b = pressedButton; pressedButton = -1; if (b >= 0) onButton(b) }
                    M_TOP -> if (abs(x - downX) < slop * 2 && abs(y - downY) < slop * 2) {
                        val k = selectedKey
                        if (k != null) launch(k) else { host.sfx(Sfx.BUTTON); host.applet(APPLET_CLOCK) }
                    }
                    M_PINCH -> snapTo(scrollPos)
                }
                mode = M_NONE; pressSlot = -1; pressedButton = -1
                velocity?.recycle(); velocity = null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (mode == M_DRAG) cancelDrag()
                mode = M_NONE; pressSlot = -1; pressedButton = -1
                velocity?.recycle(); velocity = null
                snapTo(scrollPos)
                invalidate()
            }
        }
        return true
    }
}
