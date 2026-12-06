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
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        runCatching { setTranslucent(true) }
        view.open { finishQuietly() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(false)
        // solid while it's up, so the system lock screen can't peek through; see-through only once it opens
        runCatching { setTranslucent(false) }
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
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
        @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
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
    private var tapAt = 0L
    private var waiting = false
    private var onOpened: (() -> Unit)? = null
    private var node: android.graphics.RenderNode? = null
    private var frameBmp: Bitmap? = null
    private val listR = RectF()
    private val touchR = RectF()
    private val mx = android.graphics.Matrix()
    private val srcPts = FloatArray(8)
    private val dstPts = FloatArray(8)
    private val poly = android.graphics.Path()
    private val shadowBlur = android.graphics.BlurMaskFilter(1f, android.graphics.BlurMaskFilter.Blur.NORMAL)

    /** Screen off: back to closed on the table. */
    private var closed = true
    fun closeLid() { closed = true; openAt = 0L; tapAt = 0L; waiting = false; invalidate() }
    val isClosed get() = closed
    /** Screen on: the table scene fades in. */
    fun appear() { closed = false; appearAt = SystemClock.uptimeMillis(); openAt = 0L; tapAt = 0L; waiting = false; invalidate() }
    fun reset() = appear()
    /** Unlock was cancelled: stays shut on the table. */
    fun settle() { waiting = false; openAt = 0L; invalidate() }

    /** The lid opens, the camera zooms in until the screens fill the phone, then [done]. */
    fun open(done: () -> Unit) {
        closed = false
        if (openAt == 0L) openAt = SystemClock.uptimeMillis()
        onOpened = done
        invalidate()
        postDelayed({ fireOpened() }, OPEN_MS + 600)
    }
    fun split(done: () -> Unit) = open(done)
    private fun fireOpened() { val d = onOpened ?: return; onOpened = null; d() }

    // ---------------------------------------------------------------- the scene

    private companion object {
        const val TILT = 52f        // how far the table leans away from us
        const val SCALE = 0.54f     // console size on the table
        const val OPEN_TO = 108f    // lid angle once it's popped open (degrees from shut)
        const val OPEN_MS = 1320L
    }

    private var pTilt = TILT; private var pTheta = 0f; private var pScale = SCALE; private var pHingeY = 0f
    private var zoomT = 0f

    private fun ease(t: Float) = if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).let { it * it * it } / 2f

    private fun pose(now: Long, h: Float, hy: Float) {
        val restY = h * 0.6f
        val a = if (appearAt <= 0L) 1f else ((now - appearAt) / 560f).coerceIn(0f, 1f)
        var sc = SCALE * (1.07f - 0.07f * easeOutCubic(a))
        var tilt = TILT; var theta = 0f; var hingeY = restY; var z = 0f
        if (openAt != 0L) {
            val t = (now - openAt).toFloat()
            theta = OPEN_TO * easeOutBack((t / 640f).coerceIn(0f, 1f))
            z = ease(((t - 470f) / (OPEN_MS - 470f)).coerceIn(0f, 1f))
            tilt = TILT * (1f - z)
            theta += (180f - theta) * z
            sc += (1f - sc) * z
            hingeY = restY + (hy - restY) * z
        } else if (tapAt != 0L) {
            // the lid peeks open a crack when you touch it
            val k = ((now - tapAt) / 340f).coerceIn(0f, 1f)
            theta = 10f * sin(PI.toFloat() * k)
        }
        pTilt = tilt; pTheta = theta; pScale = sc; pHingeY = hingeY; zoomT = z
    }

    /** Projects a point on one half: [d] along the half from the hinge, [n] off its surface. */
    private fun proj(out: FloatArray, i: Int, x: Float, dirY: Float, dirZ: Float, nY: Float, nZ: Float, d: Float, n: Float, w: Float, h: Float) {
        val focal = 1.7f * h
        val X = (x - w / 2f) * pScale
        val Y = (d * dirY + n * nY) * pScale + (pHingeY - h / 2f)
        val Z = (d * dirZ + n * nZ) * pScale
        val f = focal / (focal - Z).coerceAtLeast(1f)
        out[i] = w / 2f + X * f; out[i + 1] = h / 2f + Y * f
    }

    private fun quadPath(q: FloatArray): android.graphics.Path {
        poly.reset(); poly.moveTo(q[0], q[1]); poly.lineTo(q[2], q[3]); poly.lineTo(q[4], q[5]); poly.lineTo(q[6], q[7]); poly.close()
        return poly
    }

    private fun area(q: FloatArray): Float {
        var a = 0f
        for (i in 0 until 4) { val j = (i + 1) % 4; a += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1] }
        return a / 2f
    }

    override fun draw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat(); val h = height.toFloat()
        val hy = hinge.centerY()
        if (openAt != 0L && now - openAt >= OPEN_MS) {
            super.draw(canvas)
            post { fireOpened() }
            return
        }
        pose(now, h, hy)
        // record the whole console once per frame, then lay it out in 3D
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

        val tb = dp(16f); val tl = dp(11f)
        val ab = Math.toRadians(pTilt.toDouble())
        val bDy = kotlin.math.cos(ab).toFloat(); val bDz = kotlin.math.sin(ab).toFloat()
        val bNy = -bDz; val bNz = bDy                      // base: up, out of the table
        val al = Math.toRadians((pTilt + pTheta).toDouble())
        val lDy = kotlin.math.cos(al).toFloat(); val lDz = kotlin.math.sin(al).toFloat()
        val lNy = -lDz; val lNz = lDy                      // lid: out of its back
        val hb = h - hy

        drawTable(canvas, w, h, bDy, bDz, bNy, bNz, tb)

        // the console has a real shell around its screens; the camera zooms past it at the end
        val m = dp(24f); val rad = dp(30f)

        // soft shadow under the console
        val pad = dp(20f)
        proj(dstPts, 0, -m - pad, bDy, bDz, bNy, bNz, -dp(10f), -tb, w, h)
        proj(dstPts, 2, w + m + pad, bDy, bDz, bNy, bNz, -dp(10f), -tb, w, h)
        proj(dstPts, 4, w + m + pad, bDy, bDz, bNy, bNz, hb + m + pad, -tb, w, h)
        proj(dstPts, 6, -m - pad, bDy, bDz, bNy, bNz, hb + m + pad, -tb, w, h)
        p.reset(); p.isAntiAlias = true; p.color = Style.alpha(Color.BLACK, 0.55f * (1f - zoomT))
        p.maskFilter = android.graphics.BlurMaskFilter(dp(22f) * pScale + 1f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(quadPath(dstPts), p); p.maskFilter = null

        // base: its underside first (gives it thickness), then the top with its screen
        srcPts[0] = -m; srcPts[1] = hy; srcPts[2] = w + m; srcPts[3] = hy; srcPts[4] = w + m; srcPts[5] = h + m; srcPts[6] = -m; srcPts[7] = h + m
        slab(canvas, RectF(-m, hy, w + m, h + m), rad, false, bDy, bDz, bNy, bNz, 0f, hb + m, -tb, w, h)
        proj(dstPts, 0, -m, bDy, bDz, bNy, bNz, 0f, 0f, w, h)
        proj(dstPts, 2, w + m, bDy, bDz, bNy, bNz, 0f, 0f, w, h)
        proj(dstPts, 4, w + m, bDy, bDz, bNy, bNz, hb + m, 0f, w, h)
        proj(dstPts, 6, -m, bDy, bDz, bNy, bNz, hb + m, 0f, w, h)
        canvas.save()
        mx.setPolyToPoly(srcPts, 0, dstPts, 0, 4); canvas.concat(mx)
        drawBezel(canvas, RectF(-m, hy, w + m, h + m), rad, false)
        canvas.save()
        canvas.clipRect(0f, hy, w, h)
        drawFrame(canvas)
        val shade = (1f - bDy) * 0.35f
        if (shade > 0.01f) { p.reset(); p.color = Style.alpha(Color.BLACK, shade); canvas.drawRect(0f, hy, w, h, p) }
        if (pTheta < 60f && openAt != 0L) { p.reset(); p.color = Style.alpha(Color.BLACK, 0.35f * (1f - pTheta / 60f)); canvas.drawRect(0f, hy, w, h, p) }
        canvas.restore()
        screenRim(canvas, RectF(0f, hy, w, h))
        canvas.restore()

        // lid: the far side's silhouette first (thickness), then whichever side we can see
        srcPts[0] = -m; srcPts[1] = -m; srcPts[2] = w + m; srcPts[3] = -m; srcPts[4] = w + m; srcPts[5] = hy; srcPts[6] = -m; srcPts[7] = hy
        proj(dstPts, 0, -m, lDy, lDz, lNy, lNz, hy + m, 0f, w, h)
        proj(dstPts, 2, w + m, lDy, lDz, lNy, lNz, hy + m, 0f, w, h)
        proj(dstPts, 4, w + m, lDy, lDz, lNy, lNz, 0f, 0f, w, h)
        proj(dstPts, 6, -m, lDy, lDz, lNy, lNz, 0f, 0f, w, h)
        val lidFront = area(dstPts) > 0f
        slab(canvas, RectF(-m, -m, w + m, hy), rad, true, lDy, lDz, lNy, lNz, hy + m, 0f, if (lidFront) tl else 0f, w, h)
        srcPts[0] = -m; srcPts[1] = -m; srcPts[2] = w + m; srcPts[3] = -m; srcPts[4] = w + m; srcPts[5] = hy; srcPts[6] = -m; srcPts[7] = hy
        proj(dstPts, 0, -m, lDy, lDz, lNy, lNz, hy + m, 0f, w, h)
        proj(dstPts, 2, w + m, lDy, lDz, lNy, lNz, hy + m, 0f, w, h)
        proj(dstPts, 4, w + m, lDy, lDz, lNy, lNz, 0f, 0f, w, h)
        proj(dstPts, 6, -m, lDy, lDz, lNy, lNz, 0f, 0f, w, h)
        val frontShowing = area(dstPts) > 0f
        if (!frontShowing) {
            proj(dstPts, 0, -m, lDy, lDz, lNy, lNz, hy + m, tl, w, h)
            proj(dstPts, 2, w + m, lDy, lDz, lNy, lNz, hy + m, tl, w, h)
            proj(dstPts, 4, w + m, lDy, lDz, lNy, lNz, 0f, tl, w, h)
            proj(dstPts, 6, -m, lDy, lDz, lNy, lNz, 0f, tl, w, h)
        }
        canvas.save()
        mx.setPolyToPoly(srcPts, 0, dstPts, 0, 4); canvas.concat(mx)
        if (frontShowing) {
            drawBezel(canvas, RectF(-m, -m, w + m, hy), rad, true)
            canvas.save()
            canvas.clipRect(0f, 0f, w, hy)
            drawFrame(canvas)
            val facing = (-lDy).coerceIn(0f, 1f)
            val dim = (1f - facing) * 0.5f
            if (dim > 0.01f) { p.reset(); p.color = Style.alpha(Color.BLACK, dim); canvas.drawRect(0f, 0f, w, hy, p) }
            canvas.restore()
            screenRim(canvas, RectF(0f, 0f, w, hy))
        } else drawLidBack(canvas, RectF(-m, -m, w + m, hy), rad)
        canvas.restore()

        drawOverlay(canvas, now, w, h)
        if (appearAt > 0L && now - appearAt < 320) {
            p.reset(); p.color = Style.alpha(Color.BLACK, 1f - (now - appearAt) / 320f); canvas.drawRect(0f, 0f, w, h, p)
        }
        postInvalidateOnAnimation()
    }

    // wooden table, in the same perspective as the console
    private val woodTones = intArrayOf(0xFF8C5B34.toInt(), 0xFF96633A.toInt(), 0xFF845532.toInt(), 0xFF9C6A40.toInt(), 0xFF8A5934.toInt())

    private fun drawTable(c: Canvas, w: Float, h: Float, dY: Float, dZ: Float, nY: Float, nZ: Float, tb: Float) {
        c.drawColor(0xFF3A2414.toInt())
        val focal = 1.7f * h
        val far = -7f * h
        val near = if (dZ > 0.02f) minOf(4f * h, 0.8f * focal / (dZ * pScale)) else 4f * h
        val plank = w * 0.34f
        for (k in -9..9) {
            val x0 = w / 2f + (k - 0.5f) * plank; val x1 = x0 + plank
            proj(dstPts, 0, x0, dY, dZ, nY, nZ, far, -tb, w, h)
            proj(dstPts, 2, x1, dY, dZ, nY, nZ, far, -tb, w, h)
            proj(dstPts, 4, x1, dY, dZ, nY, nZ, near, -tb, w, h)
            proj(dstPts, 6, x0, dY, dZ, nY, nZ, near, -tb, w, h)
            p.reset(); p.isAntiAlias = true; p.color = woodTones[((k % 5) + 5) % 5]
            c.drawPath(quadPath(dstPts), p)
            // grain
            p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, dp(1.1f) * pScale)
            for (g in 0 until 6) {
                val gx = x0 + plank * Art.h(k + 20, g)
                proj(dstPts, 0, gx, dY, dZ, nY, nZ, far, -tb, w, h)
                proj(dstPts, 2, gx + plank * 0.03f * (Art.h(g, k + 7) - 0.5f), dY, dZ, nY, nZ, near, -tb, w, h)
                p.color = if (g % 2 == 0) 0x1F000000 else 0x14FFFFFF
                c.drawLine(dstPts[0], dstPts[1], dstPts[2], dstPts[3], p)
            }
            // seam
            p.color = 0x59000000; p.strokeWidth = maxOf(1f, dp(2f) * pScale)
            proj(dstPts, 0, x0, dY, dZ, nY, nZ, far, -tb, w, h)
            proj(dstPts, 2, x0, dY, dZ, nY, nZ, near, -tb, w, h)
            c.drawLine(dstPts[0], dstPts[1], dstPts[2], dstPts[3], p)
            p.style = Paint.Style.FILL
        }
        // lamp light around the console, darker towards the edges
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        val cx = w / 2f; val cy = pHingeY
        p.shader = RadialGradient(cx, cy, maxOf(w, h) * 0.75f, intArrayOf(0x33FFE3B0, 0x00000000, 0x99000000.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
    }

    /** Clock, notifications and the hint, floating over the table. */
    private fun drawOverlay(c: Canvas, now: Long, w: Float, h: Float) {
        val a = (1f - zoomT * 3f).coerceIn(0f, 1f) * if (openAt != 0L) (1f - ((now - openAt) / 300f).coerceIn(0f, 1f)) else 1f
        if (a <= 0f) return
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.setShadowLayer(dp(6f), 0f, dp(2f), Style.alpha(Color.BLACK, 0.55f * a))
        tp.typeface = fontBold; tp.textSize = dp(76f); tp.color = Style.alpha(Color.WHITE, a)
        val top = maxOf(insetTop.toFloat(), dp(24f)) + dp(84f)
        c.drawText(timeText, w / 2f, top, tp)
        tp.typeface = fontReg; tp.textSize = dp(18f); tp.color = Style.alpha(0xFFF3E6D6.toInt(), a)
        c.drawText(dateLong, w / 2f, top + dp(34f), tp)
        val bits = ArrayList<String>()
        alarmText?.let { bits.add("Alarm $it") }
        bits.add("$battery%" + if (charging) " charging" else "")
        tp.textSize = dp(14f); tp.color = Style.alpha(0xFFE0CDB8.toInt(), a)
        c.drawText(bits.joinToString("  ·  "), w / 2f, top + dp(60f), tp)
        tp.clearShadowLayer()

        // notification chips
        val rows = notifs.take(4)
        if (rows.isNotEmpty()) {
            val ch = dp(34f); val gap = dp(8f)
            tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(13f)
            val widths = rows.map { ch + tp.measureText(it.count.toString()) + dp(16f) }
            var x = w / 2f - (widths.sum() + gap * (rows.size - 1)) / 2f
            val y = top + dp(82f)
            rows.forEachIndexed { i, r ->
                tmp.set(x, y, x + widths[i], y + ch)
                p.reset(); p.isAntiAlias = true; p.color = Style.alpha(Color.BLACK, 0.35f * a)
                c.drawRoundRect(tmp, ch / 2, ch / 2, p)
                r.icon?.let { bmpPaint.alpha = (255 * a).toInt(); c.drawBitmap(it, null, RectF(x + dp(5f), y + dp(5f), x + ch - dp(5f), y + ch - dp(5f)), bmpPaint); bmpPaint.alpha = 255 }
                tp.color = Style.alpha(Color.WHITE, a); tp.textAlign = Paint.Align.LEFT
                c.drawText(r.count.toString(), x + ch + dp(2f), y + ch / 2 + dp(4.6f), tp)
                x += widths[i] + gap
            }
        }

        // hint
        val pulse = 0.5f + 0.5f * sin(now / 1000f * 2f * PI.toFloat() / 1.8f)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold; tp.textSize = dp(16f)
        tp.setShadowLayer(dp(4f), 0f, dp(1f), Style.alpha(Color.BLACK, 0.6f * a))
        tp.color = Style.alpha(Color.WHITE, a * (0.45f + 0.55f * pulse))
        c.drawText(if (waiting) "Unlock to open" else "Touch to open", w / 2f, h - maxOf(insetBottom.toFloat(), dp(16f)) - dp(28f), tp)
        tp.clearShadowLayer()
    }

    private val bezelPath = android.graphics.Path()

    /** Fills a half's outline on a parallel plane [n] away, in the shell's shadow colour. */
    private fun slab(c: Canvas, r: RectF, rad: Float, lid: Boolean, dY: Float, dZ: Float, nY: Float, nZ: Float,
                     dAtTop: Float, dAtBottom: Float, n: Float, w: Float, h: Float) {
        proj(dstPts, 0, r.left, dY, dZ, nY, nZ, dAtTop, n, w, h)
        proj(dstPts, 2, r.right, dY, dZ, nY, nZ, dAtTop, n, w, h)
        proj(dstPts, 4, r.right, dY, dZ, nY, nZ, dAtBottom, n, w, h)
        proj(dstPts, 6, r.left, dY, dZ, nY, nZ, dAtBottom, n, w, h)
        c.save()
        mx.setPolyToPoly(srcPts, 0, dstPts, 0, 4); c.concat(mx)
        p.reset(); p.isAntiAlias = true; p.color = Style.mix(shell.lo, Color.BLACK, 0.25f)
        c.drawPath(shellPath(r, rad, lid), p)
        c.restore()
    }

    /** Rounded outer corners on the far side only (the hinge side stays square). */
    private fun shellPath(r: RectF, rad: Float, roundTop: Boolean): android.graphics.Path {
        bezelPath.reset()
        val radii = if (roundTop) floatArrayOf(rad, rad, rad, rad, 0f, 0f, 0f, 0f) else floatArrayOf(0f, 0f, 0f, 0f, rad, rad, rad, rad)
        bezelPath.addRoundRect(r, radii, android.graphics.Path.Direction.CW)
        return bezelPath
    }

    /** The shell around a screen. */
    private fun drawBezel(c: Canvas, r: RectF, rad: Float, lid: Boolean) {
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, if (lid) intArrayOf(shell.hi, shell.base) else intArrayOf(shell.base, shell.hi, shell.base), null, Shader.TileMode.CLAMP)
        c.drawPath(shellPath(r, rad, lid), p); p.shader = null
        // a soft highlight along the rounded edge
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f); p.color = Style.alpha(Color.WHITE, 0.28f)
        val e = RectF(r); e.inset(dp(1.5f), dp(1.5f))
        c.drawPath(shellPath(e, rad - dp(1.5f), lid), p)
        p.style = Paint.Style.FILL
    }

    /** Dark lip where the screen sits in the shell. */
    private fun screenRim(c: Canvas, r: RectF) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE
        p.strokeWidth = dp(5f); p.color = Style.alpha(Color.BLACK, 0.28f)
        val e = RectF(r); e.inset(-dp(2.5f), -dp(2.5f)); c.drawRect(e, p)
        p.strokeWidth = dp(1.2f); p.color = Style.alpha(Color.WHITE, 0.18f)
        e.set(r); e.inset(-dp(5.6f), -dp(5.6f)); c.drawRect(e, p)
        p.style = Paint.Style.FILL
    }

    /** Outside of the lid, seen while it's still closed. */
    private fun drawLidBack(c: Canvas, r: RectF, rad: Float) {
        val w = r.width(); val hy = r.height()
        c.save(); c.translate(r.left, r.top)
        val path = shellPath(RectF(0f, 0f, w, hy), rad, true)
        c.save(); c.clipPath(path)
        p.reset(); p.isAntiAlias = true
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(0f, 0f, 0f, hy, intArrayOf(shell.lo, shell.base, shell.hi), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, hy, p); p.shader = null
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, 0f, w, hy, intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF), floatArrayOf(0.3f, 0.5f, 0.7f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, hy, p); p.shader = null
        c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f); p.color = Style.alpha(Color.WHITE, 0.25f)
        c.drawPath(shellPath(RectF(dp(1.5f), dp(1.5f), w - dp(1.5f), hy - dp(1.5f)), rad - dp(1.5f), true), p)
        p.style = Paint.Style.FILL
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
        // notification light near the hinge
        if (notifs.isNotEmpty()) {
            val glow = 0.55f + 0.45f * sin(SystemClock.uptimeMillis() / 1000f * 2f * PI.toFloat() / 2.2f)
            p.color = Color.BLACK; p.shader = RadialGradient(w - dp(40f), hy - dp(26f), dp(18f), Style.alpha(0xFF4FC3FF.toInt(), glow), 0x004FC3FF, Shader.TileMode.CLAMP)
            c.drawCircle(w - dp(40f), hy - dp(26f), dp(18f), p); p.shader = null
            p.color = Style.alpha(0xFFDDF4FF.toInt(), glow); c.drawCircle(w - dp(40f), hy - dp(26f), dp(4f), p)
        }
        c.restore()
    }

    // debug for screenshots
    fun debugLid(ageMs: Long) { closed = false; appearAt = -100000L; openAt = SystemClock.uptimeMillis() - ageMs }
    fun debugSplit(ageMs: Long) = debugLid(ageMs)

    override fun layoutContent() {
        listR.set(botScreen.left + dp(12f), botScreen.top + dp(12f), botScreen.right - dp(12f), botScreen.top + botScreen.height() * 0.56f)
        touchR.set(botScreen.left, listR.bottom, botScreen.right, botScreen.bottom)
    }

    override fun isBusy(now: Long) = true
    override fun isAmbient() = true

    override fun drawTopContent(c: Canvas, now: Long) {
        return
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
        if (true) return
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
        if (e.actionMasked == MotionEvent.ACTION_UP && openAt == 0L && !waiting) {
            closed = false
            waiting = true
            tapAt = SystemClock.uptimeMillis()
            performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
            host.unlock()
            invalidate()
        }
        return true
    }

    fun debugSettle() { closed = false; appearAt = -100000L; openAt = 0L }
}
