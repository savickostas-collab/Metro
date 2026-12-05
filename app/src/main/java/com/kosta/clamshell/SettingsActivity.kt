package com.kosta.clamshell

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Settings, in the same visual language as the HOME screen. */
class SettingsActivity : Activity() {

    companion object {
        private const val REQ_IMPORT = 41
        private val previewCache = HashMap<String, Bitmap>()
    }

    private lateinit var prefs: Prefs
    private lateinit var bold: Typeface
    private lateinit var reg: Typeface
    private lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView
    private val accent = 0xFF2AB4F0.toInt()
    private val ink = 0xFF353C43.toInt()
    private val sub = 0xFF7D8690.toInt()

    private var updateStatus: String? = null
    private var updateStatusView: TextView? = null
    private var pendingRelease: Updater.Release? = null
    private var busy = false

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun dpi(v: Float) = dp(v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        bold = runCatching { Typeface.createFromAsset(assets, "fonts/nunito_800.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD)
        reg = runCatching { Typeface.createFromAsset(assets, "fonts/nunito_700.ttf") }.getOrDefault(Typeface.DEFAULT)
        window.setDecorFitsSystemWindows(false)

        scroll = ScrollView(this)
        scroll.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFF5F8FA.toInt(), 0xFFE2E8ED.toInt()))
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.setOnApplyWindowInsetsListener { v, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(0, bars.top, 0, bars.bottom)
            ins
        }
        scroll.clipToPadding = false
        setContentView(scroll)
        val latest = prefs.latestSeen
        if (latest > Updater.currentVersion(this)) updateStatus = "Build $latest is available."
        build()
    }

    private fun systemDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun build() {
        val y = scroll.scrollY
        root.removeAllViews()
        root.setPadding(dpi(16f), dpi(12f), dpi(16f), dpi(24f))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = pill(0xFFFFFFFF.toInt(), 0xFFE6EBEF.toInt(), 0xFFC3CAD1.toInt(), dp(18f))
            setPadding(dpi(18f), dpi(14f), dpi(18f), dpi(14f))
            elevation = dp(2f)
        }
        header.addView(GlyphView(this, Glyphs.GEAR, 0xFF5B656F.toInt()), LinearLayout.LayoutParams(dpi(26f), dpi(26f)))
        header.addView(text("Clamshell Settings", 21f, bold, ink).apply { setPadding(dpi(12f), 0, 0, 0) })
        root.addView(header, lp(bottom = 18f))

