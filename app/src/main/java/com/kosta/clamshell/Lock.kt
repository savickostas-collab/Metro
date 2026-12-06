package com.kosta.clamshell

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import java.util.Date
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Process-wide setup: watches for the screen turning off so the lock screen is ready when it turns on. */
class ClamshellApp : Application() {
    private var registered = false

    override fun onCreate() {
        super.onCreate()
        updateLockReceiver()
    }

    fun updateLockReceiver() {
        val on = Prefs(this).lockScreen
        if (on && !registered) {
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
            registered = true
        } else if (!on && registered) {
            runCatching { unregisterReceiver(screenOff) }
            registered = false
        }
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!Prefs(c).lockScreen) return
            val am = c.getSystemService(AudioManager::class.java)
            // don't pop up over calls (the screen also turns off against your ear)
            if (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION || am.mode == AudioManager.MODE_RINGTONE) return
            runCatching {
                c.startActivity(Intent(c, LockActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
            }
        }
    }
}

/** Keeps a count of active notifications per app, for the lock screen. Optional. */
class NotifService : NotificationListenerService() {
    companion object {
        @Volatile private var instance: NotifService? = null

        /** (package, count) newest first. */
        fun summary(): List<Pair<String, Int>> {
            val s = instance ?: return emptyList()
            val list: Array<StatusBarNotification> = runCatching { s.activeNotifications }.getOrNull() ?: return emptyList()
            return list.filter { it.isClearable && !it.isOngoing && it.packageName != s.packageName }
                .groupBy { it.packageName }
                .map { (pkg, ns) -> Triple(pkg, ns.size, ns.maxOf { it.postTime }) }
                .sortedByDescending { it.third }
                .map { it.first to it.second }
        }
    }
    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
}

class LockActivity : Activity(), LockView.Host {
    companion object { const val EXTRA_PREVIEW = "preview" }

