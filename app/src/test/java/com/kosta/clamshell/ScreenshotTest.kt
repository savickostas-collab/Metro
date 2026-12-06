package com.kosta.clamshell

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Renders the home screen to PNGs so the look can be checked without a device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h823dp-450dpi")
class ScreenshotTest {

    private class Letter(val ch: String, val fg: Int) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        override fun draw(c: Canvas) {
            val b = bounds
            p.color = fg
            p.textSize = b.height() * 0.30f
            c.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() * 0.2f, p.apply { alpha = 60 })
            p.alpha = 255
            c.drawText(ch, b.exactCenterX(), b.exactCenterY() + p.textSize * 0.36f, p)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private val names = listOf(
        "Camera" to 0xFF3C3F46, "Chrome" to 0xFFF2F2F2, "Clock" to 0xFF1E88E5, "Discord" to 0xFF5865F2,
        "Gallery" to 0xFFE91E63, "Gmail" to 0xFFFFFFFF, "Maps" to 0xFF34A853, "Messages" to 0xFF1A73E8,
        "Phone" to 0xFF00A86B, "Play Store" to 0xFF01875F, "Settings" to 0xFF607D8B, "Spotify" to 0xFF1DB954,
        "Steam" to 0xFF1B2838, "Telegram" to 0xFF2AABEE, "Termux" to 0xFF000000, "Viber" to 0xFF7360F2,
        "WhatsApp" to 0xFF25D366, "YouTube" to 0xFFFF0000, "Yu-Gi-Oh! Master Duel" to 0xFF6B2FA8, "Calculator" to 0xFFFF9800,
        "Notes" to 0xFFFFC107, "Weather" to 0xFF4FC3F7,
    )

    private val ROLES = mapOf(
        "Camera" to SystemIcons.Role.CAMERA, "Chrome" to SystemIcons.Role.BROWSER, "Clock" to SystemIcons.Role.CLOCK,
        "Gallery" to SystemIcons.Role.GALLERY, "Gmail" to SystemIcons.Role.MAIL, "Maps" to SystemIcons.Role.MAPS,
        "Messages" to SystemIcons.Role.MESSAGES, "Phone" to SystemIcons.Role.PHONE, "Play Store" to SystemIcons.Role.SHOP,
        "Settings" to SystemIcons.Role.SETTINGS, "Calculator" to SystemIcons.Role.CALCULATOR, "Notes" to SystemIcons.Role.NOTES,
        "Weather" to SystemIcons.Role.WEATHER,
    )

