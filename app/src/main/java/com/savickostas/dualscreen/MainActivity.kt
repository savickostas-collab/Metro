package com.savickostas.dualscreen

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val prefs by lazy { getSharedPreferences("dualscreen", MODE_PRIVATE) }
    private val launcherApps by lazy { getSystemService(LauncherApps::class.java) }
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var root: LinearLayout
    private lateinit var topScreen: FrameLayout
    private lateinit var bottomScreen: LinearLayout
    private lateinit var hinge: View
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
        hinge = findViewById(R.id.hinge)
        grid = findViewById(R.id.grid)
        idleView = findViewById(R.id.idleView)
        selectedView = findViewById(R.id.selectedView)
        selectedIcon = findViewById(R.id.selectedIcon)
        selectedLabel = findViewById(R.id.selectedLabel)
        batteryText = findViewById(R.id.battery)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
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
        super.onDestroy()
    }

    // ---------- apps ----------

    private fun reloadApps() {
        io.execute {
            val apps = try { AppLoader.load(this) } catch (e: Exception) { emptyList() }
            main.post {
                adapter.apps = apps
                // Keep the selection if the app still exists.
                val key = selected?.key
                select(apps.firstOrNull { it.key == key })
            }
        }
    }

    private fun onAppTapped(app: AppEntry) {
        if (selected?.key == app.key) launch(app) else select(app)
    }

    private fun select(app: AppEntry?) {
        selected = app
        adapter.selectedKey = app?.key
        if (app == null) {
            selectedView.visibility = View.GONE
            idleView.visibility = View.VISIBLE
        } else {
            selectedIcon.setImageDrawable(app.icon)
            selectedLabel.text = app.label
            idleView.visibility = View.GONE
            selectedView.visibility = View.VISIBLE
            selectedView.alpha = 0f
            selectedView.scaleX = 0.92f
            selectedView.scaleY = 0.92f
            selectedView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).start()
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

    // ---------- settings & themes ----------

    private fun showSettings() {
        val names = Themes.all.map { it.name }.toTypedArray()
        val current = Themes.all.indexOf(theme)
        AlertDialog.Builder(this)
            .setTitle(R.string.theme)
            .setSingleChoiceItems(names, current) { dialog, which ->
                theme = Themes.all[which]
                prefs.edit().putString("theme", theme.name).apply()
                applyTheme()
                dialog.dismiss()
            }
            .setPositiveButton(R.string.set_default) { _, _ ->
                startActivitySafely(Intent(Settings.ACTION_HOME_SETTINGS))
            }
            .setNeutralButton(R.string.system_settings) { _, _ ->
                startActivitySafely(Intent(Settings.ACTION_SETTINGS))
            }
            .show()
    }

    private fun startActivitySafely(intent: Intent) {
        try { startActivity(intent) } catch (_: Exception) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyTheme() {
        val d = resources.displayMetrics.density
        val t = theme

        root.setBackgroundColor(t.body)
        window.statusBarColor = t.body
        window.navigationBarColor = t.body
        WindowCompat.getInsetsController(window, root).apply {
            val lightBody = isLightColor(t.body)
            isAppearanceLightStatusBars = lightBody
            isAppearanceLightNavigationBars = lightBody
        }

        fun screen() = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(t.screenTop, t.screenBottom),
        ).apply {
            cornerRadius = 18 * d
            setStroke((3 * d).toInt(), t.bezel)
        }
        topScreen.background = screen()
        bottomScreen.background = screen()

        hinge.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.hinge, darken(t.hinge), t.hinge),
        ).apply { cornerRadius = 7 * d }

        listOf<TextView>(
            findViewById(R.id.dateClock), batteryText, findViewById<TextClock>(R.id.bigClock), selectedLabel,
        ).forEach { it.setTextColor(t.text) }
        listOf<TextView>(findViewById(R.id.idleHint), findViewById(R.id.selectedHint))
            .forEach { it.setTextColor(t.subText) }

        listOf<ImageButton>(findViewById(R.id.settingsButton), findViewById(R.id.zoomIn), findViewById(R.id.zoomOut))
            .forEach { b ->
                b.imageTintList = ColorStateList.valueOf(t.accent)
                b.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(t.tile)
                    setStroke((1 * d).toInt(), t.tileStroke)
                }
            }

        adapter.theme = t
    }

    private fun isLightColor(color: Int): Boolean {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (0.299 * r + 0.587 * g + 0.114 * b) > 150
    }

    private fun darken(color: Int): Int {
        val r = (((color shr 16) and 0xFF) * 0.7).toInt()
        val g = (((color shr 8) and 0xFF) * 0.7).toInt()
        val b = ((color and 0xFF) * 0.7).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
