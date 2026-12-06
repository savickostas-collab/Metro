package com.kosta.clamshell

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Settings for the Plaza only. Things both launchers share (updates, lock screen, icons) stay in Clamshell's settings. */
class PlazaSettingsActivity : Activity() {

    private lateinit var prefs: PlazaPrefs
    private lateinit var list: LinearLayout
    private var sounds: PlazaSounds? = null
    private val bold by lazy { runCatching { Typeface.createFromAsset(assets, "fonts/nunito_800.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD) }
    private val reg by lazy { runCatching { Typeface.createFromAsset(assets, "fonts/nunito_700.ttf") }.getOrDefault(Typeface.DEFAULT) }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun dpi(v: Float) = dp(v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PlazaPrefs(this)
        sounds = PlazaSounds(this, prefs)
        window.statusBarColor = 0xFF27B8F2.toInt()
        window.decorView.systemUiVisibility = 0
        build()
    }

    override fun onDestroy() { super.onDestroy(); sounds?.release() }

    private fun changed() { prefs.touch() }

    private fun build() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFFF1F4F7.toInt()) }

        // header
        val head = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF27B8F2.toInt(), 0xFF5ED0FA.toInt()))
            setPadding(dpi(8f), dpi(10f), dpi(16f), dpi(18f))
        }
        val back = TextView(this).apply {
            text = "‹"; textSize = 34f; setTextColor(Color.WHITE); typeface = bold
            setPadding(dpi(12f), 0, dpi(16f), dpi(4f))
            setOnClickListener { finish() }
        }
        head.addView(back, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL))
        val title = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        title.addView(TextView(this).apply { text = "Plaza settings"; textSize = 24f; setTextColor(Color.WHITE); typeface = bold })
        title.addView(TextView(this).apply { text = "Only for the Plaza. Clamshell keeps its own."; textSize = 13f; setTextColor(0xE6FFFFFF.toInt()); typeface = reg })
        head.addView(title, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = dpi(52f) })
        root.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(14f), dpi(6f), dpi(14f), dpi(40f)) }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        fill()
    }

    private fun fill() {
        list.removeAllViews()

        section("Look")
        var card = card()
        row(card, "Scene", PlazaThemes.label(prefs.themeId)) {
            val ids = listOf("auto") + PlazaThemes.ALL.map { it.id }
            val names = listOf("Time of day (changes through the day)") + PlazaThemes.ALL.map { it.name }
            pick("Scene", names, ids.indexOf(prefs.themeId).coerceAtLeast(0)) { prefs.themeId = ids[it] }
        }
        row(card, "Controller colour", if (prefs.padColor == 1) "Black" else "White") {
            pick("Controller colour", listOf("White", "Black"), prefs.padColor) { prefs.padColor = it }
        }
        row(card, "Icon rows", "${prefs.rows} rows per page") {
            val opts = (PlazaView.MIN_ROWS..PlazaView.MAX_ROWS).toList()
            pick("Icon rows", opts.map { "$it rows" }, opts.indexOf(prefs.rows)) { prefs.rows = opts[it] }
        }
        row(card, "People per app", "${prefs.crowd}", last = true) {
            pick("People per app", (1..4).map { if (it == 1) "1 person" else "$it people" }, prefs.crowd - 1) { prefs.crowd = it + 1 }
        }

        section("Sound")
        card = card()
        toggle(card, "Background music", prefs.music) { prefs.music = it }
        row(card, "Song", PlazaMusic.label(prefs)) {
            val keys = listOf("theme") + MusicChoice.TRACK_NAMES.indices.map { "track:$it" }
            val names = listOf("Follows the scene") + MusicChoice.TRACK_NAMES
            pick("Song", names, keys.indexOf(prefs.bgm).coerceAtLeast(0)) { prefs.bgm = keys[it] }
        }
        slider(card, "Music volume", prefs.musicVolume) { prefs.musicVolume = it }
        toggle(card, "Sound effects", prefs.sounds) { prefs.sounds = it; if (it) sounds?.play(PlazaSfx.SELECT) }
        slider(card, "Sound effects volume", prefs.sfxVolume, last = true, onRelease = { sounds?.play(PlazaSfx.SELECT) }) { prefs.sfxVolume = it }

        section("Apps")
        card = card()
        toggle(card, "Open apps with one tap", prefs.oneTap) { prefs.oneTap = it }
        row(card, "Reset icon layout", "Puts every app back in A–Z order") {
            AlertDialog.Builder(this).setTitle("Reset the Plaza's icons?")
                .setMessage("Your Clamshell layout won't change.")
                .setPositiveButton("Reset") { _, _ -> prefs.resetLayout(); changed() }
                .setNegativeButton("Cancel", null).show()
        }
        row(card, "Clamshell settings", "Updates, lock screen, icons and more", last = true) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    // ---------------------------------------------------------------- building blocks

    private fun section(name: String) {
        list.addView(TextView(this).apply {
            text = name.uppercase(); textSize = 12.5f; letterSpacing = 0.12f; typeface = bold; setTextColor(0xFF7C8793.toInt())
            setPadding(dpi(8f), dpi(20f), 0, dpi(8f))
        })
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(18f) }
            elevation = dp(1.5f)
            clipToOutline = true
        }
        list.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return c
    }

    private fun divider(card: LinearLayout) {
        card.addView(View(this).apply { setBackgroundColor(0xFFE8ECF0.toInt()) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(1f)).apply { leftMargin = dpi(18f) })
    }

    private fun texts(title: String, sub: String?): LinearLayout {
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(TextView(this).apply { text = title; textSize = 16.5f; typeface = bold; setTextColor(0xFF2F363D.toInt()) })
        if (sub != null) t.addView(TextView(this).apply { text = sub; textSize = 13.5f; typeface = reg; setTextColor(0xFF27A3DA.toInt()) })
        return t
    }

    private fun row(card: LinearLayout, title: String, value: String, last: Boolean = false, onTap: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(18f), dpi(14f), dpi(14f), dpi(14f))
            isClickable = true
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2227B8F2), null, null)
            setOnClickListener { sounds?.play(PlazaSfx.TAP); onTap() }
        }
        r.addView(texts(title, value), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(TextView(this).apply { text = "›"; textSize = 24f; setTextColor(0xFFB5BEC7.toInt()) })
        card.addView(r)
        if (!last) divider(card)
    }

    private fun toggle(card: LinearLayout, title: String, on: Boolean, set: (Boolean) -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(18f), dpi(12f), dpi(14f), dpi(12f))
        }
        r.addView(texts(title, null), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this).apply { isChecked = on; setOnCheckedChangeListener { _, v -> set(v); changed() } }
        r.addView(sw)
        r.setOnClickListener { sw.toggle() }
        card.addView(r)
        divider(card)
    }

    private fun slider(card: LinearLayout, title: String, value: Int, last: Boolean = false, onRelease: (() -> Unit)? = null, set: (Int) -> Unit) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(18f), dpi(12f), dpi(10f), dpi(8f)) }
        val label = TextView(this).apply { text = "$title · $value%"; textSize = 16.5f; typeface = bold; setTextColor(0xFF2F363D.toInt()) }
        r.addView(label)
        r.addView(SeekBar(this).apply {
            max = 100; progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) { if (fromUser) { set(v); label.text = "$title · $v%" } }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) { changed(); onRelease?.invoke() }
            })
        })
        card.addView(r)
        if (!last) divider(card)
    }

    private fun pick(title: String, names: List<String>, current: Int, set: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(names.toTypedArray(), current) { d, which -> set(which); changed(); d.dismiss(); fill() }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
