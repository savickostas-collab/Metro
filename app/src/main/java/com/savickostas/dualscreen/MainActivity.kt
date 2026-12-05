package com.savickostas.dualscreen

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val prefs by lazy { getSharedPreferences("dualscreen", MODE_PRIVATE) }
    private val launcherApps by lazy { getSystemService(LauncherApps::class.java) }
    private val io = Executors.newSingleThreadExecutor()
    private val net = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var root: LinearLayout
    private lateinit var topScreen: FrameLayout
    private lateinit var bottomScreen: LinearLayout
    private lateinit var divider: View
    private lateinit var backdrop: ImageView
    private lateinit var statusRow: View
    private lateinit var grid: RecyclerView
    private lateinit var layoutManager: GridLayoutManager
    private lateinit var adapter: AppGridAdapter

    private lateinit var idleView: View
    private lateinit var selectedView: View
    private lateinit var selectedIcon: ImageView
    private lateinit var selectedLabel: TextView
    private lateinit var batteryText: TextView

    private var theme: DsTheme = Themes.all.first()
    private var selected: AppEntry? = null
    private var updateBusy = false

    // Zoom = how many rows of icons fit on the bottom screen.
    private val rowOptions = intArrayOf(1, 2, 3, 4, 5, 6)
    private var rowIndex = 2

    private val appsChanged = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = reloadApps()
        override fun onPackageAdded(packageName: String, user: UserHandle) = reloadApps()
        override fun onPackageChanged(packageName: String, user: UserHandle) = reloadApps()
        override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = reloadApps()
        override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = reloadApps()
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = showBattery(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        root = findViewById(R.id.root)
        topScreen = findViewById(R.id.topScreen)
        bottomScreen = findViewById(R.id.bottomScreen)
        divider = findViewById(R.id.divider)
        backdrop = findViewById(R.id.backdrop)
        statusRow = findViewById(R.id.statusRow)
        grid = findViewById(R.id.grid)
        idleView = findViewById(R.id.idleView)
        selectedView = findViewById(R.id.selectedView)
        selectedIcon = findViewById(R.id.selectedIcon)
        selectedLabel = findViewById(R.id.selectedLabel)
        batteryText = findViewById(R.id.battery)

        // Draw behind the status/nav bars; the top screen's colours run up under the clock.
        val d = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            statusRow.setPadding((20 * d).toInt() + bars.left, (10 * d).toInt() + bars.top, (20 * d).toInt() + bars.right, 0)
            topScreen.setPadding(bars.left, 0, bars.right, 0)
            bottomScreen.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        if (Build.VERSION.SDK_INT >= 31) {
            backdrop.setRenderEffect(RenderEffect.createBlurEffect(90f, 90f, Shader.TileMode.CLAMP))
        }

        theme = Themes.byName(prefs.getString("theme", null))
        rowIndex = prefs.getInt("rowIndex", 2).coerceIn(rowOptions.indices)

        adapter = AppGridAdapter(onTap = ::onAppTapped, onLongPress = ::openAppInfo)
        layoutManager = GridLayoutManager(this, rowOptions[rowIndex], RecyclerView.HORIZONTAL, false)
        grid.layoutManager = layoutManager
        grid.adapter = adapter
        grid.itemAnimator = null
        grid.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) grid.post { updateTileSize() }
        }

        selectedIcon.setOnClickListener { selected?.let(::launch) }
        findViewById<ImageButton>(R.id.settingsButton).setOnClickListener { showSettings() }
        findViewById<ImageButton>(R.id.zoomIn).setOnClickListener { changeZoom(-1) }   // fewer rows = bigger icons
        findViewById<ImageButton>(R.id.zoomOut).setOnClickListener { changeZoom(+1) }  // more rows = smaller icons

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // A launcher never closes on back; just clear the selection and scroll home.
                select(null)
                grid.smoothScrollToPosition(0)
            }
        })

        launcherApps.registerCallback(appsChanged, main)
        applyTheme()
        reloadApps()
        maybeAutoCheckForUpdate()
    }

    override fun onResume() {
        super.onResume()
        val sticky = ContextCompat.registerReceiver(
            this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sticky?.let(::showBattery)
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(batteryReceiver)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Pressing Home while already home: clear selection and go back to the first page.
        select(null)
        grid.smoothScrollToPosition(0)
    }

    override fun onDestroy() {
        launcherApps.unregisterCallback(appsChanged)
        io.shutdownNow()
        net.shutdownNow()
        super.onDestroy()
    }

    // ---------- apps ----------

    private fun reloadApps() {
        io.execute {
            val apps = try { AppLoader.load(this) } catch (e: Exception) { emptyList() }
            main.post {
                adapter.apps = apps
                val key = selected?.key
                select(apps.firstOrNull { it.key == key }, animate = false)
            }
        }
    }

    private fun onAppTapped(app: AppEntry) {
        if (selected?.key == app.key) launch(app) else select(app)
    }

    private fun select(app: AppEntry?, animate: Boolean = true) {
        selected = app
        adapter.selectedKey = app?.key
        val dur = if (animate) 180L else 0L
        if (app == null) {
            backdrop.animate().alpha(0f).setDuration(dur).start()
            selectedView.visibility = View.GONE
            idleView.visibility = View.VISIBLE
            idleView.alpha = 0f
            idleView.animate().alpha(1f).setDuration(dur).start()
        } else {
            selectedIcon.setImageDrawable(app.icon)
            selectedLabel.text = app.label
            if (Build.VERSION.SDK_INT >= 31) {
                backdrop.setImageDrawable(app.icon.constantState?.newDrawable()?.mutate() ?: app.icon)
                backdrop.animate().alpha(if (theme.isLight) 0.55f else 0.45f).setDuration(dur).start()
            }
            idleView.visibility = View.GONE
            selectedView.visibility = View.VISIBLE
            if (animate) {
                selectedView.alpha = 0f
                selectedView.scaleX = 0.9f
                selectedView.scaleY = 0.9f
                selectedView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(dur).start()
            }
        }
    }

    private fun launch(app: AppEntry) {
        try {
            launcherApps.startMainActivity(app.component, app.user, null, null)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.cant_open, app.label), Toast.LENGTH_SHORT).show()
            reloadApps()
        }
    }

    private fun openAppInfo(app: AppEntry) {
        try {
            launcherApps.startAppDetailsActivity(app.component, app.user, null, null)
        } catch (_: Exception) { }
    }

    // ---------- zoom ----------

    private fun changeZoom(delta: Int) {
        val next = (rowIndex + delta).coerceIn(rowOptions.indices)
        if (next == rowIndex) return
        rowIndex = next
        prefs.edit().putInt("rowIndex", rowIndex).apply()
        layoutManager.spanCount = rowOptions[rowIndex]
        updateTileSize()
        selected?.let { sel ->
            adapter.apps.indexOfFirst { it.key == sel.key }.takeIf { it >= 0 }?.let(grid::scrollToPosition)
        }
    }

    private fun updateTileSize() {
        val h = grid.height - grid.paddingTop - grid.paddingBottom
        if (h <= 0) return
        adapter.tileSize = h / rowOptions[rowIndex]
    }

    // ---------- battery ----------

    private fun showBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        val pct = level * 100 / scale
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        batteryText.text = if (charging) getString(R.string.battery_charging, pct)
        else getString(R.string.battery, pct)
    }

    // ---------- settings ----------

    private fun showSettings() {
        val items = arrayOf(
            getString(R.string.theme),
            getString(R.string.check_updates),
            getString(R.string.set_default),
            getString(R.string.system_settings),
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.settings_title, versionName()))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showThemePicker()
                    1 -> checkForUpdate(manual = true)
                    2 -> startActivitySafely(Intent(Settings.ACTION_HOME_SETTINGS))
                    3 -> startActivitySafely(Intent(Settings.ACTION_SETTINGS))
                }
            }
            .show()
    }

    private fun showThemePicker() {
        val names = Themes.all.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.theme)
            .setSingleChoiceItems(names, Themes.all.indexOf(theme)) { dialog, which ->
                theme = Themes.all[which]
                prefs.edit().putString("theme", theme.name).apply()
                applyTheme()
                select(selected, animate = false)
                dialog.dismiss()
            }
            .show()
    }

    private fun startActivitySafely(intent: Intent) {
        try { startActivity(intent) } catch (_: Exception) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- updates ----------

    private fun versionCode(): Long =
        packageManager.getPackageInfo(packageName, 0).let {
            if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()
        }

    private fun versionName(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"

    /** Quietly checks at most once every 6 hours when the launcher starts. */
    private fun maybeAutoCheckForUpdate() {
        val last = prefs.getLong("lastUpdateCheck", 0)
        if (System.currentTimeMillis() - last < 6 * 60 * 60 * 1000L) return
        checkForUpdate(manual = false)
    }

    private fun checkForUpdate(manual: Boolean) {
        if (updateBusy) return
        updateBusy = true
        if (manual) Toast.makeText(this, R.string.checking_updates, Toast.LENGTH_SHORT).show()
        net.execute {
            val release = try { Updater.fetchLatest() } catch (_: Exception) { null }
            main.post {
                updateBusy = false
                if (isFinishing || isDestroyed) return@post
                prefs.edit().putLong("lastUpdateCheck", System.currentTimeMillis()).apply()
                when {
                    release == null ->
                        if (manual) Toast.makeText(this, R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                    release.versionCode <= versionCode() ->
                        if (manual) Toast.makeText(this, R.string.up_to_date, Toast.LENGTH_SHORT).show()
                    else -> offerUpdate(release)
                }
            }
        }
    }

    private fun offerUpdate(release: Updater.Release) {
        val notes = release.notes.trim().take(600)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_available, release.versionCode))
            .setMessage(notes.ifEmpty { getString(R.string.update_default_notes) })
            .setPositiveButton(R.string.update_now) { _, _ -> startUpdate(release) }
            .setNegativeButton(R.string.later, null)
            .show()
    }

    private fun startUpdate(release: Updater.Release) {
        // Android needs a one-time "allow this app to install apps" switch.
        if (!packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.allow_installs_title)
                .setMessage(R.string.allow_installs_message)
                .setPositiveButton(R.string.open_settings) { _, _ ->
                    startActivitySafely(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
                    )
                }
                .setNegativeButton(R.string.later, null)
                .show()
            return
        }

        val progressText = TextView(this).apply {
            val p = (24 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
            text = getString(R.string.downloading, 0)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.updating)
            .setView(progressText)
            .setCancelable(false)
            .show()

        updateBusy = true
        net.execute {
            val apk = File(cacheDir, "update.apk")
            try {
                Updater.download(release.apkUrl, apk) { pct ->
                    main.post { progressText.text = getString(R.string.downloading, pct) }
                }
                main.post { progressText.text = getString(R.string.installing) }
                Updater.install(this, apk)
                main.post { updateBusy = false; dialog.dismiss() }
            } catch (e: Exception) {
                main.post {
                    updateBusy = false
                    dialog.dismiss()
                    Toast.makeText(this, getString(R.string.update_failed, e.message ?: "?"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------- theming ----------

    private fun applyTheme() {
        val d = resources.displayMetrics.density
        val t = theme

        topScreen.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(t.screenTop, t.screenBottom),
        )
        bottomScreen.background = DotPatternDrawable(
            top = ColorUtils.blendARGB(t.screenTop, t.screenBottom, 0.35f),
            bottom = t.screenBottom,
            dotColor = ColorUtils.setAlphaComponent(t.tileStroke, if (t.isLight) 140 else 110),
            spacing = 18 * d,
            radius = 1.6f * d,
        )
        root.setBackgroundColor(t.screenBottom)

        divider.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ColorUtils.setAlphaComponent(t.bezel, 70),
                ColorUtils.setAlphaComponent(t.bezel, 200),
                ColorUtils.setAlphaComponent(t.bezel, 70),
            ),
        )

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = ColorUtils.calculateLuminance(t.screenTop) > 0.5
            isAppearanceLightNavigationBars = ColorUtils.calculateLuminance(t.screenBottom) > 0.5
        }

        listOf<TextView>(
            findViewById(R.id.dateClock), batteryText, findViewById<TextClock>(R.id.bigClock), selectedLabel,
        ).forEach { it.setTextColor(t.text) }
        listOf<TextView>(findViewById(R.id.idleHint), findViewById(R.id.selectedHint))
            .forEach { it.setTextColor(t.subText) }

        val pillColor = ColorUtils.setAlphaComponent(t.tile, 215)
        findViewById<ImageButton>(R.id.settingsButton).apply {
            imageTintList = ColorStateList.valueOf(t.accent)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pillColor) }
            elevation = 2 * d
        }
        findViewById<View>(R.id.zoomPill).apply {
            background = GradientDrawable().apply { cornerRadius = 19 * d; setColor(pillColor) }
            elevation = 2 * d
        }
        findViewById<View>(R.id.zoomDivider).setBackgroundColor(t.tileStroke)
        listOf<ImageButton>(findViewById(R.id.zoomIn), findViewById(R.id.zoomOut))
            .forEach { it.imageTintList = ColorStateList.valueOf(t.accent) }

        adapter.theme = t
    }
}
