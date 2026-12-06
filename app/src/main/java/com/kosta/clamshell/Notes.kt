package com.kosta.clamshell

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import java.io.File

/**
 * Notes applet: draw on the bottom screen with the S Pen (or a finger), and the page
 * shows big on the top screen. SELECT / START flip pages, HOME goes back.
 */
class NotesActivity : Activity(), NotesView.Host {
    private lateinit var prefs: Prefs
    private lateinit var view: NotesView
    private lateinit var status: StatusSource
    private lateinit var sounds: SoundBank

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        sounds = SoundBank(this)
        window.setDecorFitsSystemWindows(false)
        view = NotesView(this, this)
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
        view.setRunning(true)
    }

    override fun onPause() { super.onPause(); view.save(); view.setRunning(false) }
    override fun onDestroy() { super.onDestroy(); status.stop() }
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); applyLook() }

    override fun sfx(id: Int) { sounds.enabled = prefs.sounds; sounds.play(id) }
    override fun close() = finish()
}

/** Pages are PNGs of the ink only (transparent background), one file each. */
class NoteStore(ctx: Context) {
    val dir = File(ctx.filesDir, "notes").apply { mkdirs() }
    fun list(): MutableList<File> = (dir.listFiles { f -> f.name.endsWith(".png") }?.sortedBy { it.name } ?: emptyList()).toMutableList()
    fun newFile(): File = File(dir, "page_%013d.png".format(System.currentTimeMillis()))
}

class NotesView(context: Context, private val host: Host) : ConsoleView(context) {

    interface Host {
        fun sfx(id: Int)
        fun close()
    }

    private companion object {
        const val T_PEN = 0
        const val T_ERASER = 1
        const val T_COLOR = 2        // 2..6
        const val T_SIZE = 7
        const val T_UNDO = 8
        const val T_CLEAR = 9
        const val TOOLS = 10
        val INKS = intArrayOf(0xFF262B33.toInt(), 0xFFE53935.toInt(), 0xFF1E7FE0.toInt(), 0xFF3DA544.toInt(), 0xFFF28A0F.toInt())
        val SIZES = floatArrayOf(2.4f, 5f, 10f)
        const val PAPER = 0xFFFFFDF5.toInt()
        const val UNDO_MAX = 12
    }

    private val store = NoteStore(context)
    private var pages: MutableList<File> = store.list()
    private var index = 0
    private var page: Bitmap? = null
    private var pageCanvas: Canvas? = null
    private var dirty = false
    private val undo = ArrayDeque<Bitmap>()

    private val toolbar = RectF()
    private val paper = RectF()
    private val toolR = Array(TOOLS) { RectF() }
    private val preview = RectF()
    private val plate = RectF()

    private var tool = T_PEN
    private var ink = 0
    private var size = 1

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    // touch
    private var drawing = false
    private var erasing = false
    private var lx = 0f; private var ly = 0f; private var lw = 0f
    private var lastStylusAt = 0L
    private var pressTool = -1
    private var hoverOn = false
    private var hoverX = 0f; private var hoverY = 0f; private var hoverErase = false
    private var flipAt = 0L; private var flipDir = 0

    init {
        if (pages.isEmpty()) pages.add(store.newFile())
        index = pages.size - 1
    }

    // ---------------------------------------------------------------- layout

    override fun layoutContent() {
        toolbar.set(botScreen.left, botScreen.top, botScreen.right, botScreen.top + dp(48f))
        paper.set(botScreen.left + dp(10f), toolbar.bottom + dp(8f), botScreen.right - dp(10f), botScreen.bottom - dp(10f))
        val b = dp(32f); val cy = toolbar.centerY()
        val n = TOOLS
        val gap = ((toolbar.width() - dp(16f) - n * b) / (n - 1)).coerceAtLeast(dp(2f))
        val total = n * b + (n - 1) * gap
        var x = toolbar.centerX() - total / 2f
        for (i in 0 until n) { toolR[i].set(x, cy - b / 2, x + b, cy + b / 2); x += b + gap }

        val plateH = dp(46f)
        plate.set(stage.left + dp(14f), stage.bottom - plateH - dp(10f), stage.right - dp(14f), stage.bottom - dp(10f))
        val room = RectF(stage.left + dp(22f), stage.top + dp(10f), stage.right - dp(22f), plate.top - dp(12f))
        val aspect = paper.width() / paper.height().coerceAtLeast(1f)
        var pw = room.width(); var ph = pw / aspect
        if (ph > room.height()) { ph = room.height(); pw = ph * aspect }
        preview.set(room.centerX() - pw / 2, room.centerY() - ph / 2, room.centerX() + pw / 2, room.centerY() + ph / 2)
        loadPage()
    }