        // ---------------------------------------------------------------- themes
        section("Theme")
        val themes = Themes.all(this)
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dpi(4f), dpi(4f), dpi(4f), dpi(4f)) }
        val current = Themes.resolve(this, prefs.themeId).id
        for (t in themes) {
            val card = ThemeCard(this, t, preview(t), t.id == current, bold)
            card.setOnClickListener { prefs.themeId = t.id; build() }
            if (t is ImportedTheme) card.setOnLongClickListener {
                AlertDialog.Builder(this).setTitle(t.name)
                    .setMessage("Delete this imported theme?")
                    .setPositiveButton("Delete") { _, _ ->
                        if (prefs.themeId == t.id) prefs.themeId = "basic"
                        ThemeStore.delete(this, t.id); previewCache.remove(t.id); build()
                    }.setNegativeButton("Cancel", null).show()
                true
            }
            strip.addView(card, LinearLayout.LayoutParams(dpi(112f), dpi(168f)).apply { setMargins(dpi(4f), 0, dpi(4f), 0) })
        }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }
        val themeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        themeBox.addView(hs, lp())
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dpi(10f), 0, 0) }
        row.addView(smallButton("Import 3DS theme", true) { pickThemes() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dpi(6f) })
        row.addView(smallButton("Find themes", false) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://themeplaza.art/themes"))) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dpi(6f) })
        themeBox.addView(row, lp())
        card(themeBox, "Import real 3DS themes: a theme's .zip from Theme Plaza, or its body_LZ.bin together with BGM.bcstm. " +
                "Hold an imported theme to delete it.")

        section("Background music")
        val musicBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        musicBox.addView(segmented(listOf("Music on", "Music off"), if (prefs.music) 0 else 1) { prefs.music = it == 0; build() }, lp())
        val volRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dpi(10f), 0, 0) }
        volRow.addView(text("Volume", 14f, bold, ink), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        volRow.addView(SeekBar(this).apply {
            max = 100; progress = prefs.musicVolume; isEnabled = prefs.music
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) { if (fromUser) prefs.musicVolume = v }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        musicBox.addView(volRow, lp())
        card(musicBox, "Each theme has its own tune; imported themes play their own BGM. Music only plays on the HOME screen, " +
                "stays off when your phone is on silent, and won't play over other music.")

        section("Console color")
        val swatches = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        Style.SHELLS.forEachIndexed { i, s ->
            swatches.addView(SwatchView(this, s, i == prefs.shell) { prefs.shell = i; build() },
                LinearLayout.LayoutParams(0, dpi(40f), 1f).apply { setMargins(dpi(1f), 0, dpi(1f), 0) })
        }
        card(swatches, Style.SHELLS[prefs.shell].name)

        section("Icon rows")
        card(segmented((HomeView.MIN_ROWS..HomeView.MAX_ROWS).map { it.toString() }, prefs.rows - HomeView.MIN_ROWS) {
            prefs.rows = it + HomeView.MIN_ROWS; build()
        }, "You can also pinch the icon grid or use the − / + buttons.")

        section("Opening apps")
        card(segmented(listOf("Tap twice", "Tap once"), if (prefs.oneTap) 1 else 0) { prefs.oneTap = it == 1; build() },
            "Tap twice: the first tap shows the app on the top screen, the second opens it.")

        section("Effects")
        card(segmented(listOf("Sounds on", "Sounds off"), if (prefs.sounds) 0 else 1) { prefs.sounds = it == 0; build() }, null)
        card(segmented(listOf("Tilt 3D on", "Tilt 3D off"), if (prefs.tilt) 0 else 1) { prefs.tilt = it == 0; build() },
            "Tilting the phone shifts the top screen for a fake 3D effect.")

        section("Updates")
        val upBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        upBox.addView(text("Installed: build ${Updater.currentVersion(this)}", 15f, bold, ink), lp())
        updateStatusView = text(updateStatus ?: "Updates come from the clamshell branch of your Metro repo.", 13f, reg, sub).apply {
            setPadding(0, dpi(4f), 0, dpi(10f))
        }
        upBox.addView(updateStatusView, lp())
        val rel = pendingRelease
        if (rel != null && rel.versionCode > Updater.currentVersion(this)) {
            upBox.addView(bigButton("Download & install build ${rel.versionCode}", primary = true) { installUpdate(rel) }, lp(bottom = 8f))
        }
        upBox.addView(bigButton("Check for updates") { checkUpdates() }, lp(bottom = 8f))
        upBox.addView(segmented(listOf("Auto-check on", "Auto-check off"), if (prefs.autoUpdateCheck) 0 else 1) {
            prefs.autoUpdateCheck = it == 0; build()
        }, lp())
        card(upBox, "When a new build is waiting, the little light on the left of the hinge blinks.")

        section("Home app")
        root.addView(bigButton("Set Clamshell as default home") {
            runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        }, lp(bottom = 10f))
        root.addView(bigButton("Sort all icons A–Z") {
            AlertDialog.Builder(this)
                .setMessage("Put every icon back in alphabetical order? Your current arrangement will be lost.")
                .setPositiveButton("Sort") { _, _ -> prefs.resetLayout() }
                .setNegativeButton("Cancel", null).show()
        }, lp(bottom = 10f))
        root.addView(bigButton("Close", primary = true) { finish() }, lp(bottom = 16f))

        root.addView(text("Tips: hold an icon to move it. Drag it up to the top screen for App info or Uninstall. " +
                "Swipe down on either screen for notifications. HOME clears the selection, START opens the selected app, " +
                "SELECT opens this page.", 13f, reg, sub).apply { setLineSpacing(0f, 1.15f); setPadding(dpi(6f), 0, dpi(6f), 0) })
        scroll.post { scroll.scrollTo(0, y) }
    }

    // ------------------------------------------------------------------ theme previews

    private fun preview(t: HomeTheme): Bitmap {
        val key = t.id + (if (t.id == "basic") (if (systemDark()) "d" else "l") else "")
        previewCache[key]?.let { return it }
        val d = resources.displayMetrics.density
        val w = (104 * d).toInt(); val h = (132 * d).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val pal = t.palette(systemDark())
        val topH = (h * 0.42f).toInt()
        val gap = (h * 0.06f).toInt()
        c.drawColor(0xFF2B3038.toInt())
        runCatching {
            val tb = Bitmap.createBitmap(w, topH, Bitmap.Config.ARGB_8888)
            val tc = Canvas(tb)
            t.buildTop(tc, w.toFloat(), topH.toFloat(), pal, d * 0.55f)
            if (t.animatedTop) t.drawTop(tc, RectF(0f, 0f, w.toFloat(), topH.toFloat()), 3.3f, d * 0.55f)
            c.drawBitmap(tb, 0f, 0f, null)
        }
        val by = topH + gap
        val bh = h - by
        runCatching {
            val bb = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888)
            val bc = Canvas(bb)
            t.buildBottom(bc, w.toFloat(), bh.toFloat(), pal, d * 0.55f)
            if (t.animatedBottom) t.drawBottom(bc, RectF(0f, 0f, w.toFloat(), bh.toFloat()), 3.3f, 0f, d * 0.55f)
            // a few icon frames so the palette shows
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val cell = w / 4f
            for (i in 0 until 8) {
                val cx = (i % 4) * cell + cell * 0.12f; val cy = (i / 4) * cell + bh * 0.12f
                val r = RectF(cx, cy, cx + cell * 0.76f, cy + cell * 0.76f)
                p.color = Color.BLACK
                p.shader = LinearGradient(0f, r.top, 0f, r.bottom, pal.frameTop, pal.frameBot, Shader.TileMode.CLAMP)
                bc.drawRoundRect(r, cell * 0.12f, cell * 0.12f, p); p.shader = null
                p.color = if (i == 1) pal.accent else Style.alpha(pal.glyph, 0.25f)
                r.inset(cell * 0.14f, cell * 0.14f); bc.drawRoundRect(r, cell * 0.08f, cell * 0.08f, p)
            }
            c.drawBitmap(bb, 0f, by.toFloat(), null)
        }
        previewCache[key] = b
        return b
    }

    private class ThemeCard(ctx: Context, val theme: HomeTheme, val bmp: Bitmap, val selected: Boolean, val font: Typeface) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val path = Path()
        private var down = false
        init { isClickable = true; isLongClickable = true }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val pad = 4 * d
            val imgR = RectF(pad, pad, width - pad, pad + (width - 2 * pad) * bmp.height / bmp.width)
            if (down) { c.save(); c.scale(0.96f, 0.96f, width / 2f, height / 2f) }
            p.style = Paint.Style.FILL; p.color = Color.WHITE
            p.setShadowLayer(3 * d, 0f, 1 * d, 0x33000000)
            c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 14 * d, 14 * d, p)
            p.clearShadowLayer()
            path.reset(); path.addRoundRect(imgR, 10 * d, 10 * d, Path.Direction.CW)
            c.save(); c.clipPath(path); c.drawBitmap(bmp, null, imgR, p); c.restore()
            if (selected) {
                p.style = Paint.Style.STROKE; p.strokeWidth = 3 * d; p.color = 0xFF2AB4F0.toInt()
                c.drawRoundRect(RectF(1.5f * d, 1.5f * d, width - 1.5f * d, height - 1.5f * d), 13 * d, 13 * d, p)
                p.style = Paint.Style.FILL
            }
            p.color = 0xFF353C43.toInt(); p.typeface = font; p.textSize = 12.5f * d; p.textAlign = Paint.Align.CENTER
            val label = android.text.TextUtils.ellipsize(theme.name, android.text.TextPaint(p), width - 10 * d, android.text.TextUtils.TruncateAt.END).toString()
            c.drawText(label, width / 2f, imgR.bottom + 17 * d, p)
            if (theme is ImportedTheme) {
                p.textSize = 9.5f * d; p.color = 0xFF2AB4F0.toInt()
                c.drawText("3DS THEME", width / 2f, imgR.bottom + 29 * d, p)
            }
            if (down) c.restore()
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { down = true; invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { down = false; invalidate() }
            }
            return super.onTouchEvent(e)
        }
    }

    // ------------------------------------------------------------------ import

    private fun pickThemes() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_IMPORT) }
            .onFailure { Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { cd -> for (k in 0 until cd.itemCount) uris.add(cd.getItemAt(k).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        val dlg = AlertDialog.Builder(this).setMessage("Importing theme…").setCancelable(false).show()
        Thread {
            val r = runCatching { ThemeStore.importUris(this, uris) }.getOrElse { ThemeStore.Result(emptyList(), listOf(it.message ?: "Import failed")) }
            runOnUiThread {
                dlg.dismiss()
                if (r.imported.isNotEmpty()) {
                    prefs.themeId = r.imported.last().id
                    Toast.makeText(this, if (r.imported.size == 1) "Imported “${r.imported[0].name}”" else "Imported ${r.imported.size} themes", Toast.LENGTH_SHORT).show()
                }
                if (r.errors.isNotEmpty()) AlertDialog.Builder(this).setTitle("Some files weren't imported")
                    .setMessage(r.errors.joinToString("\n")).setPositiveButton("OK", null).show()
                build()
            }
        }.start()
    }

    // ------------------------------------------------------------------ updates

    private fun setStatus(s: String) { updateStatus = s; updateStatusView?.text = s }

    private fun checkUpdates() {
        if (busy) return
        busy = true
        setStatus("Checking GitHub…")
        Thread {
            val rel = runCatching { Updater.fetchLatest() }.getOrNull()
            runOnUiThread {
                busy = false
                prefs.lastUpdateCheck = System.currentTimeMillis()
                val cur = Updater.currentVersion(this)
                if (rel == null) setStatus("Couldn't reach GitHub, or no Clamshell build has been published yet.")
                else {
                    prefs.latestSeen = rel.versionCode
                    pendingRelease = rel
                    updateStatus = if (rel.versionCode > cur) "Build ${rel.versionCode} is available." else "You're up to date (newest is build ${rel.versionCode})."
                    build()
                }
            }
        }.start()
    }

    private fun installUpdate(rel: Updater.Release) {
        if (busy) return
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow Clamshell to install apps, then come back and tap again.", Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
            return
        }
        busy = true
        setStatus("Downloading build ${rel.versionCode}…")
        Thread {
            val f = File(cacheDir, "update.apk")
            val ok = runCatching {
                Updater.download(rel.apkUrl, f) { pct -> runOnUiThread { setStatus("Downloading build ${rel.versionCode}… $pct%") } }
                runOnUiThread { setStatus("Installing…") }
                Updater.install(this, f)
            }
            runOnUiThread {
                busy = false
                ok.onFailure { setStatus("Update failed: ${it.message}") }
            }
        }.start()
    }

    // ------------------------------------------------------------------ widgets

    private fun lp(bottom: Float = 0f) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { bottomMargin = dpi(bottom) }

    private fun text(s: String, size: Float, tf: Typeface, color: Int) = TextView(this).apply {
        text = s; textSize = size; typeface = tf; setTextColor(color)
    }

    private fun pill(top: Int, bot: Int, edge: Int, r: Float) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bot)).apply {
        cornerRadius = r; setStroke(dpi(1f), edge)
    }

    private fun section(title: String) {
        root.addView(text(title.uppercase(), 12f, bold, 0xFF6C7782.toInt()).apply {
            letterSpacing = 0.12f; setPadding(dpi(8f), dpi(6f), 0, dpi(6f))
        }, lp())
    }

    private fun card(content: View, note: String?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pill(0xFFFFFFFF.toInt(), 0xFFF2F5F7.toInt(), 0xFFD0D6DC.toInt(), dp(16f))
            setPadding(dpi(12f), dpi(12f), dpi(12f), dpi(12f))
        }
        box.addView(content, lp())
        if (note != null) box.addView(text(note, 12.5f, reg, sub).apply { setPadding(dpi(4f), dpi(8f), dpi(4f), 0) }, lp())
        root.addView(box, lp(bottom = 12f))
    }

    private fun segmented(options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { i, label ->
            val on = i == selected
            val tv = text(label, 14f, bold, if (on) Color.WHITE else ink).apply {
                gravity = Gravity.CENTER
                setPadding(dpi(4f), dpi(10f), dpi(4f), dpi(10f))
                background = if (on) pill(0xFF5CCBF7.toInt(), accent, 0xFF1C93C8.toInt(), dp(12f))
                else pill(0xFFFFFFFF.toInt(), 0xFFE2E7EC.toInt(), 0xFFBAC3CB.toInt(), dp(12f))
                setOnClickListener { onPick(i) }
            }
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dpi(3f), 0, dpi(3f), 0)
            })
        }
        return row
    }

    private fun bigButton(label: String, primary: Boolean = false, onClick: () -> Unit) = text(label, 16f, bold, if (primary) Color.WHITE else ink).apply {
        gravity = Gravity.CENTER
        setPadding(dpi(12f), dpi(15f), dpi(12f), dpi(15f))
        background = if (primary) pill(0xFF5CCBF7.toInt(), accent, 0xFF1C93C8.toInt(), dp(16f))
        else pill(0xFFFFFFFF.toInt(), 0xFFE2E7EC.toInt(), 0xFFBAC3CB.toInt(), dp(16f))
        setOnClickListener { onClick() }
    }

    private fun smallButton(label: String, primary: Boolean, onClick: () -> Unit) = text(label, 14f, bold, if (primary) Color.WHITE else ink).apply {
        gravity = Gravity.CENTER
        setPadding(dpi(8f), dpi(11f), dpi(8f), dpi(11f))
        background = if (primary) pill(0xFF5CCBF7.toInt(), accent, 0xFF1C93C8.toInt(), dp(12f))
        else pill(0xFFFFFFFF.toInt(), 0xFFE2E7EC.toInt(), 0xFFBAC3CB.toInt(), dp(12f))
        setOnClickListener { onClick() }
    }

    private class GlyphView(ctx: Context, val glyph: Int, val color: Int) : View(ctx) {
        override fun onDraw(c: Canvas) {
            Glyphs.draw(c, glyph, width / 2f, height / 2f, minOf(width, height).toFloat(), color, Color.WHITE)
        }
    }

    private class SwatchView(ctx: Context, val shell: Shell, val on: Boolean, val pick: () -> Unit) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var down = false
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val r = minOf(width, height) / 2f - 3f * d
            val cx = width / 2f; val cy = height / 2f
            if (on) { p.style = Paint.Style.STROKE; p.strokeWidth = 3f * d; p.color = 0xFF2AB4F0.toInt(); c.drawCircle(cx, cy, r + 1.5f * d, p) }
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = LinearGradient(0f, cy - r, 0f, cy + r, shell.hi, shell.lo, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r - (if (on) 3f * d else 0f) - (if (down) d else 0f), p)
            p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = 0x33000000
            c.drawCircle(cx, cy, r - (if (on) 3f * d else 0f), p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { down = true; invalidate() }
                MotionEvent.ACTION_UP -> { down = false; invalidate(); pick() }
                MotionEvent.ACTION_CANCEL -> { down = false; invalidate() }
            }
            return true
        }
    }
}
