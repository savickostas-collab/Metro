package com.kosta.clamshell

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Follows whatever music app is playing (Spotify, YouTube Music, ...) through the
 * notification access the lock screen already uses. No logins.
 */
class NowPlaying(private val ctx: Context) {
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val comp = ComponentName(ctx, NotifService::class.java)
    private val main = Handler(Looper.getMainLooper())
    var controller: MediaController? = null
        private set
    var allowed = true
        private set
    var onChange: (() -> Unit)? = null

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list ?: emptyList()) }
    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { artKey = null; onChange?.invoke() }
        override fun onPlaybackStateChanged(state: PlaybackState?) { onChange?.invoke() }
        override fun onSessionDestroyed() { refresh() }
    }

    fun start() {
        try {
            msm.addOnActiveSessionsChangedListener(sessions, comp, main)
            allowed = true
        } catch (t: SecurityException) { allowed = false }
        refresh()
    }

    fun stop() {
        runCatching { msm.removeOnActiveSessionsChangedListener(sessions) }
        controller?.unregisterCallback(cb); controller = null
    }

    fun refresh() {
        val list = try { msm.getActiveSessions(comp).also { allowed = true } } catch (t: SecurityException) { allowed = false; emptyList() }
        pick(list)
    }

    private fun pick(list: List<MediaController>) {
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.packageName == controller?.packageName }
            ?: list.firstOrNull { it.metadata != null }
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(cb)
            controller = best
            best?.registerCallback(cb, main)
            artKey = null
        }
        onChange?.invoke()
    }

    /** For screenshots only. */
    class Fake(val title: String, val artist: String, val album: String, val app: String, val duration: Long, val pos: Long, val playing: Boolean, val art: Bitmap?)
    var fake: Fake? = null

    private val md get() = controller?.metadata
    val title: String? get() = fake?.title ?: md?.let { it.getString(MediaMetadata.METADATA_KEY_TITLE) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
    val artist: String get() = fake?.artist ?: md?.let { it.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: it.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) } ?: ""
    val album: String get() = fake?.album ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
    val duration: Long get() = fake?.duration ?: md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: 0L
    val playing: Boolean get() = fake?.playing ?: controller?.playbackState?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }
    val pkg: String? get() = controller?.packageName

    /** Where the song is right now, counting time since the app last reported it. */
    fun position(): Long {
        fake?.let { return it.pos }
        val st = controller?.playbackState ?: return 0L
        var pos = st.position
        if (st.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        val d = duration
        return if (d > 0) pos.coerceIn(0L, d) else pos.coerceAtLeast(0L)
    }

    private var artKey: String? = null
    private var artBmp: Bitmap? = null
    var artColor = 0xFF5B6CFF.toInt()
        private set

    fun art(): Bitmap? {
        val key = (pkg ?: "") + (title ?: "") + album
        if (key == artKey) return artBmp
        artKey = key
        fake?.let { f -> artBmp = f.art; artColor = f.art?.let { dominant(it) } ?: artColor; return artBmp }
        val m = md
        val b = m?.let { it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) }
            ?: m?.let { md2 ->
                val uri = md2.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI) ?: md2.getString(MediaMetadata.METADATA_KEY_ART_URI)
                if (uri != null && uri.startsWith("content:")) runCatching {
                    ctx.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { android.graphics.BitmapFactory.decodeStream(it) }
                }.getOrNull() else null
            }
        artBmp = b?.let { runCatching { if (it.width > 600) Bitmap.createScaledBitmap(it, 600, 600 * it.height / it.width, true) else it }.getOrNull() }
        artColor = artBmp?.let { dominant(it) } ?: 0xFF5B6CFF.toInt()
        return artBmp
    }

    private fun dominant(b: Bitmap): Int = runCatching {
        val s = Bitmap.createScaledBitmap(b, 12, 12, true)
        var r = 0; var g = 0; var bl = 0; var n = 0; var best = 0f; var bestC = 0
        for (y in 0 until 12) for (x in 0 until 12) {
            val c = s.getPixel(x, y)
            r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++
            val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
            val score = hsv[1] * hsv[2]
            if (score > best) { best = score; bestC = c }
        }
        if (s !== b) s.recycle()
        if (best > 0.25f) bestC else Color.rgb(r / n, g / n, bl / n)
    }.getOrDefault(0xFF5B6CFF.toInt())

    fun appName(): String {
        fake?.let { return it.app }
        val p = pkg ?: return ""
        return runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
    }

    fun playPause() { val c = controller ?: return; if (playing) c.transportControls.pause() else c.transportControls.play() }
    fun next() { controller?.transportControls?.skipToNext() }
    fun prev() {
        val c = controller ?: return
        // like most players: restart the song first, go back only near the start
        if (position() > 4000) c.transportControls.seekTo(0) else c.transportControls.skipToPrevious()
    }
    fun seek(ms: Long) { controller?.transportControls?.seekTo(ms) }
    fun openApp() {
        val p = pkg ?: return
        ctx.packageManager.getLaunchIntentForPackage(p)?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }
}