    @Test fun notes() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = NotesView(act, object : NotesView.Host { override fun sfx(id: Int) {}; override fun close() {} })
        v.applyTheme(Style.SHELLS[5], Themes.BUILTIN[0], false, false)
        render("17_notes", v) { v.debugScribble() }
    }

    @Test fun player() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val np = NowPlaying(act)
        // a made-up cover: diagonal colour blocks
        val art = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(art); c.drawColor(0xFFF2A541.toInt())
        val pp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        pp.color = 0xFFD7263D.toInt(); c.drawCircle(200f, 110f, 80f, pp)
        pp.color = 0xFF1B998B.toInt(); c.drawRect(0f, 200f, 300f, 300f, pp)
        np.fake = NowPlaying.Fake("Midnight Drive", "The Example Band", "Neon Roads", "Spotify", 214000, 81000, true, art)
        val host = object : PlayerView.Host {
            override fun sfx(id: Int) {}; override fun close() {}; override fun volume() = 0.6f; override fun setVolume(v: Float) {}
            override fun allowAccess() {}; override fun openMusicApp() {}
        }
        val v = PlayerView(act, host, np)
        v.applyTheme(Style.SHELLS[7], Themes.BUILTIN[2], false, false)
        render("18_player", v)
        val v2 = PlayerView(act, host, NowPlaying(act).also { it.fake = null })
        v2.applyTheme(Style.SHELLS[1], Themes.BUILTIN[0], false, false)
        render("18b_player_empty", v2)
    }

    @Test fun guitar() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = GuitarView(act, object : GuitarView.Host { override fun sfx(id: Int) {}; override fun close() {} }, GuitarSynth())
        v.applyTheme(Style.SHELLS[2], Themes.BUILTIN[0], false, false)
        render("19_guitar", v) { v.debugStrum() }
    }

    @Test fun systemIcons() {
        val roles = SystemIcons.Role.values()
        val sz = 200; val g = 24; val cols = 6
        val rowsN = (roles.size + cols - 1) / cols
        val b = android.graphics.Bitmap.createBitmap(cols * (sz + g) + g, rowsN * (sz + g) + g, android.graphics.Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(0xFFEEF1F4.toInt())
        for ((i, r) in roles.withIndex()) {
            val ic = IconRenderer.round(SystemIcons.render(r, sz), sz, recycle = true)
            c.drawBitmap(ic, (g + (i % cols) * (sz + g)).toFloat(), (g + (i / cols) * (sz + g)).toFloat(), null)
        }
        java.io.File("build/shots").mkdirs()
        java.io.FileOutputStream("build/shots/14_system_icons.png").use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun makeApps(): Map<String, AppEntry> {
        val out = LinkedHashMap<String, AppEntry>()
        for ((n, col) in names) {
            val bg = col.toInt()
            val light = Color.luminance(bg) > 0.6f
            val d = AdaptiveIconDrawable(ColorDrawable(bg), Letter(n.take(1), if (light) 0xFF333333.toInt() else Color.WHITE))
            val role: SystemIcons.Role? = null
            val icon = if (role != null) IconRenderer.round(SystemIcons.render(role, 240), 240, recycle = true) else IconRenderer.render(d, 240)
            out[n] = AppEntry(n, n, "Ver. 1.0.${n.length}", icon, null, null, n == "Settings")
        }
        return out
    }

    private class FakeHost(val apps: Map<String, AppEntry>) : HomeView.Host {
        override fun launchApp(app: AppEntry, bounds: Rect) {}
        override fun showAppInfo(app: AppEntry, bounds: Rect) {}
        override fun uninstallApp(app: AppEntry) {}
        override fun changeIcon(app: AppEntry) {}
        override fun hasCustomIcon(app: AppEntry) = false
        override fun ccState() = CcState(wifi = true, bt = false, torch = false, dnd = false, autoRotate = true,
            ringer = android.media.AudioManager.RINGER_MODE_NORMAL, music = true, sfx = true, brightness = 0.62f, autoBrightness = false, volume = 0.4f)
        override fun ccTap(id: Int) = true
        override fun ccSlide(id: Int, v: Float) {}
        override fun media() = MediaInfo("Bohemian Rhapsody", "Queen", null, true)
        override fun mediaAllowed() = true
        override fun mediaAction(id: Int) {}
        override fun applet(id: Int) {}
        override fun openSettings() {}
        override fun expandNotifications() {}
        override fun saveLayout(slots: List<String?>) {}
        override fun saveRows(rows: Int) {}
        override fun sfx(id: Int) {}
        override fun bannerIcon(app: AppEntry, px: Int): Bitmap? = null
    }

    private fun shot(name: String, shellIdx: Int, dark: Boolean, rows: Int, setup: (HomeView) -> Unit) =
        shotTheme(name, shellIdx, if (dark) Themes.BUILTIN[2] else Themes.BUILTIN[1], rows, setup)

    private fun shotTheme(name: String, shellIdx: Int, theme: HomeTheme, rows: Int, setup: (HomeView) -> Unit) {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val apps = makeApps()
        val v = HomeView(act, FakeHost(apps))
        v.applySettings(Style.SHELLS[shellIdx], theme, false, false, false, rows)
        v.setInsets((24 * 2.8125f).toInt(), (16 * 2.8125f).toInt())
        v.setStatus("12:09", "05/12 (Sat)", "Saturday, 5 December", 76, false, HomeView.NET_WIFI, 3)
        val slots: MutableList<String?> = apps.keys.sortedBy { it.lowercase() }.toMutableList<String?>()
        slots.add(3, null)
        v.setApps(apps, slots)
        val w = 1080; val h = 2316
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        setup(v)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("user.dir"), "build/shots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun idleClock() = shot("1_idle", 1, false, 4) { it.debugSettle() }

    @Test fun selected() = shot("2_selected", 1, false, 4) { it.debugSelect("Discord") }

    @Test fun darkRed() = shot("3_dark_red", 2, true, 5) { it.debugSelect("Spotify") }

    @Test fun dragging() = shot("4_drag", 0, false, 4) {
        val (x, y) = it.debugZoneCenter(false)
        it.debugDrag(5, x, y)
    }

    @Test fun themes() {
        for ((i, t) in Themes.BUILTIN.filter { it !is BasicTheme }.withIndex()) {
            shotTheme("6_theme_${t.id}", (i * 3 + 1) % Style.SHELLS.size, t, 4) { it.debugSelect("Spotify") }
        }
    }

    /** Entrance animation frames: age in ms after selecting. */
    @Test fun entranceFrames() {
        for (age in listOf(90L, 200L, 330L, 520L, 900L)) {
            shotTheme("7_entrance_${age}", 1, Themes.BUILTIN[1], 4) { it.debugSelectAged("Discord", age) }
        }
    }

    @Test fun importedTheme() {
        val ctx = Robolectric.buildActivity(Activity::class.java).setup().get()
        val zip = File(System.getenv("CLAMSHELL_SAMPLES") ?: "/home/claude/samples", "synthetic/Twilight_Hills.zip")
        org.junit.Assume.assumeTrue(zip.exists())
        val files = LinkedHashMap<String, ByteArray>()
        ThemeStore.unzipInto(zip.readBytes(), "Twilight_Hills", files)
        val r = ThemeStore.importFiles(ctx, files, "Twilight_Hills")
        println("import errors=${r.errors} imported=${r.imported.map { it.name + " bgm=" + it.hasBgm }}")
        org.junit.Assert.assertEquals(1, r.imported.size)
        org.junit.Assert.assertEquals("Twilight Hills", r.imported[0].name)
        org.junit.Assert.assertTrue(r.imported[0].hasBgm)
        org.junit.Assert.assertEquals(setOf(Sfx.SELECT, Sfx.LAUNCH), r.imported[0].sfxFiles().keys)
        val t = Themes.resolve(ctx, r.imported[0].id)
        org.junit.Assert.assertTrue(t is ImportedTheme)
        shotTheme("8_imported_theme", 0, t, 4) { it.debugSelect("Viber") }
        shotTheme("8b_imported_clock", 3, t, 4) { it.debugSettle() }
        shotTheme("8c_imported_3d", 0, t, 4) { it.applySettings(Style.SHELLS[0], t, false, true, false, 4); it.debugSelect("Viber"); it.depth3d = 0.8f; it.debugTilt(-0.8f, 0.3f) }
    }

    private fun render(name: String, v: ConsoleView, setup: () -> Unit = {}) {
        v.setInsets((24 * 2.8125f).toInt(), (16 * 2.8125f).toInt())
        v.setStatus("12:09", "05/12 (Sat)", "Saturday, 5 December", 76, false, ConsoleView.NET_WIFI, 3)
        val w = 1080; val h = 2316
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        setup()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("user.dir"), "build/shots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private class FakeSettingsHost : SettingsView.Host {
        override fun sfx(id: Int) {}
        override fun close() {}
        override fun applyLook() {}
        override fun importThemes() {}
        override fun findThemes() {}
        override fun openHomeSettings() {}
        override fun requestOverlay() {}
        override fun requestNotifAccess() {}
        override fun previewLock() {}
        override fun lockChanged() {}
        override fun checkUpdates() {}
        override fun installUpdate() {}
        override fun sortIcons() {}
        override fun deleteTheme(t: ImportedTheme) {}
        override fun systemDark() = false
        override fun overlayAllowed() = false
        override fun notifAllowed() = true
        override fun installedBuild() = 10
        override fun importSounds() {}
        override fun clearSounds() {}
        override fun customSounds() = listOf("select", "launch")
        override fun pickSoundFor(id: Int) {}
        override fun previewSound(id: Int) {}
        override fun resetSound(id: Int) {}
        override fun soundSource(id: Int) = if (id == Sfx.SELECT) "Your file" else "Built-in"
        override fun isCustomSound(id: Int) = id == Sfx.SELECT
        override fun musicOptions(forLock: Boolean) = listOf(MusicChoice.Option("theme", "Theme's music", "Follows your theme: HOME Menu"),
            MusicChoice.Option("track:1", "Aqua Bubbles", "Built-in track"), MusicChoice.Option("file", "my song.mp3", "Your song"))
        override fun chooseMusic(key: String, forLock: Boolean) {}
        override fun pickMusicFile() {}
        override fun pageChanged(p: SettingsView.Page) {}
    }

    @Test fun settingsPages() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val prefs = Prefs(act)
        prefs.themeId = "basic_lightblue"
        for ((i, page) in SettingsView.Page.values().withIndex()) {
            val v = SettingsView(act, prefs, FakeSettingsHost())
            v.applyTheme(Style.SHELLS[if (page == SettingsView.Page.THEMES) 3 else 1], Themes.resolve(act, prefs.themeId), false, false)
            render("9_settings_${i}_${page.name.lowercase()}", v) {
                if (page != SettingsView.Page.MAIN) v.open(page)
                v.updateStatus = "Build 12 is available!"; v.updateBuild = 12
                v.debugHover(if (page == SettingsView.Page.MAIN) 0 else -1)
            }
        }
        val v = SettingsView(act, prefs, FakeSettingsHost())
        v.applyTheme(Style.SHELLS[5], Themes.resolve(act, "starry"), false, false)
        render("9_settings_modal", v) { v.open(SettingsView.Page.HOME); v.debugHover(-1); v.debugModal("Put every icon back in alphabetical order? Your arrangement will be lost.") }
    }

    private class FakeLockHost : LockView.Host { override fun unlock() {}; override fun sfx(id: Int) {} }

    @Test fun lockScreen() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val apps = makeApps()
        for ((n, t) in listOf("lock_aqua" to "aqua", "lock_red" to "basic_red")) {
            val v = LockView(act, FakeLockHost())
            v.applyTheme(Style.SHELLS[if (t == "aqua") 0 else 2], Themes.resolve(act, t), false, false)
            render("10_$n", v) {
                v.alarmText = "07:00"
                v.notifs = if (t == "aqua") listOf(
                    LockView.NotifRow("Discord", 3, apps["Discord"]!!.icon),
                    LockView.NotifRow("Viber", 1, apps["Viber"]!!.icon),
                    LockView.NotifRow("Gmail", 12, apps["Gmail"]!!.icon)) else emptyList()
                v.debugSettle()
            }
        }
    }

    @Test fun homeDrawer() = shot("13_apps_list", 1, false, 4) { it.debugSelect("Spotify"); it.debugDrawer() }

    @Test fun controlCenter() = shot("15_control_center", 1, false, 4) { it.debugCc(true) }
    @Test fun controlCenterDark() = shot("15_control_center_dark", 2, true, 4) { it.debugCc(true) }
    @Test fun tilt3d() {
        shot("16_3d_left", 1, false, 4) { it.applySettings(Style.SHELLS[1], Themes.BUILTIN[1], false, true, false, 4); it.debugSelect("Discord"); it.depth3d = 0.8f; it.debugTilt(-0.8f, 0.3f) }
        shot("16_3d_right", 1, false, 4) { it.applySettings(Style.SHELLS[1], Themes.BUILTIN[1], false, true, false, 4); it.debugSelect("Discord"); it.depth3d = 0.8f; it.debugTilt(0.8f, -0.4f) }
    }

    @Test fun lockAnimation() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        for ((n, setup) in listOf<Pair<String, (LockView) -> Unit>>(
            "a_table" to { v -> v.debugSettle(); v.notifs = listOf(LockView.NotifRow("Discord", 3, null), LockView.NotifRow("Viber", 1, null)) },
            "b_open_250" to { v -> v.debugLid(250) }, "c_open_520" to { v -> v.debugLid(520) },
            "d_open_760" to { v -> v.debugLid(760) }, "e_open_980" to { v -> v.debugLid(980) },
            "f_open_1180" to { v -> v.debugLid(1180) })) {
            val v = LockView(act, FakeLockHost())
            v.applyTheme(Style.SHELLS[1], Themes.resolve(act, "aqua"), false, false)
            render("12_$n", v) { v.alarmText = "07:00"; setup(v) }
        }
    }

    @Test fun topSizes() {
        for (sz in 0..2) shotTheme("11_top_size_$sz", 1, Themes.BUILTIN[1], 4) { it.setTopSize(sz); it.debugSelect("Discord") }
    }

    @Test fun pearl() = shot("5_pearl_dragging_grid", 3, false, 3) {
        val (x, y) = it.debugSlotCenter(4)
        it.debugDrag(1, x + 30, y + 40)
    }
}
