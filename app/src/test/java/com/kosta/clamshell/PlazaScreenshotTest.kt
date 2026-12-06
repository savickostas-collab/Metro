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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Renders the Plaza to PNGs (build/shots/plaza_*.png) and checks the icon moves. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h823dp-450dpi")
class PlazaScreenshotTest {

    private class Letter(val ch: String, val fg: Int) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        override fun draw(c: Canvas) {
            val b = bounds
            p.color = fg; p.textSize = b.height() * 0.30f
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

    private fun makeApps(): Map<String, AppEntry> {
        val out = LinkedHashMap<String, AppEntry>()
        for ((n, col) in names) {
            val bg = col.toInt()
            val light = Color.luminance(bg) > 0.6f
            val d = AdaptiveIconDrawable(ColorDrawable(bg), Letter(n.take(1), if (light) 0xFF333333.toInt() else Color.WHITE))
            out[n] = AppEntry(n, n, "Ver. 1.0.${n.length}", IconRenderer.render(d, 240), null, null, false)
        }
        return out
    }

    private class Host : PlazaView.Host {
        var saved: List<String?>? = null
        override fun launchApp(app: AppEntry, bounds: Rect) {}
        override fun showAppInfo(app: AppEntry, bounds: Rect) {}
        override fun uninstallApp(app: AppEntry) {}
        override fun applet(id: Int) {}
        override fun openPlazaSettings() {}
        override fun expandNotifications() {}
        override fun savePlazaLayout(slots: List<String?>) { saved = slots }
        override fun plazaSfx(id: Int) {}
        override fun switchMode() {}
    }

    private fun make(theme: String, dark: Boolean, host: Host = Host()): Pair<PlazaView, Map<String, AppEntry>> {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val apps = makeApps()
        val v = PlazaView(act, host)
        v.applySettings(PlazaThemes.resolve(theme), dark, 4, false, 2)
        v.setInsets((24 * 2.8125f).toInt(), (16 * 2.8125f).toInt())
        v.setStatus("12:09", "05/12 (Sat)", "Saturday, 5 December", 76, false, ConsoleView.NET_WIFI, 3)
        v.notifCount = 3
        val w = 1080; val h = 2316
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val slots: MutableList<String?> = apps.keys.sortedBy { it.lowercase() }.toMutableList<String?>()
        v.setApps(apps, slots)
        v.setUsage(mapOf("Spotify" to 9f, "YouTube" to 7f, "Yu-Gi-Oh! Master Duel" to 6f, "Discord" to 5f, "Chrome" to 3f, "WhatsApp" to 2f))
        v.debugAdvance(4000)
        return v to apps
    }

    private fun save(name: String, v: View) {
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("user.dir"), "build/shots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun day() { val (v, _) = make("day", false); save("plaza_1_day", v) }
    @Test fun daySelected() { val (v, _) = make("day", false); v.debugSelect("Spotify"); save("plaza_2_selected", v) }
    @Test fun dusk() { val (v, _) = make("dusk", true); save("plaza_3_dusk_black", v) }
    @Test fun night() { val (v, _) = make("night", true); v.debugSelect("YouTube"); save("plaza_4_night", v) }
    @Test fun snow() { val (v, _) = make("snow", false); save("plaza_5_snow", v) }

    @Test fun dragSwapsIcons() {
        val host = Host()
        val (v, _) = make("day", false, host)
        val (fx, fy) = v.debugSlotCenter(0)
        v.debugDrag(0, fx, fy)
        val (tx, ty) = v.debugSlotCenter(5)
        val e = android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_MOVE, tx, ty, 0)
        v.onTouchEvent(e)
        save("plaza_6_drag", v)
        v.onTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_UP, tx, ty, 0))
        val s = host.saved
        assertTrue("layout saved", s != null)
        assertEquals("Calculator", s!![5])
    }

    @Test fun clamshellHasSwitchButton() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val apps = makeApps()
        var switched = false
        val host = object : HomeView.Host {
            override fun launchApp(app: AppEntry, bounds: Rect) {}
            override fun showAppInfo(app: AppEntry, bounds: Rect) {}
            override fun uninstallApp(app: AppEntry) {}
            override fun changeIcon(app: AppEntry) {}
            override fun hasCustomIcon(app: AppEntry) = false
            override fun ccState(): CcState? = null
            override fun ccTap(id: Int) = true
            override fun ccSlide(id: Int, v: Float) {}
            override fun media(): MediaInfo? = null
            override fun mediaAllowed() = false
            override fun mediaAction(id: Int) {}
            override fun applet(id: Int) {}
            override fun openSettings() {}
            override fun expandNotifications() {}
            override fun saveLayout(slots: List<String?>) {}
            override fun saveRows(rows: Int) {}
            override fun sfx(id: Int) {}
            override fun bannerIcon(app: AppEntry, px: Int): Bitmap? = null
            override fun switchMode() { switched = true }
        }
        val v = HomeView(act, host)
        v.showSwitch = true
        v.applySettings(Style.SHELLS[1], Themes.BUILTIN[1], false, false, false, 4)
        v.setInsets((24 * 2.8125f).toInt(), (16 * 2.8125f).toInt())
        v.setStatus("12:09", "05/12 (Sat)", "Saturday, 5 December", 76, false, HomeView.NET_WIFI, 3)
        val w = 1080; val h = 2316
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        v.setApps(apps, apps.keys.sortedBy { it.lowercase() }.toMutableList<String?>())
        save("plaza_0_clamshell_switch", v)
        // tap the round button at the left of the button row
        val x = 40 * 2.8125f
        val y = h - 16 * 2.8125f - 46 * 2.8125f + 18 * 2.8125f + 2 * 2.8125f
        v.onTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, x, y, 0))
        v.onTouchEvent(android.view.MotionEvent.obtain(0, 10, android.view.MotionEvent.ACTION_UP, x, y, 0))
        assertTrue("switch pressed", switched)
    }
}