    private lateinit var view: LockView
    private lateinit var status: StatusSource
    private lateinit var prefs: Prefs
    private lateinit var sounds: SoundBank
    private var preview = false

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (!preview) openAndFinish() }
    }

    private lateinit var deck: MusicDeck

    /** Screen on: open the lid (and start music). Screen off: shut it again. */
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> if (!finishing) { view.appear(); startMusic(); view.postDelayed({ if (!finishing) startMusic() }, 1200) }
                Intent.ACTION_SCREEN_OFF -> if (!finishing) { view.closeLid(); deck.pause() }
            }
        }
    }

    private fun startMusic() {
        if (!prefs.lockMusic) { deck.pause(); return }
        val am = getSystemService(AudioManager::class.java)
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL || am.mode != AudioManager.MODE_NORMAL) return
        val busy = runCatching { am.activePlaybackConfigurations.any { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_MEDIA } }.getOrDefault(false)
        if (busy) return
        val theme = Themes.resolve(this, prefs.themeId)
        val choice = prefs.lockBgmChoice.let { if (it == "same") prefs.bgmChoice else it }
        deck.setVolume(prefs.musicVolume / 100f * 0.8f)
        deck.play(MusicChoice.resolve(this, choice, theme)) { !finishing }
    }

    private var finishing = false

    /** The two halves split apart, then we get out of the way. */
    private fun openAndFinish() {
        if (finishing) return
        finishing = true
        deck.pause()
        view.split { finishQuietly() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(false)
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        window.setDecorFitsSystemWindows(false)
        prefs = Prefs(this)
        sounds = SoundBank(this)
        deck = MusicDeck(this)
        preview = intent?.getBooleanExtra(EXTRA_PREVIEW, false) == true
        view = LockView(this, this)
        setContentView(view)
        view.setOnApplyWindowInsetsListener { _, ins ->
            val top = maxOf(ins.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top, ins.displayCutout?.safeInsetTop ?: 0)
            view.setInsets(top, ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom)
            ins
        }
        status = StatusSource(this, view)
        status.start()
        registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT))
        registerReceiver(screen, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) })
        applyLook()
        view.closeLid()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        preview = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        finishing = false
        view.closeLid()
    }

    override fun onResume() {
        super.onResume()
        applyLook()
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        status.push()
        view.alarmText = nextAlarm()
        view.notifs = loadNotifs()
        view.updateAvailable = prefs.latestSeen > Updater.currentVersion(this)
        // only open the lid once the screen is actually on (and not again after the PIN screen)
        val interactive = getSystemService(android.os.PowerManager::class.java).isInteractive
        if (!finishing && view.isClosed && interactive) { view.appear(); startMusic() }
        else if (!finishing && interactive) startMusic()
        view.setRunning(true)
    }

    override fun onPause() { super.onPause(); view.setRunning(false); deck.pause() }

    override fun onDestroy() {
        super.onDestroy()
        status.stop()
        deck.release()
        runCatching { unregisterReceiver(unlocked) }
        runCatching { unregisterReceiver(screen) }
    }

    @Deprecated("Deprecated in Java")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() { if (preview) finishQuietly() }

    private fun applyLook() {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        view.setTopSize(prefs.topSize)
        view.applyTheme(Style.SHELLS[prefs.shell], Themes.resolve(this, prefs.themeId), dark, false)
        sounds.enabled = prefs.sounds
        sounds.setOverrides(SfxPacks.resolve(this, Themes.resolve(this, prefs.themeId), prefs.themeSfx))
    }

    private fun nextAlarm(): String? = runCatching {
        val info = getSystemService(AlarmManager::class.java).nextAlarmClock ?: return null
        val t = info.triggerTime
        if (t - System.currentTimeMillis() > 24 * 3600_000L) return null
        DateFormat.format(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a", Date(t)).toString()
    }.getOrNull()

    private fun loadNotifs(): List<LockView.NotifRow> = runCatching {
        NotifService.summary().take(5).map { (pkg, n) ->
            val ai = packageManager.getApplicationInfo(pkg, 0)
            val label = packageManager.getApplicationLabel(ai).toString()
            val icon = runCatching { IconRenderer.render(packageManager.getApplicationIcon(ai), 96) }.getOrNull()
            LockView.NotifRow(label, n, icon)
        }
    }.getOrDefault(emptyList())

    // the lock screen stays quiet: no button sounds
    override fun sfx(id: Int) {}

    override fun unlock() {
        if (preview) { openAndFinish(); return }
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) { openAndFinish(); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { openAndFinish() }
            override fun onDismissCancelled() { view.settle() }
            override fun onDismissError() { view.settle() }
        })
    }

    private fun finishQuietly() {
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/** Lock screen: clock on top; notification summary and "touch to open" below. */
@SuppressLint("ViewConstructor")
class LockView(context: Context, private val host: Host) : ConsoleView(context) {
    interface Host {
        fun unlock()
        fun sfx(id: Int)
    }

    class NotifRow(val label: String, val count: Int, val icon: Bitmap?)

    var alarmText: String? = null
    var notifs: List<NotifRow> = emptyList()
        set(v) { field = v; invalidate() }

    private var appearAt = 0L
    private var openAt = 0L
    private var splitAt = 0L
    private val lidCam = android.graphics.Camera()
    private val lidM = android.graphics.Matrix()
    private var node: android.graphics.RenderNode? = null
    private var frameBmp: Bitmap? = null
    private val listR = RectF()
    private val touchR = RectF()

    /** Lid shut and waiting (screen off). */
    private var closed = true
    fun closeLid() { closed = true; openAt = 0L; splitAt = 0L; invalidate() }
    val isClosed get() = closed
    fun appear() { closed = false; appearAt = SystemClock.uptimeMillis(); openAt = 0L; splitAt = 0L; invalidate() }
    fun reset() { appear() }
    /** Back to the open console without replaying the lid (e.g. unlock was cancelled). */
    fun settle() { openAt = 0L; splitAt = 0L; invalidate() }

    /** Halves fly apart, then [done]. */
    fun split(done: () -> Unit) {
        if (splitAt == 0L) splitAt = SystemClock.uptimeMillis()
        invalidate()
        postDelayed({ done() }, 500)
    }

    private fun lidAngle(now: Long): Float {
        if (closed) return 180f
        val t = ((now - appearAt - 60) / 680f)
        if (t <= 0f) return 180f
        if (t >= 1f) return 0f
        // gentle spring: swings up, overshoots a few degrees, settles
        val c1 = 0.9f; val c3 = c1 + 1f; val u = t - 1f
        return 180f * (1f - (1f + c3 * u * u * u + c1 * u * u))
    }

    private fun splitT(now: Long): Float {
        if (splitAt == 0L) return 0f
        val t = ((now - splitAt) / 460f).coerceIn(0f, 1f)
        // small pop apart, then accelerate away
        return (t * t * (3f - 2f * t)) * 0.15f + t * t * t * 0.85f
    }

    override fun draw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val lid = lidAngle(now)
        val sp = splitT(now)
        if (lid == 0f && sp == 0f) { super.draw(canvas); return }
        val w = width.toFloat(); val h = height.toFloat()
        val hy = hinge.centerY()
        // record the whole console once, then draw it as two halves
        val drawFrame: (Canvas) -> Unit
        if (canvas.isHardwareAccelerated) {
            val n = node ?: android.graphics.RenderNode("lock").also { node = it }
            n.setPosition(0, 0, width, height)
            val rc = n.beginRecording(width, height)
            super.draw(rc)
            n.endRecording()
            drawFrame = { c -> c.drawRenderNode(n) }
        } else {
            val b = frameBmp?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { frameBmp = it }
            b.eraseColor(Color.TRANSPARENT)
            super.draw(Canvas(b))
            drawFrame = { c -> c.drawBitmap(b, 0f, 0f, null) }
        }
        // while splitting, the gap is see-through: the HOME screen shows behind
        if (sp <= 0f) canvas.drawColor(Color.BLACK)
        val tiltDeg = 22f * sp
        val shrink = 1f - 0.07f * sp
        // bottom half: tips forward and drops away
        canvas.save()
        canvas.translate(0f, sp * (h - hy + dp(40f)))
        if (sp > 0f) {
            canvas.scale(shrink, shrink, w / 2f, hy)
            lidCam.save(); lidCam.setLocation(0f, 0f, -h / 72f * 1.8f); lidCam.rotateX(-tiltDeg); lidCam.getMatrix(lidM); lidCam.restore()
            lidM.preTranslate(-w / 2f, -hy); lidM.postTranslate(w / 2f, hy)
            canvas.concat(lidM)
        }
        canvas.clipRect(0f, hy, w, h)
        drawFrame(canvas)
        if (sp > 0f) { p.style = Paint.Style.FILL; p.shader = null; p.color = Style.alpha(Color.BLACK, 0.4f * sp); canvas.drawRect(0f, hy, w, h, p) }
        // the lid's shadow falls across the bottom screen while it's low
        if (lid > 0f) {
            val shade = (lid / 180f).coerceIn(0f, 1f)
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = LinearGradient(0f, hy, 0f, hy + (h - hy) * (0.3f + 0.7f * shade), Style.alpha(Color.BLACK, 0.55f * shade), 0x00000000, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, hy, w, h, p); p.shader = null
        }
        canvas.restore()
        // top half: swings up on its hinge when waking, flies up when splitting
        canvas.save()
        canvas.translate(0f, -sp * (hy + dp(40f)))
        if (sp > 0f) canvas.scale(shrink, shrink, w / 2f, hy)
        // past fully open: the lid keeps swinging back as it rises
        val lidEff = lid - tiltDeg
        if (lidEff != 0f) {
            lidCam.save()
            lidCam.setLocation(0f, 0f, -h / 72f * 1.8f)
            lidCam.rotateX(-lidEff)
            lidCam.getMatrix(lidM)
            lidCam.restore()
            lidM.preTranslate(-w / 2f, -hy)
            lidM.postTranslate(w / 2f, hy)
            canvas.concat(lidM)
        }
        if (lid > 90f) drawLidBack(canvas, w, hy)
        else {
            canvas.clipRect(0f, 0f, w, hy); drawFrame(canvas)
            // the screen catches less light while it's still tilted
            val dim = (lid / 90f).coerceIn(0f, 1f) * 0.45f
            if (dim > 0.01f) { p.style = Paint.Style.FILL; p.shader = null; p.color = Style.alpha(Color.BLACK, dim); canvas.drawRect(0f, 0f, w, hy, p) }
            if (sp > 0f) { p.style = Paint.Style.FILL; p.shader = null; p.color = Style.alpha(Color.BLACK, 0.4f * sp); canvas.drawRect(0f, 0f, w, hy, p) }
        }
        canvas.restore()
        if ((lid != 0f && !closed) || splitAt != 0L) postInvalidateOnAnimation()
    }

    /** Outside of the lid, seen while it's still closed. */
    private fun drawLidBack(c: Canvas, w: Float, hy: Float) {
        val r = RectF(0f, 0f, w, hy)
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(0f, 0f, 0f, hy, intArrayOf(shell.lo, shell.base, shell.hi), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(r, p); p.shader = null
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, 0f, w, hy, intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF), floatArrayOf(0.3f, 0.5f, 0.7f), Shader.TileMode.CLAMP)
        c.drawRect(r, p); p.shader = null
        // embossed badge (drawn upside down so it reads correctly once flipped)
        c.save(); c.scale(1f, -1f, w / 2f, hy / 2f)
        val cx = w / 2f; val cy = hy / 2f
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(3f)
        p.color = Style.alpha(shell.hi, 0.7f); c.drawCircle(cx, cy + dp(1.5f), dp(46f), p)
        p.color = Style.alpha(shell.lo, 0.8f); c.drawCircle(cx, cy, dp(46f), p)
        p.style = Paint.Style.FILL
        Glyphs.draw(c, Glyphs.SHELL, cx, cy, dp(54f), Style.alpha(shell.lo, 0.8f), shell.base)
        tp.reset(); tp.textAlign = Paint.Align.CENTER; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(13f); tp.letterSpacing = 0.4f
        tp.color = Style.alpha(shell.lo, 0.75f); c.drawText("CLAMSHELL", cx, cy + dp(76f), tp)
        tp.letterSpacing = 0f
        c.restore()
    }

    // debug for screenshots
    fun debugLid(ageMs: Long) { closed = false; appearAt = SystemClock.uptimeMillis() - ageMs }
    fun debugSplit(ageMs: Long) { closed = false; appearAt = -100000L; splitAt = SystemClock.uptimeMillis() - ageMs }

    override fun layoutContent() {
        listR.set(botScreen.left + dp(12f), botScreen.top + dp(12f), botScreen.right - dp(12f), botScreen.top + botScreen.height() * 0.56f)
        touchR.set(botScreen.left, listR.bottom, botScreen.right, botScreen.bottom)
    }

    override fun isBusy(now: Long) = now - appearAt < 900 || openAt != 0L || splitAt != 0L
    override fun isAmbient() = true

    override fun drawTopContent(c: Canvas, now: Long) {
        drawClock(c, 1f, 1f)
        val parts = ArrayList<String>()
        alarmText?.let { parts.add("Alarm $it") }
        parts.add("$battery%" + if (charging) " · charging" else "")
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(12.5f); tp.textAlign = Paint.Align.CENTER
        val line = parts.joinToString("   ·   ")
        val ga = if (alarmText != null) dp(16f) else 0f
        val w = tp.measureText(line) + dp(24f) + ga
        tmp.set(stage.centerX() - w / 2, stage.bottom - dp(34f), stage.centerX() + w / 2, stage.bottom - dp(10f))
        p.style = Paint.Style.FILL; p.shader = null; p.color = Style.alpha(pal.plate, 0.85f)
        c.drawRoundRect(tmp, tmp.height() / 2, tmp.height() / 2, p)
        tp.color = pal.subtext
        c.drawText(line, stage.centerX() + ga / 2, tmp.centerY() + dp(4.5f), tp)
        if (alarmText != null) Glyphs.draw(c, Glyphs.CLOCK, tmp.left + dp(16f), tmp.centerY(), dp(13f), pal.subtext, pal.plate)
    }


    override fun drawBottomContent(c: Canvas, now: Long) {
        // notification summary plate
        p.style = Paint.Style.FILL; p.shader = null
        p.color = Style.alpha(pal.plate, 0.92f)
        p.setShadowLayer(dp(4f), 0f, dp(1.5f), pal.shadow)
        c.drawRoundRect(listR, dp(16f), dp(16f), p)
        p.clearShadowLayer()
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(12f); tp.letterSpacing = 0.1f; tp.color = pal.subtext
        Glyphs.draw(c, Glyphs.BELL, listR.left + dp(20f), listR.top + dp(20f), dp(15f), pal.subtext, pal.plate)
        c.drawText("NOTIFICATIONS", listR.left + dp(34f), listR.top + dp(25f), tp)
        tp.letterSpacing = 0f
        val rows = notifs
        if (rows.isEmpty()) {
            tp.typeface = fontReg; tp.textSize = dp(14f); tp.textAlign = Paint.Align.CENTER; tp.color = pal.subtext
            c.drawText("Nothing new.", listR.centerX(), listR.centerY() + dp(10f), tp)
        } else {
            val rh = min(dp(44f), (listR.height() - dp(44f)) / rows.size)
            rows.forEachIndexed { i, r ->
                val y = listR.top + dp(38f) + i * rh
                val ic = rh - dp(10f)
                r.icon?.let { c.drawBitmap(it, null, RectF(listR.left + dp(14f), y + dp(5f), listR.left + dp(14f) + ic, y + dp(5f) + ic), bmpPaint) }
                tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(14.5f); tp.color = pal.text
                val tx = listR.left + dp(24f) + ic
                c.drawText(TextUtils.ellipsize(r.label, tp, listR.right - tx - dp(56f), TextUtils.TruncateAt.END).toString(), tx, y + rh / 2 + dp(5f), tp)
                val badge = r.count.toString()
                tp.textSize = dp(12f); tp.textAlign = Paint.Align.CENTER
                val bw = maxOf(dp(24f), tp.measureText(badge) + dp(14f))
                tmp.set(listR.right - dp(14f) - bw, y + rh / 2 - dp(11f), listR.right - dp(14f), y + rh / 2 + dp(11f))
                p.color = pal.accent; c.drawRoundRect(tmp, dp(11f), dp(11f), p)
                tp.color = Color.WHITE; c.drawText(badge, tmp.centerX(), tmp.centerY() + dp(4.3f), tp)
            }
        }

        // touch prompt with a glowing round button
        val sec = now / 1000f
        val pulse = 0.5f + 0.5f * sin(sec * 2f * PI.toFloat() / 1.6f)
        val cx = touchR.centerX(); val cy = touchR.top + touchR.height() * 0.42f
        val r = min(touchR.height() * 0.24f, dp(46f))
        p.color = Color.BLACK
        p.shader = RadialGradient(cx, cy, r * (1.7f + 0.3f * pulse), Style.alpha(pal.accent, 0.45f), Style.alpha(pal.accent, 0f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * (1.7f + 0.3f * pulse), p); p.shader = null
        p.color = Style.alpha(Color.BLACK, 0.18f); c.drawCircle(cx, cy + dp(2f), r, p)
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, cy - r, 0f, cy + r, Style.mix(pal.accent, Color.WHITE, 0.45f), pal.accent, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p); p.shader = null
        p.color = 0x55FFFFFF; c.drawOval(cx - r * 0.6f, cy - r * 0.85f, cx + r * 0.6f, cy - r * 0.15f, p)
        Glyphs.draw(c, Glyphs.SHELL, cx, cy, r * 1.0f, Color.WHITE, pal.accent)
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(16f); tp.textAlign = Paint.Align.CENTER
        tp.color = Style.alpha(pal.text, 0.55f + 0.45f * pulse)
        tp.setShadowLayer(dp(4f), 0f, 0f, Style.alpha(if (pal.dark) Color.BLACK else Color.WHITE, 0.9f))
        c.drawText("Touch the screen to open", cx, cy + r + dp(30f), tp)
        tp.clearShadowLayer()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressedButton = shellButtonAt(x, y); invalidate() }
            MotionEvent.ACTION_UP -> {
                val b = pressedButton
                pressedButton = -1
                val go = (b == B_HOME || b == B_START) || (b < 0 && botScreen.contains(x, y))
                if (go && openAt == 0L && splitAt == 0L) {
                    openAt = SystemClock.uptimeMillis()
                    host.sfx(Sfx.LAUNCH)
                    performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
                    host.unlock()
                } else if (b == B_SELECT) host.sfx(Sfx.NOPE)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { pressedButton = -1; invalidate() }
        }
        return true
    }

    fun debugSettle() { closed = false; appearAt = -100000L }
}
