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
class HomeView(context: Context, private val host: Host) : ConsoleView(context) {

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
        /** Pick a picture for [app]'s icon, or put the normal one back if it already has one. */
        fun changeIcon(app: AppEntry)
        fun hasCustomIcon(app: AppEntry): Boolean
        // control center
        fun ccState(): CcState?
        /** Returns false if it sent you to a system screen (the panel then closes). */
        fun ccTap(id: Int): Boolean
        fun ccSlide(id: Int, v: Float)
        fun media(): MediaInfo?
        fun mediaAllowed(): Boolean
        fun mediaAction(id: Int)
        /** Swap to the Plaza launcher. */
        fun switchMode() {}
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
        const val APPLET_NOTES = 8
        const val APPLET_MUSIC = 9
        /** Strip order: brightness, the stickers (Notes first), notifications. */
        private val STRIP_MIDDLE = intArrayOf(APPLET_NOTES, APPLET_MUSIC, 1, 2, 3, 4, 5)
        private val STRIP_ALL = intArrayOf(0, APPLET_NOTES, APPLET_MUSIC, 1, 2, 3, 4, 5, 6)

        const val NET_NONE = ConsoleView.NET_NONE
        const val NET_WIFI = ConsoleView.NET_WIFI
        const val NET_CELL = ConsoleView.NET_CELL

        private val APPLET_GLYPH = intArrayOf(
            Glyphs.SUN, Glyphs.PHONE, Glyphs.MESSAGE, Glyphs.CONTACTS, Glyphs.GLOBE, Glyphs.CAMERA, Glyphs.BELL
        )