class PlayerActivity : Activity(), PlayerView.Host {
    private lateinit var prefs: Prefs
    private lateinit var view: PlayerView
    private lateinit var status: StatusSource
    private lateinit var sounds: SoundBank
    private lateinit var np: NowPlaying
    private lateinit var audio: AudioManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        sounds = SoundBank(this)
        np = NowPlaying(this)
        audio = getSystemService(AudioManager::class.java)
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.setDecorFitsSystemWindows(false)
        view = PlayerView(this, this, np)
        setContentView(view)
        view.setOnApplyWindowInsetsListener { _, ins ->
            val top = maxOf(ins.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top, ins.displayCutout?.safeInsetTop ?: 0)
            view.setInsets(top, ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom)
            ins
        }
        status = StatusSource(this, view)
        status.start()
        np.onChange = { view.invalidate() }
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
        np.start()
        view.setRunning(true)
    }

    override fun onPause() { super.onPause(); np.stop(); view.setRunning(false) }
    override fun onDestroy() { super.onDestroy(); status.stop() }
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); applyLook() }

    override fun sfx(id: Int) { sounds.enabled = prefs.sounds; sounds.play(id) }
    override fun close() = finish()
    override fun volume(): Float = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat().coerceAtLeast(1f)
    override fun setVolume(v: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max + 0.5f).toInt().coerceIn(0, max), 0) }
    }
    override fun allowAccess() { runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
    override fun openMusicApp() {
        val spotify = packageManager.getLaunchIntentForPackage("com.spotify.music")
        val i = spotify ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

class PlayerView(context: Context, private val host: Host, private val np: NowPlaying) : ConsoleView(context) {

    interface Host {
        fun sfx(id: Int)
        fun close()
        fun volume(): Float
        fun setVolume(v: Float)
        fun allowAccess()
        fun openMusicApp()
    }

    private companion object {
        const val B_PREV = 0; const val B_PLAY = 1; const val B_NEXT = 2; const val B_APP = 3
        const val S_SEEK = 10; const val S_VOL = 11
    }

    // top
    private val artR = RectF()
    private val recordC = RectF()
    private val textTop = RectF()
    private val barTop = RectF()
    // bottom
    private val eq = RectF()
    private val btn = Array(4) { RectF() }
    private val seekR = RectF()
    private val volR = RectF()
    private val emptyBtn = RectF()

    private var press = -1
    private var sliding = -1
    private var seekPreview = -1f
    private var spin = 0f
    private var lastStep = 0L
    private var recordOut = 0f
    private var trackAt = 0L
    private var lastTitle: String? = null
    private val bmpPaint2 = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    override fun isBusy(now: Long) = true

    override fun layoutContent() {
        val s = stage
        val art = minOf(s.height() * 0.5f, s.width() * 0.5f)
        val cx = s.centerX() - art * 0.22f
        val top = s.top + dp(18f)
        artR.set(cx - art / 2, top, cx + art / 2, top + art)
        recordC.set(artR); recordC.inset(art * 0.04f, art * 0.04f)
        textTop.set(s.left + dp(20f), artR.bottom + dp(16f), s.right - dp(20f), artR.bottom + dp(74f))
        barTop.set(s.left + dp(24f), s.bottom - dp(34f), s.right - dp(24f), s.bottom - dp(28f))

        val b = botScreen
        eq.set(b.left + dp(18f), b.top + dp(16f), b.right - dp(18f), b.top + dp(16f) + b.height() * 0.26f)
        seekR.set(b.left + dp(28f), eq.bottom + dp(30f), b.right - dp(28f), eq.bottom + dp(36f))
        val big = dp(84f); val small = dp(62f)
        val cy = seekR.bottom + dp(36f) + big / 2
        btn[B_PLAY].set(b.centerX() - big / 2, cy - big / 2, b.centerX() + big / 2, cy + big / 2)
        btn[B_PREV].set(btn[B_PLAY].left - dp(26f) - small, cy - small / 2, btn[B_PLAY].left - dp(26f), cy + small / 2)
        btn[B_NEXT].set(btn[B_PLAY].right + dp(26f), cy - small / 2, btn[B_PLAY].right + dp(26f) + small, cy + small / 2)
        volR.set(b.left + dp(64f), btn[B_PLAY].bottom + dp(34f), b.right - dp(28f), btn[B_PLAY].bottom + dp(40f))
        btn[B_APP].set(b.centerX() - dp(90f), b.bottom - dp(52f), b.centerX() + dp(90f), b.bottom - dp(14f))
        emptyBtn.set(b.centerX() - dp(110f), b.centerY() + dp(10f), b.centerX() + dp(110f), b.centerY() + dp(58f))
    }

    override fun step(now: Long) {
        val dt = if (lastStep == 0L) 0f else ((now - lastStep) / 1000f).coerceAtMost(0.1f)
        lastStep = now
        val playing = np.playing
        if (playing) spin = (spin + dt * 200f) % 360f   // ~33 rpm
        val target = if (playing) 1f else 0.25f
        recordOut = if (dt == 0f) target else recordOut + (target - recordOut) * (1f - kotlin.math.exp(-dt * 6f))
        val t = np.title
        if (t != lastTitle) { lastTitle = t; trackAt = now }
    }

    private fun fmt(ms: Long): String { val s = (ms / 1000).toInt(); return "%d:%02d".format(s / 60, s % 60) }

    // ---------------------------------------------------------------- top screen

    override fun drawTopContent(c: Canvas, now: Long) {
        val title = np.title
        if (title == null) { drawEmptyTop(c); return }
        val art = np.art()
        val col = np.artColor
        // glow behind the record
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.shader = RadialGradient(artR.centerX() + artR.width() * 0.3f, artR.centerY(), artR.width(), Style.alpha(col, 0.45f), Style.alpha(col, 0f), Shader.TileMode.CLAMP)
        c.drawRect(stage, p); p.shader = null

        // the record slides out of the sleeve while it plays
        val out = artR.width() * 0.46f * recordOut
        drawRecord(c, recordC.centerX() + out, recordC.centerY(), recordC.width() / 2f, col, art)

        // the sleeve (album art), with a tiny bob in time
        val bob = if (np.playing) sin(now / 1000f * 2f * PI.toFloat() / 2.4f) * dp(2f) else 0f
        val pop = (((now - trackAt) / 380f).coerceIn(0f, 1f)).let { if (trackAt == 0L) 1f else easeOutBack(it) }
        c.save()
        c.translate(0f, bob)
        c.scale(0.85f + 0.15f * pop, 0.85f + 0.15f * pop, artR.centerX(), artR.centerY())
        p.reset(); p.isAntiAlias = true; p.color = if (pal.dark) 0x80000000.toInt() else 0x40203040
        tmp.set(artR); tmp.offset(0f, dp(5f)); c.drawRoundRect(tmp, dp(10f), dp(10f), p)
        if (art != null) {
            p.color = Color.BLACK
            val sh = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = android.graphics.Matrix()
            val sc = maxOf(artR.width() / art.width, artR.height() / art.height)
            m.setScale(sc, sc); m.postTranslate(artR.centerX() - art.width * sc / 2, artR.centerY() - art.height * sc / 2)
            sh.setLocalMatrix(m); p.shader = sh
            c.drawRoundRect(artR, dp(10f), dp(10f), p); p.shader = null
        } else {
            p.color = Color.BLACK; p.shader = LinearGradient(0f, artR.top, 0f, artR.bottom, Style.mix(col, Color.WHITE, 0.25f), Style.mix(col, Color.BLACK, 0.3f), Shader.TileMode.CLAMP)
            c.drawRoundRect(artR, dp(10f), dp(10f), p); p.shader = null
            Glyphs.draw(c, Glyphs.MUSIC, artR.centerX(), artR.centerY(), artR.width() * 0.45f, Color.WHITE, col)
        }
        // sheen
        p.color = Color.BLACK; p.shader = LinearGradient(artR.left, artR.top, artR.right, artR.bottom, intArrayOf(0x30FFFFFF, 0x00FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(artR, dp(10f), dp(10f), p); p.shader = null
        c.restore()

        // title / artist / app
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        tp.typeface = fontBold; tp.textSize = dp(21f); tp.color = pal.text
        c.drawText(ellipsize(title, textTop.width()), textTop.centerX(), textTop.top + dp(20f), tp)
        tp.typeface = fontReg; tp.textSize = dp(15f); tp.color = pal.subtext
        val sub = listOf(np.artist, np.album).filter { it.isNotBlank() }.joinToString("  ·  ")
        c.drawText(ellipsize(sub, textTop.width()), textTop.centerX(), textTop.top + dp(42f), tp)
        tp.textSize = dp(12f); tp.color = Style.alpha(pal.subtext, 0.85f)
        c.drawText(np.appName(), textTop.centerX(), textTop.top + dp(62f), tp)

        // progress
        val d = np.duration
        val pos = if (sliding == S_SEEK && seekPreview >= 0f) (seekPreview * d).toLong() else np.position()
        val f = if (d > 0) pos / d.toFloat() else 0f
        p.reset(); p.isAntiAlias = true; p.color = Style.alpha(pal.text, 0.15f)
        c.drawRoundRect(barTop, barTop.height() / 2, barTop.height() / 2, p)
        if (d > 0) {
            p.color = col
            tmp.set(barTop.left, barTop.top, barTop.left + barTop.width() * f, barTop.bottom)
            c.drawRoundRect(tmp, barTop.height() / 2, barTop.height() / 2, p)
            p.color = Color.WHITE; c.drawCircle(tmp.right, barTop.centerY(), dp(6f), p)
            p.color = col; c.drawCircle(tmp.right, barTop.centerY(), dp(3.5f), p)
            tp.reset(); tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(12f); tp.color = pal.subtext
            tp.textAlign = Paint.Align.LEFT; c.drawText(fmt(pos), barTop.left, barTop.bottom + dp(17f), tp)
            tp.textAlign = Paint.Align.RIGHT; c.drawText(fmt(d), barTop.right, barTop.bottom + dp(17f), tp)
        }
    }

    private fun ellipsize(s: String, w: Float): String {
        if (tp.measureText(s) <= w) return s
        var t = s
        while (t.isNotEmpty() && tp.measureText("$t…") > w) t = t.dropLast(1)
        return "$t…"
    }

    private fun drawRecord(c: Canvas, cx: Float, cy: Float, r: Float, col: Int, art: Bitmap?) {
        p.reset(); p.isAntiAlias = true
        p.color = 0x55000000; c.drawCircle(cx, cy + dp(4f), r, p)
        p.color = 0xFF16181C.toInt(); c.drawCircle(cx, cy, r, p)
        // grooves
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, dp(0.7f))
        var gr = r * 0.95f
        var i = 0
        while (gr > r * 0.4f) { p.color = if (i % 2 == 0) 0x22FFFFFF else 0x14000000; c.drawCircle(cx, cy, gr, p); gr -= dp(2.6f); i++ }
        p.style = Paint.Style.FILL
        // shine that turns with the record
        c.save(); c.rotate(spin, cx, cy)
        p.color = Color.BLACK
        p.shader = android.graphics.SweepGradient(cx, cy, intArrayOf(0x00FFFFFF, 0x26FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x26FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.12f, 0.25f, 0.5f, 0.62f, 0.75f))
        c.drawCircle(cx, cy, r, p); p.shader = null
        // label
        p.color = Style.mix(col, Color.WHITE, 0.1f); c.drawCircle(cx, cy, r * 0.36f, p)
        if (art != null) {
            val sh = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = android.graphics.Matrix(); val lr = r * 0.34f
            val sc = 2 * lr / minOf(art.width, art.height)
            m.setScale(sc, sc); m.postTranslate(cx - art.width * sc / 2, cy - art.height * sc / 2)
            sh.setLocalMatrix(m); p.shader = sh; p.alpha = 210
            c.drawCircle(cx, cy, lr, p); p.shader = null; p.alpha = 255
        }
        p.color = 0xFFE8E8E8.toInt(); c.drawCircle(cx, cy, r * 0.05f, p)
        p.color = 0xFF16181C.toInt(); c.drawCircle(cx, cy, r * 0.025f, p)
        c.restore()
    }

    private fun drawEmptyTop(c: Canvas) {
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER
        drawRecord(c, stage.centerX(), stage.centerY() - dp(20f), minOf(stage.width(), stage.height()) * 0.28f, pal.accent, null)
        tp.typeface = fontBold; tp.textSize = dp(20f); tp.color = pal.text
        c.drawText(if (np.allowed) "Nothing playing" else "Music needs notification access", stage.centerX(), stage.bottom - dp(60f), tp)
        tp.typeface = fontReg; tp.textSize = dp(14f); tp.color = pal.subtext
        c.drawText(if (np.allowed) "Play something in Spotify or any music app" else "The same access the lock screen uses", stage.centerX(), stage.bottom - dp(36f), tp)
    }

    // ---------------------------------------------------------------- bottom screen

    override fun drawBottomContent(c: Canvas, now: Long) {
        val col = np.artColor
        val has = np.title != null
        drawEq(c, now, col, has && np.playing)
        if (!has) {
            drawPill(c, emptyBtn, if (np.allowed) "Open a music app" else "Allow access", press == B_APP, pal.accent)
            return
        }
        // seek bar (bottom screen, draggable)
        drawSlider(c, seekR, if (sliding == S_SEEK && seekPreview >= 0f) seekPreview else (np.duration.takeIf { it > 0 }?.let { np.position() / it.toFloat() } ?: 0f), col)

        // transport
        val ink = Style.mix(col, 0xFF2A2F36.toInt(), 0.55f)
        drawRound(c, btn[B_PREV], Glyphs.PREV, press == B_PREV, ink, false)
        drawRound(c, btn[B_NEXT], Glyphs.NEXT, press == B_NEXT, ink, false)
        drawRound(c, btn[B_PLAY], if (np.playing) Glyphs.PAUSE else Glyphs.PLAY, press == B_PLAY, col, true)

        // volume
        Glyphs.draw(c, Glyphs.SPEAKER, botScreen.left + dp(40f), volR.centerY(), dp(22f), pal.glyph, pal.botB)
        drawSlider(c, volR, host.volume(), pal.accent)

        drawPill(c, btn[B_APP], "Open " + np.appName(), press == B_APP, Style.mix(pal.btnTop, pal.btnBot, 0.5f), dark = !pal.dark)
    }

    /** Decorative bars that dance while music plays and settle when it stops. */
    private fun drawEq(c: Canvas, now: Long, col: Int, playing: Boolean) {
        val n = 22
        val gap = dp(4f)
        val bw = (eq.width() - gap * (n - 1)) / n
        val t = now / 1000f
        p.reset(); p.isAntiAlias = true
        for (i in 0 until n) {
            val ph = i * 0.7f
            val v = if (playing) (0.25f + 0.75f * (0.5f + 0.5f * sin(t * (3.1f + (i % 5) * 0.9f) + ph)) * (0.55f + 0.45f * sin(t * 1.3f + i * 0.31f).let { abs(it) }))
                    else 0.08f
            val h = eq.height() * v.coerceIn(0.06f, 1f)
            val x = eq.left + i * (bw + gap)
            p.color = Color.BLACK
            p.shader = LinearGradient(0f, eq.bottom - h, 0f, eq.bottom, Style.mix(col, Color.WHITE, 0.35f), Style.alpha(col, 0.55f), Shader.TileMode.CLAMP)
            tmp.set(x, eq.bottom - h, x + bw, eq.bottom); c.drawRoundRect(tmp, bw / 2, bw / 2, p)
            p.shader = null
        }
    }

    private fun drawSlider(c: Canvas, r: RectF, v: Float, col: Int) {
        p.reset(); p.isAntiAlias = true
        p.color = Style.alpha(pal.glyph, 0.18f); c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
        p.color = col; tmp.set(r.left, r.top, r.left + r.width() * v.coerceIn(0f, 1f), r.bottom); c.drawRoundRect(tmp, r.height() / 2, r.height() / 2, p)
        val kx = tmp.right
        p.color = if (pal.dark) 0x66000000 else 0x33000000; c.drawCircle(kx, r.centerY() + dp(1.5f), dp(11f), p)
        p.color = Color.WHITE; c.drawCircle(kx, r.centerY(), dp(11f), p)
        p.color = col; c.drawCircle(kx, r.centerY(), dp(5f), p)
    }

    private fun drawRound(c: Canvas, r: RectF, glyph: Int, pressed: Boolean, col: Int, filled: Boolean) {
        c.save()
        if (pressed) c.scale(0.92f, 0.92f, r.centerX(), r.centerY())
        p.reset(); p.isAntiAlias = true
        p.color = if (pal.dark) 0x66000000 else 0x2A203040; c.drawCircle(r.centerX(), r.centerY() + dp(3f), r.width() / 2, p)
        p.color = Color.WHITE; c.drawCircle(r.centerX(), r.centerY(), r.width() / 2, p)
        if (filled) {
            p.color = Color.BLACK; p.shader = LinearGradient(0f, r.top, 0f, r.bottom, Style.mix(col, Color.WHITE, 0.2f), Style.mix(col, Color.BLACK, 0.15f), Shader.TileMode.CLAMP)
            c.drawCircle(r.centerX(), r.centerY(), r.width() / 2 - dp(5f), p); p.shader = null
            Glyphs.draw(c, glyph, r.centerX(), r.centerY(), r.width() * 0.42f, Color.WHITE, col)
        } else {
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(3f); p.color = Style.alpha(col, 0.25f)
            c.drawCircle(r.centerX(), r.centerY(), r.width() / 2 - dp(5f), p); p.style = Paint.Style.FILL
            Glyphs.draw(c, glyph, r.centerX(), r.centerY(), r.width() * 0.42f, col, Color.WHITE)
        }
        c.restore()
    }

    private fun drawPill(c: Canvas, r: RectF, text: String, pressed: Boolean, col: Int, dark: Boolean = false) {
        p.reset(); p.isAntiAlias = true
        p.color = if (pal.dark) 0x55000000 else 0x22000000; tmp.set(r); tmp.offset(0f, dp(2f)); c.drawRoundRect(tmp, r.height() / 2, r.height() / 2, p)
        p.color = if (pressed) Style.mix(col, Color.BLACK, 0.12f) else col; c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
        tp.reset(); tp.isAntiAlias = true; tp.textAlign = Paint.Align.CENTER; tp.typeface = fontBold; tp.textSize = dp(15f)
        tp.color = if (dark) pal.text else Color.WHITE
        c.drawText(ellipsize(text, r.width() - dp(24f)), r.centerX(), r.centerY() + dp(5.3f), tp)
    }

    // ---------------------------------------------------------------- touch

    private fun hit(x: Float, y: Float): Int {
        if (np.title == null) { tmp.set(emptyBtn); return if (tmp.contains(x, y)) B_APP else -1 }
        for (i in 0 until 4) { tmp.set(btn[i]); tmp.inset(-dp(6f), -dp(6f)); if (tmp.contains(x, y)) return i }
        tmp.set(seekR); tmp.inset(-dp(4f), -dp(18f)); if (tmp.contains(x, y)) return S_SEEK
        tmp.set(volR); tmp.inset(-dp(4f), -dp(18f)); if (tmp.contains(x, y)) return S_VOL
        return -1
    }

    private fun slideTo(id: Int, x: Float) {
        val r = if (id == S_SEEK) seekR else volR
        val v = ((x - r.left) / r.width()).coerceIn(0f, 1f)
        if (id == S_SEEK) seekPreview = v else host.setVolume(v)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                press = -1; sliding = -1; pressedButton = -1
                val sb = shellButtonAt(x, y)
                val h = hit(x, y)
                when {
                    sb >= 0 -> pressedButton = sb
                    h == S_SEEK || h == S_VOL -> { sliding = h; slideTo(h, x) }
                    h >= 0 -> press = h
                }
                if (sb >= 0 || h >= 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            MotionEvent.ACTION_MOVE -> {
                if (sliding >= 0) slideTo(sliding, x)
                else if (press >= 0 && hit(x, y) != press) press = -1
                else if (pressedButton >= 0 && shellButtonAt(x, y) != pressedButton) pressedButton = -1
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val up = e.actionMasked == MotionEvent.ACTION_UP
                if (sliding == S_SEEK && up && seekPreview >= 0f && np.duration > 0) np.seek((seekPreview * np.duration).toLong())
                if (up && press >= 0) act(press)
                if (up && pressedButton >= 0) shell(pressedButton)
                press = -1; sliding = -1; seekPreview = -1f; pressedButton = -1
            }
        }
        invalidate()
        return true
    }

    private fun act(id: Int) {
        host.sfx(Sfx.BUTTON)
        when (id) {
            B_PLAY -> np.playPause()
            B_PREV -> np.prev()
            B_NEXT -> np.next()
            B_APP -> when {
                !np.allowed -> host.allowAccess()
                np.title == null -> host.openMusicApp()
                else -> np.openApp()
            }
        }
    }

    private fun shell(id: Int) {
        when (id) {
            B_SELECT -> { host.sfx(Sfx.BUTTON); np.prev() }
            B_START -> { host.sfx(Sfx.BUTTON); np.next() }
            B_HOME -> { host.sfx(Sfx.BACK); host.close() }
        }
    }
}