    // ---------------------------------------------------------------- pages

    private fun loadPage() {
        val w = paper.width().toInt().coerceAtLeast(1); val h = paper.height().toInt().coerceAtLeast(1)
        if (page != null && page!!.width == w && page!!.height == h && !dirty && pageFile() == loadedFile) return
        page?.recycle()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val f = pageFile()
        if (f.exists()) runCatching {
            BitmapFactory.decodeFile(f.path)?.let { src -> Canvas(b).drawBitmap(src, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), bmp); src.recycle() }
        }
        page = b; pageCanvas = Canvas(b); loadedFile = f
        clearUndo(); dirty = false
    }
    private var loadedFile: File? = null

    private fun pageFile() = pages[index.coerceIn(0, pages.size - 1)]

    private fun hasInk(b: Bitmap): Boolean {
        val w = b.width; val h = b.height
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            for (v in row) if ((v ushr 24) != 0) return true
            y += 2
        }
        return false
    }

    /** Writes the page out. Empty pages are dropped (unless it's the only one). */
    fun save() {
        val b = page ?: return
        if (!dirty) return
        dirty = false
        val f = pageFile()
        if (!hasInk(b)) { f.delete(); return }
        runCatching { f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun flip(dir: Int) {
        save()
        val emptyHere = page?.let { !hasInk(it) } ?: true
        if (dir > 0) {
            if (index == pages.size - 1) {
                if (emptyHere) { host.sfx(Sfx.NOPE); return }
                pages.add(store.newFile())
            }
            if (emptyHere && pages.size > 1) { pages.removeAt(index) } else index++
        } else {
            if (index == 0) { host.sfx(Sfx.NOPE); return }
            if (emptyHere && pages.size > 1) pages.removeAt(index)
            index--
        }
        index = index.coerceIn(0, pages.size - 1)
        host.sfx(Sfx.SELECT)
        flipAt = SystemClock.uptimeMillis(); flipDir = dir
        loadedFile = null
        loadPage()
        invalidate()
    }

    private fun pushUndo() {
        val b = page ?: return
        undo.addLast(b.copy(Bitmap.Config.ARGB_8888, true))
        while (undo.size > UNDO_MAX) undo.removeFirst().recycle()
    }
    private fun clearUndo() { while (undo.isNotEmpty()) undo.removeFirst().recycle() }

    private fun doUndo() {
        val prev = undo.removeLastOrNull() ?: run { host.sfx(Sfx.NOPE); return }
        page?.recycle()
        page = prev; pageCanvas = Canvas(prev); dirty = true
        host.sfx(Sfx.BACK)
    }

    // ---------------------------------------------------------------- drawing

    private fun widthFor(pressure: Float, stylus: Boolean, erase: Boolean): Float {
        val base = dp(SIZES[size])
        if (erase) return base * 3f + dp(10f)
        if (!stylus) return base
        return base * (0.3f + 0.95f * pressure.coerceIn(0f, 1f))
    }

    private fun segment(x: Float, y: Float, w: Float) {
        val c = pageCanvas ?: return
        val paint = if (erasing) erasePaint else inkPaint.also { it.color = INKS[ink] }
        // blend width along the segment so pressure changes don't look stepped
        paint.strokeWidth = (lw + w) / 2f
        c.drawLine(lx - paper.left, ly - paper.top, x - paper.left, y - paper.top, paint)
        lx = x; ly = y; lw = w
    }

    private fun isStylus(e: MotionEvent, i: Int = 0): Boolean {
        val t = e.getToolType(i)
        return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun penButton(e: MotionEvent) = (e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0

    private fun toolAt(x: Float, y: Float): Int {
        for (i in 0 until TOOLS) { tmp.set(toolR[i]); tmp.inset(-dp(3f), -dp(6f)); if (tmp.contains(x, y)) return i }
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        val now = SystemClock.uptimeMillis()
        val stylus = isStylus(e)
        if (stylus) lastStylusAt = now
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressTool = -1; pressedButton = -1; drawing = false
                val sb = shellButtonAt(x, y)
                val t = toolAt(x, y)
                when {
                    sb >= 0 -> { pressedButton = sb; performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                    t >= 0 -> { pressTool = t; performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                    paper.contains(x, y) -> {
                        // palm rejection: while the pen is in use, fingers don't draw
                        if (!stylus && now - lastStylusAt < 1500) return true
                        pushUndo()
                        drawing = true
                        erasing = tool == T_ERASER || e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER || (stylus && penButton(e))
                        val w = widthFor(e.pressure, stylus, erasing)
                        lx = x; ly = y; lw = w
                        segment(x + 0.01f, y, w)
                        dirty = true
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (drawing) {
                    for (h in 0 until e.historySize) {
                        segment(e.getHistoricalX(h), e.getHistoricalY(h), widthFor(e.getHistoricalPressure(h), stylus, erasing))
                    }
                    segment(x, y, widthFor(e.pressure, stylus, erasing))
                    if (stylus) { hoverX = x; hoverY = y }
                } else if (pressTool >= 0 && toolAt(x, y) != pressTool) pressTool = -1
                else if (pressedButton >= 0 && shellButtonAt(x, y) != pressedButton) pressedButton = -1
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // a second finger while finger-drawing: probably a palm, stop the stroke
                if (drawing && !stylus) { drawing = false; doUndoSilently() }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val up = e.actionMasked == MotionEvent.ACTION_UP
                if (drawing) { drawing = false }
                else if (up && pressTool >= 0) onTool(pressTool)
                else if (up && pressedButton >= 0) onShell(pressedButton)
                pressTool = -1; pressedButton = -1
                invalidate()
            }
        }
        return true
    }

    private fun doUndoSilently() {
        val prev = undo.removeLastOrNull() ?: return
        page?.recycle(); page = prev; pageCanvas = Canvas(prev)
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (!isStylus(e)) return super.onHoverEvent(e)
        lastStylusAt = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                hoverOn = paper.contains(e.x, e.y); hoverX = e.x; hoverY = e.y
                hoverErase = tool == T_ERASER || penButton(e) || e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
            }
            MotionEvent.ACTION_HOVER_EXIT -> hoverOn = false
        }
        invalidate()
        return true
    }

    private fun onTool(t: Int) {
        when (t) {
            T_PEN -> { tool = T_PEN; host.sfx(Sfx.SELECT) }
            T_ERASER -> { tool = T_ERASER; host.sfx(Sfx.SELECT) }
            in T_COLOR until T_COLOR + INKS.size -> { ink = t - T_COLOR; tool = T_PEN; host.sfx(Sfx.SELECT) }
            T_SIZE -> { size = (size + 1) % SIZES.size; host.sfx(Sfx.SELECT) }
            T_UNDO -> doUndo()
            T_CLEAR -> {
                val b = page ?: return
                if (!hasInk(b)) { host.sfx(Sfx.NOPE); return }
                pushUndo(); b.eraseColor(Color.TRANSPARENT); dirty = true; host.sfx(Sfx.DROP)
            }
        }
    }

    private fun onShell(id: Int) {
        when (id) {
            B_SELECT -> flip(-1)
            B_START -> flip(1)
            B_HOME -> { save(); host.sfx(Sfx.BACK); host.close() }
        }
    }

    // ---------------------------------------------------------------- drawing the screens

    override fun isBusy(now: Long) = drawing || now - flipAt < 400

    private fun drawPaper(c: Canvas, r: RectF, rad: Float, lines: Boolean) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL
        p.color = if (pal.dark) 0x66000000 else 0x2A203040
        tmp.set(r); tmp.offset(0f, dp(2.5f)); c.drawRoundRect(tmp, rad, rad, p)
        p.color = PAPER; c.drawRoundRect(r, rad, rad, p)
        if (lines) {
            val s = r.width() / paper.width().coerceAtLeast(1f)
            c.save(); c.clipRect(r)
            p.color = 0x1F3C78D8; p.strokeWidth = maxOf(1f, dp(1f) * s); p.style = Paint.Style.STROKE
            var y = r.top + dp(30f) * s
            while (y < r.bottom) { c.drawLine(r.left, y, r.right, y, p); y += dp(26f) * s }
            p.color = 0x26E04848; c.drawLine(r.left + dp(30f) * s, r.top, r.left + dp(30f) * s, r.bottom, p)
            p.style = Paint.Style.FILL
            c.restore()
        }
    }

    override fun drawTopContent(c: Canvas, now: Long) {
        // the page, big
        val t = ((now - flipAt) / 320f).coerceIn(0f, 1f)
        val slide = if (flipAt == 0L) 0f else (1f - easeOutCubic(t)) * flipDir * dp(60f)
        c.save(); c.translate(slide, 0f)
        if (flipAt != 0L && t < 1f) { bmp.alpha = (255 * (0.3f + 0.7f * t)).toInt() }
        drawPaper(c, preview, dp(10f), true)
        page?.let { c.save(); c.clipRect(preview); c.drawBitmap(it, null, preview, bmp); c.restore() }
        bmp.alpha = 255
        c.restore()

        // plate: page number + how to flip
        p.reset(); p.isAntiAlias = true; p.color = pal.shadow
        tmp.set(plate); tmp.offset(0f, dp(2f)); c.drawRoundRect(tmp, dp(16f), dp(16f), p)
        p.color = pal.plate; c.drawRoundRect(plate, dp(16f), dp(16f), p)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold; tp.textSize = dp(17f); tp.color = pal.text
        c.drawText("Page ${index + 1} of ${pages.size}", plate.centerX(), plate.centerY() - dp(1f), tp)
        tp.typeface = fontReg; tp.textSize = dp(12f); tp.color = pal.subtext
        c.drawText("SELECT  ◀  flip  ▶  START", plate.centerX(), plate.centerY() + dp(15f), tp)
    }

    override fun drawBottomContent(c: Canvas, now: Long) {
        // toolbar
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(0f, toolbar.top, 0f, toolbar.bottom, pal.stripTop, pal.stripBot, Shader.TileMode.CLAMP)
        c.drawRect(toolbar, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(toolbar.left, toolbar.bottom - dp(1f), toolbar.right, toolbar.bottom, p)

        for (i in 0 until TOOLS) {
            val r = toolR[i]
            val pressed = pressTool == i
            val selected = (i == T_PEN && tool == T_PEN) || (i == T_ERASER && tool == T_ERASER) || (i == T_COLOR + ink && tool == T_PEN)
            when (i) {
                T_PEN, T_ERASER, T_UNDO, T_CLEAR -> {
                    if (selected) { p.color = pal.accent; tmp.set(r); tmp.inset(-dp(3f), -dp(3f)); c.drawRoundRect(tmp, dp(10f), dp(10f), p) }
                    val g = when (i) { T_PEN -> Glyphs.PEN; T_ERASER -> Glyphs.ERASER; T_UNDO -> Glyphs.UNDO; else -> Glyphs.TRASH }
                    drawPanelButton(c, r, pressed, g, i != T_UNDO || undo.isNotEmpty())
                }
                T_SIZE -> {
                    drawPanelButton(c, r, pressed, -1, true)
                    p.color = pal.glyph
                    c.drawCircle(r.centerX(), r.centerY() + if (pressed) dp(1f) else 0f, dp(SIZES[size]) * 0.75f + dp(1.5f), p)
                }
                else -> {
                    val col = INKS[i - T_COLOR]
                    val rad = r.width() / 2f * (if (pressed) 0.72f else 0.8f)
                    if (selected) { p.color = pal.accent; c.drawCircle(r.centerX(), r.centerY(), r.width() / 2f + dp(1f), p) }
                    p.color = Color.WHITE; c.drawCircle(r.centerX(), r.centerY(), rad + dp(2.5f), p)
                    p.color = col; c.drawCircle(r.centerX(), r.centerY(), rad, p)
                }
            }
        }

        // paper and ink
        drawPaper(c, paper, dp(12f), true)
        page?.let { c.save(); c.clipRect(paper); c.drawBitmap(it, paper.left, paper.top, null); c.restore() }

        // pen hover cursor: shows where and how big the stroke will be
        if (hoverOn && !drawing) {
            val w = widthFor(0.6f, true, hoverErase)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f)
            p.color = if (hoverErase) 0x99606870.toInt() else Style.alpha(INKS[ink], 0.8f)
            c.drawCircle(hoverX, hoverY, maxOf(w / 2f, dp(3f)), p)
            p.style = Paint.Style.FILL
        }
    }

    // debug for screenshots
    fun debugScribble() {
        val c = pageCanvas ?: return
        val w = paper.width(); val h = paper.height()
        inkPaint.color = INKS[2]
        for (i in 0 until 60) {
            val t = i / 59f
            inkPaint.strokeWidth = dp(2f + 4f * kotlin.math.sin(t * 3.14f))
            val x0 = w * (0.12f + 0.76f * t); val y0 = h * (0.3f + 0.12f * kotlin.math.sin(t * 9f))
            val x1 = w * (0.12f + 0.76f * (t + 1f / 59f)); val y1 = h * (0.3f + 0.12f * kotlin.math.sin((t + 1f / 59f) * 9f))
            c.drawLine(x0, y0, x1, y1, inkPaint)
        }
        inkPaint.color = INKS[1]; inkPaint.strokeWidth = dp(5f)
        c.drawCircle(w * 0.5f, h * 0.68f, h * 0.14f, inkPaint)
        dirty = true
    }
}