        private const val B_ZOOM_OUT = 103
        private const val B_ZOOM_IN = 104
        private const val B_OPEN = 105
        private const val B_APPS = 106
        private const val M_DRAWER = 8
        private const val M_CC = 30
        private const val M_CC_SLIDE = 31
        private const val M_CC_TOP = 32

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
        private const val Z_ICON = 3

    }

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
    private var oneTap = false
    var rows = 4
        private set

    // ------------------------------------------------------------------ geometry
    private val plate = RectF()
    private val strip = RectF(); private val grid = RectF(); private val footer = RectF()
    private val appletRects = Array(10) { RectF() }
    private val zoomOut = RectF(); private val zoomIn = RectF(); private val track = RectF()
    private val pillR = RectF(); private val openR = RectF(); private val appsR = RectF()

    // ---- A-Z app list ("Apps")
    private var drawerOpen = false
    private var drawerAt = 0L
    private var drawerScroll = 0f
    private val drawerScroller = OverScroller(context)
    private var drawerApps: List<AppEntry> = emptyList()
    private var drawerPress = -1
    private val drawerRowH get() = dp(54f)
    private val zoneInfo = RectF(); private val zoneUninstall = RectF(); private val zoneIcon = RectF()
    private var dragHasCustom = false

    private var cell = 1f
    private var inset = 0f
    private var frame = 1f
    private var gridPadX = 0f
    private var gridPadY = 0f
    private var shadowMargin = 0f
    private var artInset = 0f

    // ------------------------------------------------------------------ cached bitmaps
    private var frameBmp: Bitmap? = null
    private var emptyBmp: Bitmap? = null
    private var glossBmp: Bitmap? = null
    private var bigFrameBmp: Bitmap? = null
    private var bigGlossBmp: Bitmap? = null
    private var bigSize = 0

    // ------------------------------------------------------------------ paints

    // ------------------------------------------------------------------ motion state
    private val scroller = OverScroller(context)
    private var scrollPos = 0f
    /** True while a fling started by the user is running (only those make tick sounds). */
    private var userFling = false
    private var lastTickCol = 0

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
        if (runningNow && launchKey != null) { launchKey = null; returnStart = SystemClock.uptimeMillis(); invalidate() }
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
        this.oneTap = oneTap
        val nr = rows.coerceIn(MIN_ROWS, MAX_ROWS)
        val rowsChanged = nr != this.rows
        this.rows = nr
        val changed = applyTheme(shell, theme, systemDark, tilt)
        if (rowsChanged && !changed && width > 0) layoutAll()
        invalidate()
    }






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
        if (ccOpen) { openCc(false); return }
        if (drawerOpen) { openDrawer(false); return }
        if (selectedKey != null || scrollPos > 1f) host.sfx(Sfx.BACK)
        select(null)
        snapTo(0f)
        invalidate()
    }

    fun handleBack(): Boolean {
        if (mode == M_DRAG) { cancelDrag(); return true }
        if (ccOpen) { openCc(false); return true }
        if (drawerOpen) { openDrawer(false); return true }
        if (selectedKey != null) { host.sfx(Sfx.BACK); select(null); invalidate(); return true }
        return false
    }

    // debug hooks used by the screenshot test
    fun debugSelect(key: String?) { select(key); bannerAt = -100000L }
    fun debugSettle() { bannerAt = -100000L }
    fun debugDrawer() { openDrawer(true); drawerAt = -100000L }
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


    override fun layoutContent() {
        strip.set(botScreen.left, botScreen.top, botScreen.right, botScreen.top + dp(44f))
        footer.set(botScreen.left, botScreen.bottom - dp(50f), botScreen.right, botScreen.bottom)
        grid.set(botScreen.left, strip.bottom, botScreen.right, footer.top)

        val b = dp(32f); val cy = strip.centerY() - dp(1.5f)
        appletRects[0].set(strip.left + dp(8f), cy - b / 2, strip.left + dp(8f) + b, cy + b / 2)
        appletRects[6].set(strip.right - dp(8f) - b, cy - b / 2, strip.right - dp(8f), cy + b / 2)
        val midL = appletRects[0].right + dp(20f); val midR = appletRects[6].left - dp(20f)
        val n = STRIP_MIDDLE.size
        val gap = ((midR - midL - n * b) / (n - 1f)).coerceIn(dp(1f), dp(14f))
        val total = n * b + (n - 1) * gap
        val sx = (midL + midR) / 2f - total / 2f
        for (i in 0 until n) {
            val l = sx + i * (b + gap)
            appletRects[STRIP_MIDDLE[i]].set(l, cy - b / 2, l + b, cy + b / 2)
        }

        val zw = dp(32f); val zh = dp(28f); val fy = footer.centerY()
        zoomOut.set(footer.left + dp(10f), fy - zh / 2, footer.left + dp(10f) + zw, fy + zh / 2)
        zoomIn.set(zoomOut.right + dp(6f), fy - zh / 2, zoomOut.right + dp(6f) + zw, fy + zh / 2)
        track.setEmpty()
        val ph = dp(34f)
        pillR.set(zoomIn.right + dp(14f), fy - ph / 2, footer.right - dp(10f), fy + ph / 2)
        openR.set(pillR.left, pillR.top, pillR.left + pillR.width() * 0.62f, pillR.bottom)
        appsR.set(openR.right, pillR.top, pillR.right, pillR.bottom)

        layoutZones()
        layoutGrid()
        layoutCc()
        buildAppletIcons((b + dp(8f)).toInt())
        bigSize = 0
    }

    private fun layoutZones() {
        val m = dp(12f); val g = dp(10f)
        val top = stage.top + m; val bot = stage.bottom - m
        val zw = (stage.width() - 2 * m - 2 * g) / 3f
        zoneInfo.set(stage.left + m, top, stage.left + m + zw, bot)
        zoneIcon.set(zoneInfo.right + g, top, zoneInfo.right + g + zw, bot)
        zoneUninstall.set(zoneIcon.right + g, top, stage.right - m, bot)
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



    private fun buildCellBitmaps() {
        shadowMargin = dp(6f)
        artInset = frame * 0.1f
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
        val fr = f * 0.11f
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
        val fr = (f - 2 * e) * 0.11f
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
        val rad = s * IconRenderer.CORNER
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
        userFling = false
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

    override fun step(now: Long) {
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
            if (mode == M_SCROLL || mode == M_SCRUB || (userFling && !scroller.isFinished)) host.sfx(Sfx.TICK)
        }
    }

    override fun isBusy(now: Long) = mode == M_DRAG || mode == M_SCROLL || mode == M_SCRUB || mode == M_PINCH || mode == M_DRAWER ||
            now - drawerAt < 260 || !drawerScroller.isFinished ||
            !scroller.isFinished || anims.isNotEmpty() || launchKey != null || returnStart != 0L ||
            now - bannerAt < 2200 || sparks.isNotEmpty()

    override fun isAmbient() = selectedKey != null

    override fun bottomThemeArea(): RectF = grid
    override fun bottomScroll(): Float { val ms = maxScroll(); return if (ms > 0f) scrollPos / ms else 0f }

    override fun drawOverlay(c: Canvas, now: Long) {
        drawPenCursor(c)
        drawFloating(c, now)
        drawFlash(c, now)
    }

    // ---------------------------------------------------------------- shell parts





    // ---------------------------------------------------------------- top screen

    override fun drawTopContent(c: Canvas, now: Long) {
        val k = ccK(now)
        if (k < 1f) {
            if (k > 0f) {
                val sc = c.saveLayerAlpha(stage, ((1f - k) * 255).toInt())
                drawTopNormal(c, now); c.restoreToCount(sc)
            } else drawTopNormal(c, now)
        }
        if (k > 0f) drawCcTop(c, now, k)
    }

    private fun drawTopNormal(c: Canvas, now: Long) {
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
    }

    private fun bannerSize(): Float {
        val plateH = dp(48f)
        val area = stage.height() - plateH - dp(18f)
        return min(area * 0.78f, dp(156f))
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
    private val slabM = android.graphics.Matrix()
    private val slabPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun drawBigIcon(c: Canvas, s: Float, art: Bitmap?, angleY: Float, angleX: Float, alpha: Float, shineU: Float) {
        // solid edge: stack the frame's outline behind the face so it has thickness
        val thick = s * 0.12f * (0.4f + depthNow)
        val fb0 = bigFrameBmp
        val ryy = Math.toRadians(angleY.toDouble()); val rxx = Math.toRadians(angleX.toDouble())
        if (fb0 != null && thick > 1f && kotlin.math.cos(ryy) * kotlin.math.cos(rxx) > 0.05) {
            slabPaint.colorFilter = android.graphics.PorterDuffColorFilter(Style.mix(pal.frameBot, Color.BLACK, 0.32f), android.graphics.PorterDuff.Mode.SRC_IN)
            slabPaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
            val n = 7
            for (i in n downTo 1) {
                cam.save(); cam.rotateY(angleY); cam.rotateX(angleX); cam.translate(0f, 0f, thick * i / n); cam.getMatrix(slabM); cam.restore()
                c.save(); c.concat(slabM); c.drawBitmap(fb0, -fb0.width / 2f, -fb0.height / 2f, slabPaint); c.restore()
            }
        }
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
            // a highlight that slides across as you tilt
            if (depthNow > 0.01f) {
                val rad = tmp.width() * IconRenderer.CORNER
                clipPath.reset(); clipPath.addRoundRect(tmp, rad, rad, android.graphics.Path.Direction.CW)
                c.save(); c.clipPath(clipPath)
                val hx = -tiltX * s * 0.45f; val hy = -tiltY * s * 0.45f - s * 0.18f
                p.style = Paint.Style.FILL; p.color = Color.BLACK
                p.shader = RadialGradient(hx, hy, s * 0.55f, Style.alpha(Color.WHITE, 0.28f * alpha * (0.5f + depthNow)), 0x00FFFFFF, Shader.TileMode.CLAMP)
                c.drawRect(tmp, p); p.shader = null
                c.restore()
            }
            if (shineU in 0f..1f) {
                val rad = tmp.width() * IconRenderer.CORNER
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
            val rad = tmp.width() * IconRenderer.CORNER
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
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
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
        // the icon floats in front of the screen: it moves against the box behind it
        val dz = 0.35f + depthNow
        val cx = stage.centerX() + tiltX * dp(20f) * dz
        val cy = restY - fall * dropH + bob + tiltY * dp(12f) * dz
        val spin = 360f * (1f - easeOutCubic((age / 0.8f).coerceIn(0f, 1f)))
        val sway = sin(sec * 2f * PI.toFloat() / 4.6f) * 13f * settle
        val angleY = spin + sway + tiltX * (16f + 18f * depthNow)
        val angleX = (-tiltY * (9f + 10f * depthNow) + sin(sec * 2f * PI.toFloat() / 6.1f) * 4f) * settle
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
        drawFloorShadow(c, stage.centerX() - tiltX * dp(14f) * depthNow, floorY - bob * 0.3f, s * 0.42f * hfac * (1f - bob / dp(30f)), alpha * hfac)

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


    private fun drawZones(c: Canvas) {
        val app = dragKey?.let { apps[it] }
        drawZone(c, zoneInfo, Glyphs.INFO, "App info", hoverZone == Z_INFO, true)
        drawZone(c, zoneIcon, if (dragHasCustom) Glyphs.BACK else Glyphs.PALETTE, if (dragHasCustom) "Reset icon" else "Change icon", hoverZone == Z_ICON, true)
        drawZone(c, zoneUninstall, Glyphs.TRASH, if (app?.isSystem == true) "Can't uninstall" else "Uninstall",
            hoverZone == Z_UNINSTALL, app?.isSystem != true)
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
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
        Glyphs.draw(c, glyph, r.centerX(), r.centerY() - dp(10f), dp(34f), ink, if (hot) pal.accent else pal.topA)
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold; tp.textSize = dp(13f); tp.color = ink
        while (tp.measureText(label) > r.width() - dp(8f) && tp.textSize > dp(9f)) tp.textSize -= dp(0.5f)
        c.drawText(label, r.centerX(), r.centerY() + dp(26f), tp)
    }


    // ---------------------------------------------------------------- bottom screen

    override fun drawBottomContent(c: Canvas, now: Long) {
        drawGrid(c, now)
        drawDrawer(c, now)
        drawStrip(c)
        drawCc(c, now)
        drawFooter(c)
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
        val rad = frame * 0.11f + e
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
        val rad = frame * 0.11f + e
        p.shader = null
        p.style = Paint.Style.FILL; p.color = Style.alpha(pal.accent, if (occupied) 0.12f else 0.22f)
        c.drawRoundRect(tmp2, rad, rad, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.4f); p.color = pal.accent
        p.pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
        c.drawRoundRect(tmp2, rad, rad, p)
        p.pathEffect = null; p.style = Paint.Style.FILL
    }

    // Sticker icons in the middle of the strip; brightness and notifications sit on side panels
    private val STICKER = arrayOf(Stickers.Kind.NOTES, Stickers.Kind.MUSIC, Stickers.Kind.PHONE, Stickers.Kind.MESSAGES, Stickers.Kind.CONTACTS, Stickers.Kind.BROWSER, Stickers.Kind.CAMERA)
    private val stickerBmps = arrayOfNulls<Bitmap>(7)
    private var stickerPx = 0
    private val panelL = RectF(); private val panelR = RectF()
    private val panelPath = android.graphics.Path()

    private fun buildAppletIcons(px: Int) {
        if (px <= 0 || px == stickerPx) return
        stickerPx = px
        for (i in STICKER.indices) { stickerBmps[i]?.recycle(); stickerBmps[i] = Stickers.render(STICKER[i], px) }
    }

    private fun drawPanel(c: Canvas, r: RectF, left: Boolean) {
        val rad = r.height() * 0.62f
        val radii = if (left) floatArrayOf(0f, 0f, 0f, 0f, rad, rad, 0f, 0f) else floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, rad, rad)
        panelPath.reset(); panelPath.addRoundRect(r, radii, android.graphics.Path.Direction.CW)
        p.style = Paint.Style.FILL; p.shader = null
        p.color = if (pal.dark) 0x50000000 else 0x1F203040
        c.save(); c.translate(0f, dp(2f)); c.drawPath(panelPath, p); c.restore()
        p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.bottom, pal.btnTop, pal.btnBot, Shader.TileMode.CLAMP)
        c.drawPath(panelPath, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = pal.btnEdge
        c.drawPath(panelPath, p); p.style = Paint.Style.FILL
    }

    private fun drawStrip(c: Canvas) {
        p.style = Paint.Style.FILL
        p.color = Color.BLACK; p.shader = LinearGradient(0f, strip.top, 0f, strip.bottom, pal.stripTop, pal.stripBot, Shader.TileMode.CLAMP)
        c.drawRect(strip, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(strip.left, strip.bottom - dp(1f), strip.right, strip.bottom, p)
        p.color = if (pal.dark) 0x30000000 else 0x14000000
        c.drawRect(strip.left, strip.bottom, strip.right, strip.bottom + dp(3f), p)

        // side panels with their plain glyphs
        panelL.set(strip.left - dp(2f), strip.top, appletRects[0].right + dp(12f), strip.bottom - dp(4f))
        panelR.set(appletRects[6].left - dp(12f), strip.top, strip.right + dp(2f), strip.bottom - dp(4f))
        drawPanel(c, panelL, true); drawPanel(c, panelR, false)
        val ink = Style.mix(pal.accent, pal.glyph, 0.35f)
        for ((i, r) in listOf(0 to panelL, 6 to panelR)) {
            val pressed = pressedButton == i
            val cx = if (i == 0) appletRects[0].centerX() else appletRects[6].centerX()
            Glyphs.draw(c, APPLET_GLYPH[i], cx, r.centerY() + if (pressed) dp(1f) else 0f, dp(21f), if (pressed) pal.accent else ink, pal.btnBot)
            if (i == 6 && notifCount > 0) {
                val bx = cx + dp(9f); val by = r.centerY() - dp(8f)
                p.color = 0xFFFF4A3D.toInt(); c.drawCircle(bx, by, dp(7f), p)
                tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold; tp.textSize = dp(9.5f); tp.color = Color.WHITE
                c.drawText(if (notifCount > 9) "9+" else notifCount.toString(), bx, by + dp(3.7f), tp)
            }
        }
        // stickers
        for ((si, i) in STRIP_MIDDLE.withIndex()) {
            val bmp = stickerBmps[si] ?: continue
            val r = appletRects[i]
            val grow = dp(4f)
            tmp.set(r.left - grow, r.top - grow, r.right + grow, r.bottom + grow)
            c.save()
            if (pressedButton == i) c.scale(0.88f, 0.88f, tmp.centerX(), tmp.centerY())
            c.drawBitmap(bmp, null, tmp, bmpPaint)
            c.restore()
        }
    }

    private fun drawFooter(c: Canvas) {
        p.style = Paint.Style.FILL
        p.color = Color.BLACK; p.shader = LinearGradient(0f, footer.top, 0f, footer.bottom, pal.stripBot, pal.stripTop, Shader.TileMode.CLAMP)
        c.drawRect(footer, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(footer.left, footer.top, footer.right, footer.top + dp(1f), p)
        drawPanelButton(c, zoomOut, pressedButton == B_ZOOM_OUT, Glyphs.MINUS, rows < MAX_ROWS)
        drawPanelButton(c, zoomIn, pressedButton == B_ZOOM_IN, Glyphs.PLUS, rows > MIN_ROWS)

        // Open | Apps
        val pr = pillR.height() / 2
        p.color = if (pal.dark) 0x40000000 else 0x1A000000
        c.drawRoundRect(pillR.left, pillR.top + dp(1.5f), pillR.right, pillR.bottom + dp(1.5f), pr, pr, p)
        p.color = pal.btnEdge; c.drawRoundRect(pillR, pr, pr, p)
        tmp.set(pillR); tmp.inset(dp(1f), dp(1f))
        p.color = Color.BLACK; p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, pal.btnTop, pal.btnBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, pr - dp(1f), pr - dp(1f), p); p.shader = null
        fun half(r: RectF, pressed: Boolean, on: Boolean, leftSide: Boolean) {
            if (!pressed && !on) return
            c.save(); c.clipRect(r)
            p.color = Color.BLACK
            p.shader = if (on) LinearGradient(0f, r.top, 0f, r.bottom, Style.mix(pal.accent, Color.WHITE, 0.3f), pal.accent, Shader.TileMode.CLAMP)
            else LinearGradient(0f, r.top, 0f, r.bottom, pal.btnBot, pal.btnTop, Shader.TileMode.CLAMP)
            c.drawRoundRect(tmp, pr - dp(1f), pr - dp(1f), p); p.shader = null
            c.restore()
        }
        val canOpen = selectedKey != null
        half(openR, pressedButton == B_OPEN, false, true)
        half(appsR, pressedButton == B_APPS, drawerOpen, false)
        p.color = pal.btnEdge; c.drawRect(openR.right - dp(0.5f), pillR.top + dp(6f), openR.right + dp(0.5f), pillR.bottom - dp(6f), p)
        tp.reset(); tp.textAlign = Paint.Align.CENTER; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(16f)
        tp.color = if (canOpen) pal.text else Style.alpha(pal.text, 0.35f)
        c.drawText("Open", openR.centerX(), openR.centerY() + dp(5.5f) + if (pressedButton == B_OPEN) dp(1f) else 0f, tp)
        tp.color = if (drawerOpen) Color.WHITE else pal.text
        c.drawText("Apps", appsR.centerX(), appsR.centerY() + dp(5.5f) + if (pressedButton == B_APPS) dp(1f) else 0f, tp)
    }

    // ---------------------------------------------------------------- A-Z app list

    private fun drawerRect(out: RectF) { out.set(grid.left, grid.top, grid.right, grid.bottom) }
    private fun drawerMax(): Float { drawerRect(tmp2); return max(0f, drawerApps.size * drawerRowH + dp(44f) - tmp2.height()) }

    private fun openDrawer(open: Boolean) {
        if (open == drawerOpen) return
        drawerOpen = open
        drawerAt = SystemClock.uptimeMillis()
        if (open) {
            drawerApps = apps.values.sortedBy { it.label.lowercase() }
            val sel = selectedKey?.let { k -> drawerApps.indexOfFirst { it.key == k } } ?: -1
            drawerScroll = if (sel >= 0) (sel * drawerRowH - dp(60f)).coerceIn(0f, drawerMax()) else 0f
            host.sfx(Sfx.SELECT)
        } else host.sfx(Sfx.BACK)
        invalidate()
    }

    private fun drawDrawer(c: Canvas, now: Long) {
        if (!drawerOpen && drawerAt == 0L) return
        val t = ((now - drawerAt) / 220f).coerceIn(0f, 1f)
        val k = if (drawerOpen) easeOutCubic(t) else 1f - easeOutCubic(t)
        if (k <= 0f) return
        if (drawerScroller.computeScrollOffset()) drawerScroll = drawerScroller.currY.toFloat().coerceIn(0f, drawerMax())
        val r = RectF(); drawerRect(r)
        c.save(); c.clipRect(r)
        c.translate(0f, (1f - k) * r.height())
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, pal.botA, pal.botB, Shader.TileMode.CLAMP)
        c.drawRect(r, p); p.shader = null
        // header
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(12f); tp.letterSpacing = 0.1f
        tp.color = pal.subtext
        val hy = r.top - drawerScroll
        c.drawText("ALL APPS  ·  ${drawerApps.size}", r.left + dp(16f), hy + dp(28f), tp)
        tp.letterSpacing = 0f
        val rowH = drawerRowH
        val first = max(0, ((drawerScroll - dp(44f)) / rowH).toInt())
        val last = min(drawerApps.size - 1, ((drawerScroll + r.height()) / rowH).toInt() + 1)
        var prevLetter = if (first > 0) drawerApps[first - 1].label.firstOrNull()?.uppercaseChar() else null
        for (i in first..last) {
            val a = drawerApps[i]
            val top = hy + dp(44f) + i * rowH
            val row = RectF(r.left + dp(10f), top + dp(3f), r.right - dp(10f), top + rowH - dp(3f))
            val sel = a.key == selectedKey
            val pressed = i == drawerPress
            p.color = if (sel) Style.alpha(pal.accent, 0.18f) else if (pressed) Style.alpha(pal.glyph, 0.12f) else Style.alpha(pal.frameTop, 0.7f)
            c.drawRoundRect(row, dp(12f), dp(12f), p)
            if (sel) {
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f); p.color = pal.accent
                c.drawRoundRect(row, dp(12f), dp(12f), p); p.style = Paint.Style.FILL
            }
            val ic = rowH - dp(16f)
            c.drawBitmap(a.icon, null, RectF(row.left + dp(8f), row.centerY() - ic / 2, row.left + dp(8f) + ic, row.centerY() + ic / 2), bmpPaint)
            tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(15f); tp.color = pal.text
            val lx = row.left + dp(18f) + ic
            c.drawText(TextUtils.ellipsize(a.label, tp, row.right - lx - dp(36f), TextUtils.TruncateAt.END).toString(), lx, row.centerY() + dp(5.5f), tp)
            val letter = a.label.firstOrNull()?.uppercaseChar()
            if (letter != null && letter != prevLetter) {
                tp.textAlign = Paint.Align.RIGHT; tp.textSize = dp(13f); tp.color = Style.alpha(pal.accent, 0.8f)
                c.drawText(letter.toString(), row.right - dp(12f), row.centerY() + dp(5f), tp)
            }
            prevLetter = letter
        }
        c.restore()
    }

    private fun drawerIndexAt(x: Float, y: Float): Int {
        val r = RectF(); drawerRect(r)
        if (!r.contains(x, y)) return -1
        val i = ((y - r.top + drawerScroll - dp(44f)) / drawerRowH).toInt()
        return if (y - r.top + drawerScroll < dp(44f) || i !in drawerApps.indices) -1 else i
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
        dragHasCustom = apps[key]?.let { host.hasCustomIcon(it) } ?: false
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
            zoneIcon.contains(dragX, dragY) -> Z_ICON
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
            hoverZone == Z_ICON && app != null -> {
                anims[key] = Anim(from, now, 280L, false)
                host.sfx(Sfx.DROP); host.changeIcon(app)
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
        if (!ccOpen) for (i in STRIP_ALL) { tmp.set(appletRects[i]); tmp.inset(-dp(3f), -dp(4f)); if (tmp.contains(x, y)) return i }
        tmp.set(zoomOut); tmp.inset(-dp(2f), -dp(6f)); if (tmp.contains(x, y)) return B_ZOOM_OUT
        tmp.set(zoomIn); tmp.inset(-dp(2f), -dp(6f)); if (tmp.contains(x, y)) return B_ZOOM_IN
        tmp.set(openR); tmp.inset(0f, -dp(6f)); if (tmp.contains(x, y)) return B_OPEN
        tmp.set(appsR); tmp.inset(0f, -dp(6f)); if (tmp.contains(x, y)) return B_APPS
        return shellButtonAt(x, y)
    }

    private fun onButton(id: Int) {
        if (ccOpen) openCc(false)
        when (id) {
            APPLET_QS -> openCc(true)
            in 1..6, APPLET_NOTES, APPLET_MUSIC -> { host.sfx(Sfx.BUTTON); host.applet(id) }
            B_SELECT -> { host.sfx(Sfx.BUTTON); host.openSettings() }
            B_HOME -> homePressed()
            B_SWITCH -> { host.sfx(Sfx.BUTTON); host.switchMode() }
            B_START -> { val k = selectedKey; if (k != null) launch(k) else host.sfx(Sfx.NOPE) }
            B_OPEN -> { val k = selectedKey; if (k != null) launch(k) else host.sfx(Sfx.NOPE) }
            B_APPS -> openDrawer(!drawerOpen)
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

    // ================================================================== S Pen

    private fun isPen(e: MotionEvent): Boolean {
        val t = e.getToolType(0)
        return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER
    }
    private fun penButton(e: MotionEvent) = (e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0

    private var penHover = false
    // pen button "click" while hovering: press + release without touching the screen
    private var penBtnDown = false
    private var penBtnAt = 0L
    private var penBtnTouched = false
    private var penX = 0f; private var penY = 0f
    private var penHoverKey: String? = null

    private fun penButtonChanged(down: Boolean, x: Float, y: Float) {
        if (down == penBtnDown) return
        penBtnDown = down
        val now = SystemClock.uptimeMillis()
        if (down) { penBtnAt = now; penBtnTouched = false; return }
        if (penBtnTouched || now - penBtnAt > 900 || mode != M_NONE || launchKey != null) return
        penClick(x, y)
    }

    /** Pen button clicked while hovering: open what's under the pen, or Notes if nothing is. */
    private fun penClick(x: Float, y: Float) {
        if (ccOpen) return
        val b = buttonAt(x, y)
        if (b >= 0) { onButton(b); return }
        val key = when {
            drawerOpen && grid.contains(x, y) -> drawerIndexAt(x, y).let { if (it >= 0) drawerApps.getOrNull(it)?.key else null }
            !drawerOpen && grid.contains(x, y) -> slotAt(x, y).let { if (it >= 0) slots.getOrNull(it) else null }
            else -> null
        }
        if (key != null && apps[key] != null) { if (drawerOpen) openDrawer(false); launch(key); return }
        host.sfx(Sfx.BUTTON); host.applet(APPLET_NOTES)
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (isPen(e)) when (e.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> { penButtonChanged(true, e.x, e.y); return true }
            MotionEvent.ACTION_BUTTON_RELEASE -> { penButtonChanged(false, e.x, e.y); return true }
        }
        return super.onGenericMotionEvent(e)
    }

    /** Hovering the pen over an icon selects it, like pointing at it with the stylus. */
    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (!isPen(e)) return super.onHoverEvent(e)
        if (e.actionMasked != MotionEvent.ACTION_HOVER_EXIT) penButtonChanged(penButton(e), e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                penHover = true; penX = e.x; penY = e.y
                if (mode == M_NONE && launchKey == null && !ccOpen) {
                    val key = when {
                        drawerOpen && grid.contains(e.x, e.y) -> drawerIndexAt(e.x, e.y).let { if (it >= 0) drawerApps.getOrNull(it)?.key else null }
                        !drawerOpen && grid.contains(e.x, e.y) -> slotAt(e.x, e.y).let { if (it >= 0) slots.getOrNull(it) else null }
                        else -> null
                    }
                    if (key != null && apps[key] != null && key != penHoverKey) {
                        penHoverKey = key
                        if (key != selectedKey) { select(key); host.sfx(Sfx.TICK) }
                    }
                    if (key == null) penHoverKey = null
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> { penHover = false; penHoverKey = null; penBtnDown = false }
        }
        invalidate()
        return true
    }

    private fun drawPenCursor(c: Canvas) {
        if (!penHover || mode != M_NONE) return
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(pal.accent, 0.22f); c.drawCircle(penX, penY, dp(11f), p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f); p.color = pal.accent
        c.drawCircle(penX, penY, dp(11f), p)
        p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawCircle(penX, penY, dp(2.5f), p)
        p.color = pal.accent; c.drawCircle(penX, penY, dp(1.5f), p)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        if (velocity == null) velocity = VelocityTracker.obtain()
        velocity?.addMovement(e)
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (isPen(e)) penBtnTouched = true
                downX = x; downY = y; lastX = x; lastY = y
                val wasFlinging = !scroller.isFinished
                scroller.forceFinished(true)
                pressSlot = -1; pressedButton = -1
                val b = buttonAt(x, y)
                when {
                    b >= 0 -> { mode = M_BUTTON; pressedButton = b; performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                    ccOpen && ccR.contains(x, y) -> ccDown(x, y)
                    ccOpen && topScreen.contains(x, y) -> { mode = M_CC_TOP; mediaPress = mediaHit(x, y) }
                    drawerOpen && grid.contains(x, y) -> {
                        mode = M_DRAWER
                        drawerScroller.forceFinished(true)
                        drawerPress = drawerIndexAt(x, y)
                    }
                    grid.contains(x, y) -> {
                        mode = M_PRESS
                        pressSlot = if (wasFlinging) -1 else slotAt(x, y)
                        if (pressSlot >= 0) {
                            // S Pen button held: pick the icon up at once (move it, or drop it on Info / Change icon / Uninstall)
                            if (isPen(e) && penButton(e)) startDrag()
                            else postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                        }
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
                    M_CC -> {
                        if (abs(y - downY) > slop || abs(x - downX) > slop) ccPress = -1
                        if (dy > dp(70f) && dy > abs(dx) * 1.5f) { mode = M_NONE; openCc(false) }
                    }
                    M_CC_SLIDE -> ccSlideTo(x)
                    M_CC_TOP -> if (mediaHit(x, y) != mediaPress) mediaPress = -1
                    M_SCRUB -> scrubTo(x)
                    M_DRAWER -> {
                        if (abs(y - downY) > slop) drawerPress = -1
                        if (drawerPress < 0) drawerScroll = (drawerScroll - (y - lastY)).coerceIn(0f, drawerMax())
                    }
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
                        userFling = true
                    }
                    M_DRAG -> drop()
                    M_CC -> ccUp(x, y)
                    M_CC_SLIDE -> { ccSlideTo(x); ccSliding = -1; refreshCc(force = true) }
                    M_CC_TOP -> {
                        val i = mediaPress; mediaPress = -1
                        if (i >= 0) { host.sfx(Sfx.BUTTON); performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); host.mediaAction(i); postDelayed({ refreshCc(true) }, 350) }
                        else if (!ccMediaAllowed && mediaCard.contains(x, y)) host.ccTap(Controls.ALLOW_NOTIF)
                        else if (ccMedia != null && mediaCard.contains(x, y)) { host.sfx(Sfx.BUTTON); openCc(false); host.applet(APPLET_MUSIC) }
                    }
                    M_SCRUB -> snapTo(scrollPos)
                    M_DRAWER -> {
                        val i = drawerPress
                        if (i >= 0 && drawerIndexAt(x, y) == i) {
                            val a = drawerApps[i]
                            if (oneTap || a.key == selectedKey) launch(a.key)
                            else { select(a.key); host.sfx(Sfx.SELECT); performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                        } else if (abs(y - downY) > slop) {
                            velocity?.computeCurrentVelocity(1000)
                            drawerScroller.fling(0, drawerScroll.toInt(), 0, (-(velocity?.yVelocity ?: 0f)).toInt(), 0, 0, 0, drawerMax().toInt())
                        }
                        drawerPress = -1
                    }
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

    // ================================================================== control center

    private var ccOpen = false
    private var ccAt = 0L
    private var cc: CcState? = null
    private var ccMedia: MediaInfo? = null
    private var ccMediaAllowed = true
    private var ccPolled = 0L
    private val ccR = RectF()
    private class CcItem(val id: Int, val r: RectF, val kind: Int)
    private val ccItems = ArrayList<CcItem>()
    private var ccPress = -1
    private var ccSliding = -1
    private var ccSlideVal = 0f
    private val mediaBtn = arrayOf(RectF(), RectF(), RectF())
    private var mediaPress = -1
    private val mediaCard = RectF()

    private val K_TILE = 0; private val K_SLIDER = 1; private val K_BTN = 2; private val K_CHIP = 3

    fun debugCc(open: Boolean) { ccOpen = open; ccAt = -100000L; refreshCc(true) }

    private fun ccK(now: Long): Float {
        if (!ccOpen && ccAt == 0L) return 0f
        val t = ((now - ccAt) / 240f).coerceIn(0f, 1f)
        return if (ccOpen) easeOutCubic(t) else 1f - easeOutCubic(t)
    }

    private fun openCc(open: Boolean) {
        if (open == ccOpen) return
        if (open && drawerOpen) { drawerOpen = false; drawerAt = 0L }
        ccOpen = open
        ccAt = SystemClock.uptimeMillis()
        if (open) refreshCc(true)
        host.sfx(if (open) Sfx.SELECT else Sfx.BACK)
        invalidate()
    }

    private fun refreshCc(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - ccPolled < 700) return
        ccPolled = now
        cc = runCatching { host.ccState() }.getOrNull()
        ccMedia = runCatching { host.media() }.getOrNull()
        ccMediaAllowed = runCatching { host.mediaAllowed() }.getOrDefault(true)
        invalidate()
    }

    private fun layoutCc() {
        ccR.set(botScreen.left, strip.top, botScreen.right, footer.top)
        ccItems.clear()
        val pad = dp(12f); val gap = dp(8f)
        val btnH = dp(34f); val sliderH = dp(38f); val labelH = dp(17f)
        val tw = (ccR.width() - 2 * pad - 3 * gap) / 4f
        val avail = ccR.height() - 2 * pad - btnH - 2 * (sliderH + gap) - 2 * (labelH + gap)
        val th = min(tw, avail / 2f).coerceIn(dp(34f), dp(60f))
        var y = ccR.top + pad
        for (row in 0..1) {
            for (col in 0..3) {
                val x = ccR.left + pad + col * (tw + gap)
                ccItems.add(CcItem(row * 4 + col, RectF(x, y, x + tw, y + th), K_TILE))
            }
            y += th + labelH + gap
        }
        val chipW = dp(58f)
        ccItems.add(CcItem(Controls.S_BRIGHT, RectF(ccR.left + pad, y, ccR.right - pad - chipW - gap, y + sliderH), K_SLIDER))
        ccItems.add(CcItem(Controls.AUTO_BRIGHT, RectF(ccR.right - pad - chipW, y, ccR.right - pad, y + sliderH), K_CHIP))
        y += sliderH + gap
        ccItems.add(CcItem(Controls.S_VOLUME, RectF(ccR.left + pad, y, ccR.right - pad, y + sliderH), K_SLIDER))
        y += sliderH + gap
        val bw = (ccR.width() - 2 * pad - gap) / 2f
        ccItems.add(CcItem(Controls.QUICK, RectF(ccR.left + pad, y, ccR.left + pad + bw, y + btnH), K_BTN))
        ccItems.add(CcItem(Controls.SETTINGS, RectF(ccR.right - pad - bw, y, ccR.right - pad, y + btnH), K_BTN))
    }

    private fun ccHit(x: Float, y: Float): Int {
        for ((i, it) in ccItems.withIndex()) {
            tmp.set(it.r); if (it.kind == K_TILE) tmp.bottom += dp(17f)
            tmp.inset(-dp(3f), -dp(3f))
            if (tmp.contains(x, y)) return i
        }
        return -1
    }

    private fun ccDown(x: Float, y: Float) {
        val i = ccHit(x, y)
        val it = ccItems.getOrNull(i)
        if (it != null && it.kind == K_SLIDER && (it.id != Controls.S_BRIGHT || (cc?.brightness ?: -1f) >= 0f)) {
            mode = M_CC_SLIDE; ccSliding = i; ccSlideTo(x)
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } else {
            mode = M_CC; ccPress = i
            if (i >= 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    private fun ccSlideTo(x: Float) {
        val it = ccItems.getOrNull(ccSliding) ?: return
        val r = it.r
        val v = ((x - r.left - r.height() * 0.5f) / (r.width() - r.height())).coerceIn(0f, 1f)
        ccSlideVal = v
        host.ccSlide(it.id, v)
        invalidate()
    }

    private fun ccUp(x: Float, y: Float) {
        val i = ccPress; ccPress = -1
        if (i < 0 || ccHit(x, y) != i) return
        val it = ccItems[i]
        host.sfx(Sfx.BUTTON)
        when {
            it.kind == K_BTN && it.id == Controls.QUICK -> { openCc(false); host.applet(APPLET_QS) }
            it.kind == K_BTN && it.id == Controls.SETTINGS -> { openCc(false); host.openSettings() }
            it.kind == K_SLIDER -> host.ccTap(Controls.ALLOW_WRITE)
            else -> if (!host.ccTap(it.id)) { /* went to a system screen */ }
        }
        refreshCc(true)
    }

    private fun mediaHit(x: Float, y: Float): Int {
        if (ccMedia == null) return -1
        for (i in 0..2) { tmp.set(mediaBtn[i]); tmp.inset(-dp(4f), -dp(4f)); if (tmp.contains(x, y)) return i }
        return -1
    }

    private fun tileGlyph(id: Int, s: CcState?): Int = when (id) {
        Controls.WIFI -> Glyphs.WIFI
        Controls.BT -> Glyphs.BLUETOOTH
        Controls.TORCH -> Glyphs.TORCH
        Controls.DND -> Glyphs.MOON
        Controls.ROTATE -> Glyphs.ROTATE
        Controls.RINGER -> when (s?.ringer) { android.media.AudioManager.RINGER_MODE_VIBRATE -> Glyphs.VIBRATE; android.media.AudioManager.RINGER_MODE_SILENT -> Glyphs.MUTE; else -> Glyphs.BELL }
        Controls.MUSIC -> Glyphs.MUSIC
        else -> if (s?.sfx == false) Glyphs.MUTE else Glyphs.SPEAKER
    }

    private fun tileLabel(id: Int, s: CcState?): String = when (id) {
        Controls.WIFI -> "Wi-Fi"
        Controls.BT -> "Bluetooth"
        Controls.TORCH -> "Torch"
        Controls.DND -> "Quiet"
        Controls.ROTATE -> "Rotate"
        Controls.RINGER -> when (s?.ringer) { android.media.AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"; android.media.AudioManager.RINGER_MODE_SILENT -> "Silent"; else -> "Ringer" }
        Controls.MUSIC -> "Music"
        else -> "Sounds"
    }

    private fun tileOn(id: Int, s: CcState?): Boolean = when (id) {
        Controls.WIFI -> s?.wifi == true
        Controls.BT -> s?.bt == true
        Controls.TORCH -> s?.torch == true
        Controls.DND -> s?.dnd == true
        Controls.ROTATE -> s?.autoRotate == true
        Controls.RINGER -> s?.ringer == android.media.AudioManager.RINGER_MODE_NORMAL
        Controls.MUSIC -> s?.music == true
        else -> s?.sfx == true
    }

    private fun drawCc(c: Canvas, now: Long) {
        val k = ccK(now)
        if (k <= 0f) return
        if (ccOpen) refreshCc()
        val s = cc
        c.save(); c.clipRect(ccR)
        c.translate(0f, (1f - k) * ccR.height())
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.shader = LinearGradient(0f, ccR.top, 0f, ccR.bottom, pal.botA, pal.botB, Shader.TileMode.CLAMP)
        c.drawRect(ccR, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(ccR.left, ccR.top, ccR.right, ccR.top + dp(1f), p)

        for ((i, it) in ccItems.withIndex()) {
            val pressed = i == ccPress
            val r = it.r
            when (it.kind) {
                K_TILE -> {
                    val on = tileOn(it.id, s)
                    c.save(); if (pressed) c.scale(0.93f, 0.93f, r.centerX(), r.centerY())
                    val rad = dp(16f)
                    p.reset(); p.isAntiAlias = true
                    p.color = if (pal.dark) 0x50000000 else 0x1F203040
                    tmp.set(r); tmp.offset(0f, dp(2f)); c.drawRoundRect(tmp, rad, rad, p)
                    p.color = Color.BLACK
                    p.shader = if (on) LinearGradient(0f, r.top, 0f, r.bottom, Style.mix(pal.accent, Color.WHITE, 0.3f), pal.accent, Shader.TileMode.CLAMP)
                    else LinearGradient(0f, r.top, 0f, r.bottom, pal.btnTop, pal.btnBot, Shader.TileMode.CLAMP)
                    c.drawRoundRect(r, rad, rad, p); p.shader = null
                    p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = if (on) Style.mix(pal.accent, Color.BLACK, 0.2f) else pal.btnEdge
                    c.drawRoundRect(r, rad, rad, p); p.style = Paint.Style.FILL
                    Glyphs.draw(c, tileGlyph(it.id, s), r.centerX(), r.centerY(), min(r.height(), r.width()) * 0.48f,
                        if (on) Color.WHITE else pal.glyph, if (on) pal.accent else pal.btnBot)
                    c.restore()
                    tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold; tp.textSize = dp(11.5f); tp.color = pal.text
                    c.drawText(tileLabel(it.id, s), r.centerX(), r.bottom + dp(14f), tp)
                }
                K_SLIDER -> drawCcSlider(c, it, i, s)
                K_CHIP -> {
                    val on = s?.autoBrightness == true
                    val rad = r.height() / 2
                    p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
                    p.shader = if (on) LinearGradient(0f, r.top, 0f, r.bottom, Style.mix(pal.accent, Color.WHITE, 0.3f), pal.accent, Shader.TileMode.CLAMP)
                    else LinearGradient(0f, r.top, 0f, r.bottom, pal.btnTop, pal.btnBot, Shader.TileMode.CLAMP)
                    c.drawRoundRect(r, rad, rad, p); p.shader = null
                    p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = if (on) pal.accent else pal.btnEdge; c.drawRoundRect(r, rad, rad, p); p.style = Paint.Style.FILL
                    tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold; tp.textSize = dp(13f)
                    tp.color = if (on) Color.WHITE else pal.text
                    c.drawText("Auto", r.centerX(), r.centerY() + dp(4.5f), tp)
                }
                K_BTN -> {
                    val rad = r.height() / 2
                    c.save(); if (pressed) c.scale(0.96f, 0.96f, r.centerX(), r.centerY())
                    p.reset(); p.isAntiAlias = true; p.color = if (pal.dark) 0x40000000 else 0x1A000000
                    tmp.set(r); tmp.offset(0f, dp(1.5f)); c.drawRoundRect(tmp, rad, rad, p)
                    p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.bottom, pal.btnTop, pal.btnBot, Shader.TileMode.CLAMP)
                    c.drawRoundRect(r, rad, rad, p); p.shader = null
                    p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = pal.btnEdge; c.drawRoundRect(r, rad, rad, p); p.style = Paint.Style.FILL
                    val g = if (it.id == Controls.QUICK) Glyphs.GRID else Glyphs.GEAR
                    val label = if (it.id == Controls.QUICK) "Quick settings" else "Settings"
                    tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.LEFT; tp.typeface = fontBold; tp.textSize = dp(13.5f); tp.color = pal.text
                    val tw = tp.measureText(label) + dp(22f)
                    val x0 = r.centerX() - tw / 2
                    Glyphs.draw(c, g, x0 + dp(8f), r.centerY(), dp(16f), pal.glyph, pal.btnBot)
                    c.drawText(label, x0 + dp(22f), r.centerY() + dp(4.8f), tp)
                    c.restore()
                }
            }
        }
        c.restore()
    }

    private fun drawCcSlider(c: Canvas, it: CcItem, idx: Int, s: CcState?) {
        val r = it.r
        val rad = r.height() / 2
        val bright = it.id == Controls.S_BRIGHT
        val allowed = !bright || (s?.brightness ?: -1f) >= 0f
        var v = if (ccSliding == idx) ccSlideVal else if (bright) (s?.brightness ?: 0f) else (s?.volume ?: 0f)
        v = v.coerceIn(0f, 1f)
        p.reset(); p.isAntiAlias = true
        p.color = if (pal.dark) 0x50000000 else 0x1F203040
        tmp.set(r); tmp.offset(0f, dp(1.5f)); c.drawRoundRect(tmp, rad, rad, p)
        p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.bottom, pal.btnBot, pal.btnTop, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = pal.btnEdge; c.drawRoundRect(r, rad, rad, p); p.style = Paint.Style.FILL
        val glyph = if (bright) Glyphs.SUN else if (v <= 0.001f) Glyphs.MUTE else Glyphs.SPEAKER
        if (!allowed) {
            Glyphs.draw(c, glyph, r.left + rad, r.centerY(), dp(18f), pal.glyph, pal.btnBot)
            tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold; tp.textSize = dp(12.5f); tp.color = pal.subtext
            c.drawText("Touch to allow brightness", r.centerX() + dp(10f), r.centerY() + dp(4.4f), tp)
            return
        }
        val fx = r.left + r.height() + (r.width() - r.height()) * v
        tmp.set(r.left, r.top, fx, r.bottom)
        p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.bottom, Style.mix(pal.accent, Color.WHITE, 0.3f), pal.accent, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, rad, rad, p); p.shader = null
        Glyphs.draw(c, glyph, r.left + rad, r.centerY(), dp(18f), Color.WHITE, pal.accent)
        // knob
        p.color = if (pal.dark) 0x60000000 else 0x33000000; c.drawCircle(fx - rad, r.centerY() + dp(1.5f), rad - dp(3f), p)
        p.color = Color.WHITE; c.drawCircle(fx - rad, r.centerY(), rad - dp(3.5f), p)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.RIGHT; tp.typeface = fontBold; tp.textSize = dp(12f)
        tp.color = if (fx > r.right - dp(46f)) Color.WHITE else pal.subtext
        if (fx < r.right - dp(46f)) c.drawText("${(v * 100).toInt()}%", r.right - dp(14f), r.centerY() + dp(4.3f), tp)
    }

    private fun drawCcTop(c: Canvas, now: Long, a: Float) {
        val cx = stage.centerX()
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold; tp.textSize = dp(58f); tp.color = Style.alpha(pal.text, a)
        val ty = stage.top + dp(78f)
        c.drawText(timeText, cx, ty, tp)
        tp.typeface = fontReg; tp.textSize = dp(15f); tp.color = Style.alpha(pal.subtext, a)
        c.drawText(dateLong, cx, ty + dp(26f), tp)
        // battery bar
        val bw = dp(150f); val bh = dp(12f); val by = ty + dp(44f)
        tmp.set(cx - bw / 2, by, cx + bw / 2, by + bh)
        p.reset(); p.isAntiAlias = true; p.color = Style.alpha(pal.track, a); c.drawRoundRect(tmp, bh / 2, bh / 2, p)
        val lvl = (battery / 100f).coerceIn(0f, 1f)
        val bc = when { charging -> 0xFF35C25A.toInt(); battery <= 15 -> 0xFFE84A3F.toInt(); else -> pal.accent }
        tmp.right = tmp.left + max(bh, bw * lvl); p.color = Style.alpha(bc, a); c.drawRoundRect(tmp, bh / 2, bh / 2, p)
        tp.typeface = fontBold; tp.textSize = dp(12.5f); tp.color = Style.alpha(pal.subtext, a)
        c.drawText("$battery%" + if (charging) " · charging" else "", cx, by + bh + dp(17f), tp)

        // now playing
        val ch = dp(88f)
        mediaCard.set(stage.left + dp(14f), stage.bottom - ch - dp(12f), stage.right - dp(14f), stage.bottom - dp(12f))
        p.reset(); p.isAntiAlias = true; p.color = Style.alpha(pal.plate, a * 0.95f)
        p.setShadowLayer(dp(4f), 0f, dp(1.5f), Style.alpha(pal.shadow, a))
        c.drawRoundRect(mediaCard, dp(16f), dp(16f), p); p.clearShadowLayer()
        val m = ccMedia
        val art = RectF(mediaCard.left + dp(10f), mediaCard.top + dp(10f), mediaCard.left + dp(10f) + ch - dp(20f), mediaCard.bottom - dp(10f))
        if (m == null) {
            for (r in mediaBtn) r.setEmpty()
            p.color = Style.alpha(pal.track, a); c.drawRoundRect(art, dp(10f), dp(10f), p)
            Glyphs.draw(c, Glyphs.MUSIC, art.centerX(), art.centerY(), art.width() * 0.5f, Style.alpha(pal.glyph, a), pal.track)
            tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.LEFT; tp.typeface = fontBold; tp.textSize = dp(15f); tp.color = Style.alpha(pal.text, a)
            c.drawText(if (ccMediaAllowed) "Nothing playing" else "See what's playing", art.right + dp(14f), mediaCard.centerY() - dp(2f), tp)
            tp.typeface = fontReg; tp.textSize = dp(12.5f); tp.color = Style.alpha(pal.subtext, a)
            c.drawText(if (ccMediaAllowed) "Start some music and it shows up here" else "Touch to allow notification access", art.right + dp(14f), mediaCard.centerY() + dp(17f), tp)
            return
        }
        val ab = m.art
        if (ab != null) {
            c.save(); val cp = android.graphics.Path(); cp.addRoundRect(art, dp(10f), dp(10f), android.graphics.Path.Direction.CW); c.clipPath(cp)
            bmpPaint.alpha = (255 * a).toInt(); c.drawBitmap(ab, null, art, bmpPaint); bmpPaint.alpha = 255
            c.restore()
        } else {
            p.color = Style.alpha(pal.accent, a); c.drawRoundRect(art, dp(10f), dp(10f), p)
            Glyphs.draw(c, Glyphs.MUSIC, art.centerX(), art.centerY(), art.width() * 0.5f, Style.alpha(Color.WHITE, a), pal.accent)
        }
        val bs = dp(36f); val gap = dp(4f)
        val bx0 = mediaCard.right - dp(10f) - 3 * bs - 2 * gap
        for (i in 0..2) {
            val x = bx0 + i * (bs + gap)
            mediaBtn[i].set(x, mediaCard.centerY() - bs / 2, x + bs, mediaCard.centerY() + bs / 2)
            val r = mediaBtn[i]
            val pressed = mediaPress == i
            c.save(); if (pressed) c.scale(0.9f, 0.9f, r.centerX(), r.centerY())
            if (i == 1) {
                p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.bottom, Style.alpha(Style.mix(pal.accent, Color.WHITE, 0.3f), a), Style.alpha(pal.accent, a), Shader.TileMode.CLAMP)
                c.drawCircle(r.centerX(), r.centerY(), bs / 2, p); p.shader = null
            }
            val g = when (i) { 0 -> Glyphs.PREV; 1 -> if (m.playing) Glyphs.PAUSE else Glyphs.PLAY; else -> Glyphs.NEXT }
            Glyphs.draw(c, g, r.centerX(), r.centerY(), bs * 0.5f, Style.alpha(if (i == 1) Color.WHITE else pal.glyph, a), pal.accent)
            c.restore()
        }
        val tx = art.right + dp(12f); val tmax = bx0 - tx - dp(6f)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.LEFT; tp.typeface = fontBold; tp.textSize = dp(15f); tp.color = Style.alpha(pal.text, a)
        c.drawText(TextUtils.ellipsize(m.title, tp, tmax, TextUtils.TruncateAt.END).toString(), tx, mediaCard.centerY() - dp(3f), tp)
        tp.typeface = fontReg; tp.textSize = dp(12.5f); tp.color = Style.alpha(pal.subtext, a)
        c.drawText(TextUtils.ellipsize(m.artist, tp, tmax, TextUtils.TruncateAt.END).toString(), tx, mediaCard.centerY() + dp(15f), tp)
    }
}
