package com.kosta.clamshell

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.pm.LauncherApps
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Toast
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class HomeActivity : Activity(), HomeView.Host {

    private lateinit var view: HomeView
    private lateinit var prefs: Prefs
    private lateinit var repo: AppRepository
    private lateinit var sounds: SoundBank
    private lateinit var launcherApps: LauncherApps
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val bg = Executors.newSingleThreadExecutor()
    private lateinit var bgm: MusicDeck
    private var theme: HomeTheme = Themes.BUILTIN[0]
    private var themeId: String? = null
    private var isUp = false
    private var loadedIcons = -1
    private var pickingIconFor: String? = null

    private lateinit var status: StatusSource
    private lateinit var controls: Controls

    private var sensorManager: SensorManager? = null
    private var gravity: Sensor? = null
    private val base = FloatArray(3)
    private var baseInit = false

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        repo = AppRepository(this)
        controls = Controls(this)
        controls.onPrefsChanged = { applyPrefs(); if (prefs.music) startMusic() else bgm.pause() }
        sounds = SoundBank(this)
        bgm = MusicDeck(this)
        launcherApps = getSystemService(LauncherApps::class.java)

        window.setDecorFitsSystemWindows(false)
        view = HomeView(this, this)
        setContentView(view)
        view.setOnApplyWindowInsetsListener { _, ins ->
            val top = maxOf(
                ins.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
                ins.displayCutout?.safeInsetTop ?: 0
            )
            val bottom = ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            view.setInsets(top, bottom)
            ins
        }

        applyPrefs()
        reloadApps()
        launcherApps.registerCallback(appsCallback, main)

        status = StatusSource(this, view)
        status.onPush = { view.notifCount = notifCount() }
        status.start()
        sensorManager = getSystemService(SensorManager::class.java)
        gravity = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    }

    override fun onResume() {
        super.onResume()
        isUp = true
        applyPrefs()
        if (!prefs.layoutInitialized || prefs.iconsVersion != loadedIcons) reloadApps()
        hideStatusBar()
        status.push()
        startSensors()
        view.setRunning(true)
        view.onReturn()
        startMusic()
        main.postDelayed(musicRetry, 800); main.postDelayed(musicRetry, 2000); main.postDelayed(musicRetry, 4000)
        runCatching { getSystemService(AudioManager::class.java).registerAudioPlaybackCallback(playbackWatch, main) }
        maybeCheckForUpdate()
    }

    override fun onPause() {
        super.onPause()
        isUp = false
        controls.stop()
        main.removeCallbacks(musicRetry)
        runCatching { getSystemService(AudioManager::class.java).unregisterAudioPlaybackCallback(playbackWatch) }
        view.setRunning(false)
        stopSensors()
        bgm.pause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideStatusBar()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isUp && Intent.ACTION_MAIN == intent.action) view.homePressed()
    }

    @Deprecated("Deprecated in Java")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() {
        view.handleBack()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPrefs()
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { launcherApps.unregisterCallback(appsCallback) }
        status.stop()
        io.shutdown()
        bg.shutdown()
        bgm.release()
    }

    // ------------------------------------------------------------------ setup helpers

    private fun systemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applyPrefs() {
        val shell = Style.SHELLS[prefs.shell]
        if (prefs.themeId != themeId) {
            theme = Themes.resolve(this, prefs.themeId)
            themeId = prefs.themeId
            if (theme.id != prefs.themeId) { prefs.themeId = theme.id; themeId = theme.id }
        }
        view.setTopSize(prefs.topSize)
        view.applySettings(shell, theme, systemDark(), prefs.tilt, prefs.oneTap, prefs.rows)
        view.depth3d = prefs.depth3d / 100f
        view.updateAvailable = prefs.latestSeen > Updater.currentVersion(this)
        bgm.setVolume(prefs.musicVolume / 100f * 0.8f)
        sounds.enabled = prefs.sounds
        sounds.setOverrides(SfxPacks.resolve(this, theme, prefs.themeSfx))
        window.insetsController?.setSystemBarsAppearance(
            if (shell.isLight) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS or WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS or WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
        )
        if (isUp) startSensors()
    }

    private fun hideStatusBar() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun iconPx(): Int = (resources.displayMetrics.density * 88f).toInt().coerceIn(96, 256)

    private fun reloadApps() {
        val px = iconPx()
        loadedIcons = prefs.iconsVersion
        io.execute {
            val list = runCatching { repo.load(px) }.getOrDefault(emptyList())
            main.post {
                val map = LinkedHashMap<String, AppEntry>()
                for (a in list) map[a.key] = a
                val slots = SlotLayout.reconcile(prefs.layout, map, prefs.layoutInitialized)
                prefs.layout = slots
                prefs.layoutInitialized = true
                view.setApps(map, slots)
            }
        }
    }

    private fun notifCount(): Int {
        val granted = runCatching {
            getSystemService(android.app.NotificationManager::class.java)
                .isNotificationListenerAccessGranted(android.content.ComponentName(this, NotifService::class.java))
        }.getOrDefault(false)
        return if (granted) NotifService.summary().sumOf { it.second } else -1
    }

    // ------------------------------------------------------------------ music

    private fun otherAudioPlaying(): Boolean = runCatching {
        val am = getSystemService(AudioManager::class.java)
        am.activePlaybackConfigurations.any {
            val u = it.audioAttributes.usage
            u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_VOICE_COMMUNICATION
        } || am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
    }.getOrDefault(false)

    /** Apps often take a moment to let go of their audio after you leave them, so look again shortly. */
    private val musicRetry = Runnable { if (isUp) startMusic() }
    private val playbackWatch = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>) {
            if (!isUp) return
            main.removeCallbacks(musicRetry); main.postDelayed(musicRetry, 300)
        }
    }

    private fun startMusic() {
        val am = getSystemService(AudioManager::class.java)
        if (!prefs.music || am.ringerMode != AudioManager.RINGER_MODE_NORMAL || otherAudioPlaying()) { bgm.pause(); return }
        bgm.setVolume(prefs.musicVolume / 100f * 0.8f)
        bgm.play(MusicChoice.resolve(this, prefs.bgmChoice, theme)) { isUp }
    }

    // ------------------------------------------------------------------ updates

    private fun maybeCheckForUpdate() {
        if (!prefs.autoUpdateCheck) return
        val now = System.currentTimeMillis()
        if (now - prefs.lastUpdateCheck < 6 * 3600_000L) return
        prefs.lastUpdateCheck = now
        bg.execute {
            val rel = runCatching { Updater.fetchLatest() }.getOrNull()
            main.post {
                if (rel != null) prefs.latestSeen = rel.versionCode
                view.updateAvailable = prefs.latestSeen > Updater.currentVersion(this)
            }
        }
    }

    // ------------------------------------------------------------------ tilt (fake 3D)

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val g = e.values
            if (!baseInit) { System.arraycopy(g, 0, base, 0, 3); baseInit = true }
            // slowly re-centre so whatever angle you hold the phone at becomes "neutral"
            for (i in 0..2) base[i] += (g[i] - base[i]) * 0.006f
            val dx = (g[0] - base[0]) / 2.6f
            val dy = (g[1] - base[1]) / 2.6f
            view.setTilt(-dx, dy)
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun startSensors() {
        val sm = sensorManager ?: return
        val s = gravity ?: return
        sm.unregisterListener(sensorListener)
        if (prefs.tilt) { baseInit = false; sm.registerListener(sensorListener, s, SensorManager.SENSOR_DELAY_GAME) }
        else view.setTilt(0f, 0f)
    }

    private fun stopSensors() { sensorManager?.unregisterListener(sensorListener) }

    // ------------------------------------------------------------------ apps callback

    private val appsCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String?, user: UserHandle?) = reloadApps()
        override fun onPackageAdded(packageName: String?, user: UserHandle?) = reloadApps()
        override fun onPackageChanged(packageName: String?, user: UserHandle?) = reloadApps()
        override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = reloadApps()
        override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = reloadApps()
    }

    // ------------------------------------------------------------------ HomeView.Host

    override fun launchApp(app: AppEntry, bounds: Rect) {
        val cn = app.component ?: return
        try {
            val opts = ActivityOptions.makeScaleUpAnimation(view, bounds.left, bounds.top, bounds.width(), bounds.height()).toBundle()
            bgm.pause()
            if (cn.packageName == packageName) startActivity(Intent().setComponent(cn), opts)
            else launcherApps.startMainActivity(cn, app.user, bounds, opts)
        } catch (t: Throwable) {
            Toast.makeText(this, "Couldn't open ${app.label}", Toast.LENGTH_SHORT).show()
            view.onReturn()
        }
    }

    override fun showAppInfo(app: AppEntry, bounds: Rect) {
        val cn = app.component ?: return
        if (cn.packageName == packageName) { Toast.makeText(this, "${app.label} is built into Clamshell", Toast.LENGTH_SHORT).show(); return }
        runCatching { launcherApps.startAppDetailsActivity(cn, app.user, bounds, null) }
    }

    override fun uninstallApp(app: AppEntry) {
        val cn = app.component ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", cn.packageName, null)).apply {
                putExtra(Intent.EXTRA_USER, app.user)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    override fun applet(id: Int) {
        val intent: Intent? = when (id) {
            HomeView.APPLET_QS -> { expandPanel(true); null }
            HomeView.APPLET_NOTIFS -> { expandPanel(false); null }
            HomeView.APPLET_PHONE -> Intent(Intent.ACTION_DIAL)
            HomeView.APPLET_MESSAGES -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            HomeView.APPLET_CONTACTS -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
            HomeView.APPLET_BROWSER -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            HomeView.APPLET_CAMERA -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            HomeView.APPLET_CLOCK -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            HomeView.APPLET_NOTES -> Intent(this, NotesActivity::class.java)
            HomeView.APPLET_MUSIC -> Intent(this, PlayerActivity::class.java)
            else -> null
        }
        intent ?: return
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            Toast.makeText(this, "No app found for that", Toast.LENGTH_SHORT).show()
        }
    }

    override fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    override fun expandNotifications() = expandPanel(false)

    @SuppressLint("WrongConstant")
    private fun expandPanel(quickSettings: Boolean) {
        try {
            val sb = getSystemService("statusbar")
            val m = sb.javaClass.getMethod(if (quickSettings) "expandSettingsPanel" else "expandNotificationsPanel")
            m.invoke(sb)
        } catch (t: Throwable) {
            if (quickSettings) runCatching {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    override fun saveLayout(slots: List<String?>) { prefs.layout = slots }

    override fun saveRows(rows: Int) { prefs.rows = rows }

    override fun sfx(id: Int) = sounds.play(id)

    override fun bannerIcon(app: AppEntry, px: Int): Bitmap? = repo.bannerIcon(app, px)

    override fun hasCustomIcon(app: AppEntry) = CustomIcons.has(this, app.key)

    // control center
    override fun ccState(): CcState { controls.start(); return controls.state() }
    override fun ccTap(id: Int): Boolean = controls.tap(id)
    override fun ccSlide(id: Int, v: Float) = controls.slide(id, v)
    override fun media(): MediaInfo? = controls.media()
    override fun mediaAllowed(): Boolean = controls.mediaAllowed
    override fun mediaAction(id: Int) = controls.mediaAction(id)

    override fun changeIcon(app: AppEntry) {
        if (CustomIcons.has(this, app.key)) {
            CustomIcons.reset(this, app.key)
            prefs.iconsVersion = prefs.iconsVersion + 1
            reloadApps()
            Toast.makeText(this, "${app.label}: normal icon is back", Toast.LENGTH_SHORT).show()
            return
        }
        pickingIconFor = app.key
        val photoPicker = Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        val i = if (photoPicker.resolveActivity(packageManager) != null) photoPicker
                else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION") startActivityForResult(i, REQ_ICON)
        } catch (t: Throwable) {
            pickingIconFor = null
            Toast.makeText(this, "No picture picker found", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_ICON) return
        val key = pickingIconFor; pickingIconFor = null
        val uri = data?.data
        if (resultCode != RESULT_OK || key == null || uri == null) return
        io.execute {
            val ok = CustomIcons.set(this, key, uri)
            main.post {
                if (ok) { prefs.iconsVersion = prefs.iconsVersion + 1; reloadApps() }
                else Toast.makeText(this, "Couldn't use that picture", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private companion object { const val REQ_ICON = 51 }
}
