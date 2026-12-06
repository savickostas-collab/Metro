package com.kosta.clamshell

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Original "system app" icons in a glossy handheld-console style, for the everyday apps
 * (store, camera, gallery, settings...). All drawn here in code: no third-party artwork.
 */
object SystemIcons {
    enum class Role { SHOP, CAMERA, GALLERY, SETTINGS, BROWSER, MESSAGES, PHONE, CONTACTS, CLOCK, CALENDAR, MUSIC, CALCULATOR, FILES, MAPS, MAIL, NOTES, WEATHER, BRIGHTNESS, ALERTS, GUITAR }

    private val PACKAGES: Map<String, Role> = mapOf(
        "com.android.vending" to Role.SHOP, "com.sec.android.app.samsungapps" to Role.SHOP,
        "com.sec.android.app.camera" to Role.CAMERA, "com.google.android.GoogleCamera" to Role.CAMERA,
        "com.android.camera" to Role.CAMERA, "com.android.camera2" to Role.CAMERA,
        "com.sec.android.gallery3d" to Role.GALLERY, "com.google.android.apps.photos" to Role.GALLERY, "com.android.gallery3d" to Role.GALLERY,
        "com.android.settings" to Role.SETTINGS,
        "com.sec.android.app.sbrowser" to Role.BROWSER, "com.android.chrome" to Role.BROWSER, "org.mozilla.firefox" to Role.BROWSER,
        "com.samsung.android.messaging" to Role.MESSAGES, "com.google.android.apps.messaging" to Role.MESSAGES,
        "com.samsung.android.dialer" to Role.PHONE, "com.google.android.dialer" to Role.PHONE, "com.android.dialer" to Role.PHONE,
        "com.samsung.android.app.contacts" to Role.CONTACTS, "com.google.android.contacts" to Role.CONTACTS, "com.android.contacts" to Role.CONTACTS,
        "com.sec.android.app.clockpackage" to Role.CLOCK, "com.google.android.deskclock" to Role.CLOCK, "com.android.deskclock" to Role.CLOCK,
        "com.samsung.android.calendar" to Role.CALENDAR, "com.google.android.calendar" to Role.CALENDAR,
        "com.sec.android.app.music" to Role.MUSIC, "com.samsung.android.app.music.chn" to Role.MUSIC,
        "com.sec.android.app.popupcalculator" to Role.CALCULATOR, "com.google.android.calculator" to Role.CALCULATOR,
        "com.sec.android.app.myfiles" to Role.FILES, "com.google.android.apps.nbu.files" to Role.FILES, "com.google.android.documentsui" to Role.FILES,
        "com.google.android.apps.maps" to Role.MAPS,
        "com.google.android.gm" to Role.MAIL, "com.samsung.android.email.provider" to Role.MAIL,
        "com.samsung.android.app.notes" to Role.NOTES, "com.google.android.keep" to Role.NOTES,
        "com.sec.android.daemonapp" to Role.WEATHER, "com.google.android.apps.weather" to Role.WEATHER,
    )

    /** Package -> role, from the known list plus whatever the phone uses as its default for each job. */
    fun roles(ctx: Context): Map<String, Role> {
        val out = HashMap(PACKAGES)
        val pm = ctx.packageManager
        fun add(i: Intent, r: Role) {
            val pkg = runCatching { pm.resolveActivity(i, 0)?.activityInfo?.packageName }.getOrNull() ?: return
            if (pkg != "android" && pkg != ctx.packageName) out.putIfAbsent(pkg, r)
        }
        fun cat(c: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, c)
        add(cat(Intent.CATEGORY_APP_BROWSER), Role.BROWSER)
        add(cat(Intent.CATEGORY_APP_MESSAGING), Role.MESSAGES)
        add(cat(Intent.CATEGORY_APP_CONTACTS), Role.CONTACTS)
        add(cat(Intent.CATEGORY_APP_GALLERY), Role.GALLERY)
        add(cat(Intent.CATEGORY_APP_CALENDAR), Role.CALENDAR)
        add(cat(Intent.CATEGORY_APP_CALCULATOR), Role.CALCULATOR)
        add(cat(Intent.CATEGORY_APP_EMAIL), Role.MAIL)
        add(cat(Intent.CATEGORY_APP_MAPS), Role.MAPS)
        add(cat(Intent.CATEGORY_APP_FILES), Role.FILES)
        add(Intent(Intent.ACTION_DIAL), Role.PHONE)
        add(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), Role.CAMERA)
        add(Intent(Settings.ACTION_SETTINGS), Role.SETTINGS)
        add(Intent(AlarmClock.ACTION_SHOW_ALARMS), Role.CLOCK)
        return out
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    /** Square art (corners rounded later by [IconRenderer.round]). */
    fun render(role: Role, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val s = size / 24f
        c.scale(s, s)
        p.reset(); p.isAntiAlias = true
        when (role) {
            Role.SHOP -> shop(c)
            Role.CAMERA -> camera(c)
            Role.GALLERY -> gallery(c)
            Role.SETTINGS -> settings(c)
            Role.BROWSER -> browser(c)
            Role.MESSAGES -> messages(c)
            Role.PHONE -> phone(c)
            Role.CONTACTS -> contacts(c)
            Role.CLOCK -> clock(c)
            Role.CALENDAR -> calendar(c)
            Role.MUSIC -> music(c)
            Role.CALCULATOR -> calculator(c)
            Role.FILES -> files(c)
            Role.MAPS -> maps(c)
            Role.MAIL -> mail(c)
            Role.NOTES -> notes(c)
            Role.WEATHER -> weather(c)
            Role.BRIGHTNESS -> brightness(c)
            Role.ALERTS -> alerts(c)
            Role.GUITAR -> guitar(c)
        }
        // soft top sheen shared by every icon
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.shader = RadialGradient(7f, 3f, 16f, 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 24f, 24f, p); p.shader = null
        return b
    }

    // ------------------------------------------------------------------ helpers

    private fun bg(c: Canvas, top: Int, bot: Int) {
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.shader = LinearGradient(0f, 0f, 0f, 24f, top, bot, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 24f, 24f, p)
        p.shader = LinearGradient(0f, 17f, 0f, 24f, 0x00000000, 0x22000000, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 24f, 24f, p); p.shader = null
    }

    private fun lin(y0: Float, y1: Float, a: Int, b: Int) = LinearGradient(0f, y0, 0f, y1, a, b, Shader.TileMode.CLAMP)

    /** Draws a shape with a soft drop shadow and a vertical white-to-pale gradient (or [fillTop]/[fillBot]). */
    private fun raised(c: Canvas, path: Path, y0: Float, y1: Float, fillTop: Int = Color.WHITE, fillBot: Int = 0xFFE4EAF0.toInt(), shadow: Float = 0.28f) {
        p.reset(); p.isAntiAlias = true
        p.color = Style.alpha(Color.BLACK, shadow)
        c.save(); c.translate(0f, 0.7f); c.drawPath(path, p); c.restore()
        p.color = Color.BLACK; p.shader = lin(y0, y1, fillTop, fillBot)
        c.drawPath(path, p); p.shader = null
    }

    private fun rrect(l: Float, t: Float, rr: Float, b: Float, rad: Float) = Path().apply { addRoundRect(RectF(l, t, rr, b), rad, rad, Path.Direction.CW) }
    private fun circle(x: Float, y: Float, rad: Float) = Path().apply { addCircle(x, y, rad, Path.Direction.CW) }
    private fun solid(color: Int) { p.reset(); p.isAntiAlias = true; p.color = color }

    // ------------------------------------------------------------------ the icons

    private fun shop(c: Canvas) {
        bg(c, 0xFF63D6F5.toInt(), 0xFF1E8FD0.toInt())
        // building
        raised(c, rrect(5f, 10f, 19f, 20.5f, 1f), 10f, 20.5f)
        solid(0xFF2A9BD6.toInt()); c.drawRoundRect(RectF(10.3f, 14f, 13.7f, 20.5f), 0.6f, 0.6f, p)
        solid(0xFFBFE6F7.toInt()); c.drawRoundRect(RectF(14.8f, 13.2f, 17.6f, 16.4f), 0.5f, 0.5f, p)
        c.drawRoundRect(RectF(6.4f, 13.2f, 9.2f, 16.4f), 0.5f, 0.5f, p)
        // striped awning with a scalloped edge
        val aw = Path()
        aw.moveTo(4.4f, 5f); aw.lineTo(19.6f, 5f); aw.lineTo(21f, 10f)
        var x = 21f
        while (x > 3.1f) { aw.quadTo(x - 1.1f, 12.2f, x - 2.2f, 10f); x -= 2.2f }
        aw.lineTo(4.4f, 5f); aw.close()
        p.reset(); p.isAntiAlias = true; p.color = 0x47000000
        c.save(); c.translate(0f, 0.7f); c.drawPath(aw, p); c.restore()
        c.save(); c.clipPath(aw)
        for (i in 0 until 8) {
            solid(if (i % 2 == 0) 0xFFFF5A4E.toInt() else Color.WHITE)
            c.drawRect(3f + i * 2.2f, 4f, 3f + (i + 1) * 2.2f, 13f, p)
        }
        p.reset(); p.color = Color.BLACK; p.shader = lin(5f, 12f, 0x00000000, 0x30000000); c.drawRect(3f, 4f, 21f, 13f, p); p.shader = null
        c.restore()
    }

    private fun camera(c: Canvas) {
        bg(c, 0xFFF4F6F8.toInt(), 0xFFB9C3CC.toInt())
        raised(c, rrect(3f, 7.5f, 21f, 19f, 2.2f), 7.5f, 19f, 0xFF4A525B.toInt(), 0xFF2A2F35.toInt(), 0.3f)
        raised(c, rrect(4.5f, 5.6f, 9f, 8f, 0.8f), 5.6f, 8f, 0xFF4A525B.toInt(), 0xFF3A4048.toInt(), 0f)
        solid(0xFF1A1D21.toInt()); c.drawCircle(12f, 13.3f, 4.9f, p)
        solid(0xFF8A939C.toInt()); c.drawCircle(12f, 13.3f, 4.3f, p)
        p.color = Color.BLACK; p.shader = RadialGradient(11f, 12f, 3.6f, 0xFF4FB7FF.toInt(), 0xFF0B2A5A.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(12f, 13.3f, 3.4f, p); p.shader = null
        solid(0xAAFFFFFF.toInt()); c.drawCircle(10.8f, 12.1f, 0.9f, p)
        solid(0xFFFFF2B0.toInt()); c.drawRoundRect(RectF(16.6f, 9.1f, 19.2f, 10.6f), 0.4f, 0.4f, p)
        solid(0xFFFF4A4A.toInt()); c.drawCircle(5.6f, 10f, 0.6f, p)
    }

    private fun gallery(c: Canvas) {
        bg(c, 0xFFFFC56B.toInt(), 0xFFF2862C.toInt())
        c.save(); c.rotate(-7f, 12f, 12f)
        raised(c, rrect(4f, 5f, 20f, 19.5f, 0.8f), 5f, 19.5f)
        val win = RectF(5.4f, 6.4f, 18.6f, 16.6f)
        c.save(); c.clipRect(win)
        p.reset(); p.color = Color.BLACK; p.shader = lin(6.4f, 16.6f, 0xFF6CCBFF.toInt(), 0xFFCFEFFF.toInt()); c.drawRect(win, p); p.shader = null
        solid(0xFFFFD43B.toInt()); c.drawCircle(15.6f, 9.2f, 1.6f, p)
        val hill1 = Path(); hill1.moveTo(4f, 17f); hill1.quadTo(9f, 8.5f, 14f, 17f); hill1.close()
        solid(0xFF4CB848.toInt()); c.drawPath(hill1, p)
        val hill2 = Path(); hill2.moveTo(9f, 17f); hill2.quadTo(14.5f, 10.5f, 20f, 17f); hill2.close()
        solid(0xFF2E9A3A.toInt()); c.drawPath(hill2, p)
        c.restore(); c.restore()
    }

    private fun gearPath(cx: Float, cy: Float, ro: Float, ri: Float, teeth: Int): Path {
        val g = Path()
        val n = teeth * 4
        for (i in 0 until n) {
            val a = (i / n.toFloat()) * 2 * Math.PI - Math.PI / 2
            val rad = if ((i / 2) % 2 == 0) ro else ri
            val x = cx + (cos(a) * rad).toFloat(); val y = cy + (sin(a) * rad).toFloat()
            if (i == 0) g.moveTo(x, y) else g.lineTo(x, y)
        }
        g.close()
        g.addCircle(cx, cy, ri * 0.42f, Path.Direction.CCW)
        return g
    }

    private fun settings(c: Canvas) {
        bg(c, 0xFFB7C2CD.toInt(), 0xFF6E7B88.toInt())
        raised(c, gearPath(12f, 12f, 8.4f, 6.6f, 8), 3.6f, 20.4f, Color.WHITE, 0xFFD3DAE1.toInt())
        solid(0x22000000); c.drawCircle(12f, 12f, 4.4f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 0.5f; p.color = 0x33000000
        c.drawCircle(12f, 12f, 4.4f, p); p.style = Paint.Style.FILL
    }

    private fun browser(c: Canvas) {
        bg(c, 0xFF5CC2FF.toInt(), 0xFF1E64D0.toInt())
        p.reset(); p.isAntiAlias = true; p.color = 0x47000000; c.drawCircle(12f, 12.7f, 8f, p)
        p.color = Color.BLACK; p.shader = RadialGradient(9.5f, 9f, 11f, 0xFFE9F8FF.toInt(), 0xFF9ED8FF.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(12f, 12f, 8f, p); p.shader = null
        // continents-ish blobs
        c.save(); c.clipPath(circle(12f, 12f, 8f))
        solid(0xFF46B55A.toInt())
        val a = Path(); a.moveTo(6f, 7f); a.quadTo(10f, 5f, 11.5f, 8f); a.quadTo(10f, 11f, 8f, 11.5f); a.quadTo(8.5f, 14.5f, 6.8f, 16f); a.quadTo(4f, 12f, 6f, 7f); a.close(); c.drawPath(a, p)
        val b2 = Path(); b2.moveTo(13.5f, 11f); b2.quadTo(17f, 9.5f, 19.5f, 12f); b2.quadTo(18.5f, 17f, 15f, 18.5f); b2.quadTo(14.5f, 15f, 13.5f, 11f); b2.close(); c.drawPath(b2, p)
        c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = 0.55f; p.color = 0x8CFFFFFF.toInt()
        r.set(8f, 4f, 16f, 20f); c.drawOval(r, p); c.drawLine(4f, 12f, 20f, 12f, p)
        p.color = 0x55FFFFFF; p.strokeWidth = 0.7f; c.drawCircle(12f, 12f, 7.7f, p)
        p.style = Paint.Style.FILL
    }

    private fun messages(c: Canvas) {
        bg(c, 0xFF8BE78F.toInt(), 0xFF27A547.toInt())
        val bub = Path()
        bub.addRoundRect(RectF(3.5f, 5f, 20.5f, 16.5f), 4.2f, 4.2f, Path.Direction.CW)
        val tail = Path(); tail.moveTo(6.5f, 15f); tail.lineTo(5f, 20f); tail.lineTo(11f, 16f); tail.close()
        bub.op(tail, Path.Op.UNION)
        raised(c, bub, 5f, 20f)
        solid(0xFF2FB050.toInt())
        for (i in 0..2) c.drawCircle(8.2f + i * 3.8f, 10.8f, 1.2f, p)
    }

    private fun phone(c: Canvas) {
        bg(c, 0xFF7CE0A0.toInt(), 0xFF1E9C55.toInt())
        val m = android.graphics.Matrix(); m.setScale(0.78f, 0.78f, 12f, 12f)
        val h = SvgPath.parse("M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z")
        h.transform(m)
        raised(c, h, 4f, 20f)
    }

    private fun contacts(c: Canvas) {
        bg(c, 0xFFFFC56A.toInt(), 0xFFF0791C.toInt())
        raised(c, rrect(4.5f, 3.5f, 19.5f, 20.5f, 1.6f), 3.5f, 20.5f)
        solid(0xFFF39A3A.toInt())
        c.drawCircle(12f, 9.6f, 3f, p)
        val body = Path(); body.addRoundRect(RectF(6.8f, 13.5f, 17.2f, 18.6f), 4f, 4f, Path.Direction.CW); c.drawPath(body, p)
        solid(0xFFE1E7ED.toInt()); for (i in 0..2) c.drawRect(3.6f, 6.5f + i * 4.5f, 5.4f, 7.6f + i * 4.5f, p)
    }

    private fun clock(c: Canvas) {
        bg(c, 0xFF4E6596.toInt(), 0xFF1C2747.toInt())
        raised(c, circle(12f, 12f, 8.6f), 3.4f, 20.6f, 0xFFE9EDF2.toInt(), 0xFFC3CBD3.toInt())
        solid(Color.WHITE); c.drawCircle(12f, 12f, 7.4f, p)
        solid(0xFF59626B.toInt())
        for (i in 0 until 12) {
            c.save(); c.rotate(i * 30f, 12f, 12f)
            c.drawRect(11.7f, 5.1f, 12.3f, if (i % 3 == 0) 6.8f else 6f, p); c.restore()
        }
        p.strokeCap = Paint.Cap.ROUND; p.style = Paint.Style.STROKE
        p.color = 0xFF2A3038.toInt(); p.strokeWidth = 1.1f; c.drawLine(12f, 12f, 12f, 7.4f, p)
        p.strokeWidth = 0.9f; c.drawLine(12f, 12f, 15.4f, 13.8f, p)
        p.color = 0xFFE53935.toInt(); p.strokeWidth = 0.45f; c.drawLine(12f, 12f, 9f, 16.8f, p)
        p.style = Paint.Style.FILL; c.drawCircle(12f, 12f, 0.8f, p)
    }

    private fun calendar(c: Canvas) {
        bg(c, 0xFFFF8A80.toInt(), 0xFFD8333A.toInt())
        raised(c, rrect(4f, 4.5f, 20f, 20.5f, 1.8f), 4.5f, 20.5f)
        c.save(); c.clipPath(rrect(4f, 4.5f, 20f, 20.5f, 1.8f))
        solid(0xFFE8423F.toInt()); c.drawRect(4f, 4.5f, 20f, 9f, p)
        c.restore()
        solid(0xFF8E2422.toInt()); c.drawRoundRect(RectF(7.4f, 3.2f, 8.6f, 6.2f), 0.5f, 0.5f, p); c.drawRoundRect(RectF(15.4f, 3.2f, 16.6f, 6.2f), 0.5f, 0.5f, p)
        val day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH).toString()
        p.reset(); p.isAntiAlias = true; p.color = 0xFF2E343B.toInt(); p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        p.textSize = 9f; p.textAlign = Paint.Align.CENTER
        c.drawText(day, 12f, 18.3f, p)
    }

    private fun music(c: Canvas) {
        bg(c, 0xFFFF8CCB.toInt(), 0xFFC2287A.toInt())
        val n = Path()
        n.addOval(RectF(4.6f, 14.6f, 10f, 19.2f), Path.Direction.CW)
        n.addOval(RectF(13.6f, 12.8f, 19f, 17.4f), Path.Direction.CW)
        n.addRect(RectF(8.6f, 5.4f, 10f, 17f), Path.Direction.CW)
        n.addRect(RectF(17.6f, 3.6f, 19f, 15f), Path.Direction.CW)
        val beam = Path(); beam.moveTo(8.6f, 5.4f); beam.lineTo(19f, 3.4f); beam.lineTo(19f, 6.6f); beam.lineTo(8.6f, 8.6f); beam.close()
        n.op(beam, Path.Op.UNION)
        raised(c, n, 3.4f, 19.2f)
    }

    private fun calculator(c: Canvas) {
        bg(c, 0xFF6E7A86.toInt(), 0xFF2C333B.toInt())
        raised(c, rrect(5f, 3f, 19f, 21f, 1.8f), 3f, 21f, 0xFFF4F6F8.toInt(), 0xFFD5DBE1.toInt())
        solid(0xFF3D4650.toInt()); c.drawRoundRect(RectF(6.4f, 4.5f, 17.6f, 8.4f), 0.7f, 0.7f, p)
        solid(0xFF9CF0B0.toInt()); c.drawRect(13.4f, 5.9f, 16.6f, 7f, p)
        for (row in 0..2) for (col in 0..2) {
            val x = 6.6f + col * 3.75f; val y = 9.8f + row * 3.6f
            solid(if (col == 2) 0xFFFF9A3C.toInt() else 0xFFB8C2CC.toInt())
            c.drawRoundRect(RectF(x, y, x + 3f, y + 2.8f), 0.6f, 0.6f, p)
        }
    }

    private fun files(c: Canvas) {
        bg(c, 0xFF8BD2FF.toInt(), 0xFF3B86DB.toInt())
        val back = Path(); back.moveTo(3.5f, 6.5f); back.quadTo(3.5f, 5f, 5f, 5f); back.lineTo(9.6f, 5f); back.lineTo(11.4f, 7f); back.lineTo(19f, 7f)
        back.quadTo(20.5f, 7f, 20.5f, 8.5f); back.lineTo(20.5f, 18f); back.lineTo(3.5f, 18f); back.close()
        raised(c, back, 5f, 18f, 0xFFF2B22A.toInt(), 0xFFD9921A.toInt())
        solid(Color.WHITE); c.drawRect(5.2f, 8.4f, 18.8f, 12f, p)
        raised(c, rrect(3.5f, 10f, 20.5f, 19f, 1.3f), 10f, 19f, 0xFFFFD35A.toInt(), 0xFFF5AE22.toInt(), 0.2f)
    }

    private fun maps(c: Canvas) {
        bg(c, 0xFFCDEFA6.toInt(), 0xFF86C857.toInt())
        // roads
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.BUTT
        p.color = Color.WHITE; p.strokeWidth = 3f; c.drawLine(-2f, 18f, 26f, 6f, p)
        p.strokeWidth = 1.8f; c.drawLine(7f, -2f, 14f, 26f, p)
        p.color = 0xFFFFD54A.toInt(); p.strokeWidth = 0.4f; c.drawLine(-2f, 18f, 26f, 6f, p)
        p.style = Paint.Style.FILL
        solid(0xFF7CC4F2.toInt()); c.drawRoundRect(RectF(15.5f, 13.5f, 26f, 26f), 3f, 3f, p)
        // pin
        val pin = Path()
        pin.moveTo(12f, 20.5f)
        pin.cubicTo(8.8f, 16.4f, 6.6f, 13.4f, 6.6f, 9.6f)
        pin.cubicTo(6.6f, 6.6f, 9f, 4.2f, 12f, 4.2f)
        pin.cubicTo(15f, 4.2f, 17.4f, 6.6f, 17.4f, 9.6f)
        pin.cubicTo(17.4f, 13.4f, 15.2f, 16.4f, 12f, 20.5f)
        pin.close()
        pin.addCircle(12f, 9.6f, 2.2f, Path.Direction.CCW)
        raised(c, pin, 4.2f, 20.5f, 0xFFFF6B5E.toInt(), 0xFFD8302A.toInt(), 0.35f)
    }

    private fun mail(c: Canvas) {
        bg(c, 0xFF7CC6FF.toInt(), 0xFF2C78DE.toInt())
        raised(c, rrect(3.5f, 6f, 20.5f, 18.5f, 1.4f), 6f, 18.5f)
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeWidth = 0.9f; p.color = 0xFFB4C2D0.toInt()
        val flap = Path(); flap.moveTo(4.3f, 7f); flap.lineTo(12f, 13f); flap.lineTo(19.7f, 7f); c.drawPath(flap, p)
        p.strokeWidth = 0.6f; c.drawLine(4.3f, 17.6f, 10f, 12f, p); c.drawLine(19.7f, 17.6f, 14f, 12f, p)
        p.style = Paint.Style.FILL
        solid(0xFFFF5A4E.toInt()); c.drawCircle(18.2f, 6.4f, 2.3f, p)
    }

    private fun notes(c: Canvas) {
        bg(c, 0xFFFFE680.toInt(), 0xFFF2B21F.toInt())
        raised(c, rrect(5f, 3.5f, 19f, 20.5f, 1f), 3.5f, 20.5f, Color.WHITE, 0xFFF4F1E6.toInt())
        solid(0xFFE9524A.toInt()); c.drawRect(5f, 3.5f, 19f, 6.2f, p)
        solid(0xFFA9C8EA.toInt()); for (i in 0..4) c.drawRect(6.6f, 8.9f + i * 2.3f, 17.4f, 9.3f + i * 2.3f, p)
        solid(0x66E9524A); c.drawRect(8.3f, 6.2f, 8.6f, 20.5f, p)
        // pencil
        c.save(); c.rotate(40f, 16f, 15f)
        solid(0x40000000); c.drawRect(15f, 6.8f, 17.4f, 18.6f, p)
        solid(0xFFFFB02E.toInt()); c.drawRect(15f, 6f, 17.4f, 17.6f, p)
        solid(0xFFFF8A8A.toInt()); c.drawRect(15f, 4.8f, 17.4f, 6f, p)
        val tip = Path(); tip.moveTo(15f, 17.6f); tip.lineTo(17.4f, 17.6f); tip.lineTo(16.2f, 20.2f); tip.close()
        solid(0xFFF2D3A2.toInt()); c.drawPath(tip, p)
        c.restore()
    }

    private fun guitar(c: Canvas) {
        bg(c, 0xFFFF9A5A.toInt(), 0xFFD9472B.toInt())
        c.save(); c.rotate(-38f, 12f, 12f)
        // neck and head
        solid(0x47000000); c.drawRect(11f, 1.6f, 13f, 12.6f, p)
        solid(0xFF3A2416.toInt()); c.drawRect(11f, 1f, 13f, 12f, p)
        solid(0xFF2B1A10.toInt()); c.drawRoundRect(RectF(10.2f, -0.6f, 13.8f, 2.6f), 0.7f, 0.7f, p)
        solid(0xFFCFD3D8.toInt()); for (k in 0..2) c.drawRect(11f, 3.4f + k * 2.6f, 13f, 3.75f + k * 2.6f, p)
        // body: two rounded bouts
        val b = Path()
        b.addOval(RectF(7.4f, 10f, 16.6f, 17.2f), Path.Direction.CW)
        b.addOval(RectF(6f, 14.2f, 18f, 23.6f), Path.Direction.CW)
        val u = Path(); u.op(b, Path.Op.UNION)
        raised(c, u, 10f, 23.6f, 0xFFF6CF8E.toInt(), 0xFFD9A35A.toInt(), 0.35f)
        solid(0xFF2A1A0C.toInt()); c.drawCircle(12f, 15.2f, 1.9f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 0.4f; p.color = 0xFF8A5A2A.toInt(); c.drawCircle(12f, 15.2f, 2.5f, p); p.style = Paint.Style.FILL
        solid(0xFF2B1A10.toInt()); c.drawRoundRect(RectF(9.6f, 19.6f, 14.4f, 20.8f), 0.4f, 0.4f, p)
        solid(0xBBFFFFFF.toInt()); for (k in 0..3) c.drawRect(11.25f + k * 0.5f, 2f, 11.45f + k * 0.5f, 20.2f, p)
        c.restore()
    }

    private fun brightness(c: Canvas) {
        bg(c, 0xFF7F8CFF.toInt(), 0xFF3C3FC4.toInt())
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 1.7f
        for (i in 0 until 8) {
            val a = i * Math.PI / 4
            val x0 = 12f + (cos(a) * 6.6f).toFloat(); val y0 = 12f + (sin(a) * 6.6f).toFloat()
            val x1 = 12f + (cos(a) * 8.9f).toFloat(); val y1 = 12f + (sin(a) * 8.9f).toFloat()
            p.color = 0x47000000; c.drawLine(x0, y0 + 0.6f, x1, y1 + 0.6f, p)
            p.color = 0xFFFFE066.toInt(); c.drawLine(x0, y0, x1, y1, p)
        }
        p.style = Paint.Style.FILL
        raised(c, circle(12f, 12f, 4.9f), 7f, 17f, 0xFFFFF4A8.toInt(), 0xFFFFC22E.toInt(), 0.3f)
        // half moon cut: night side, it's a brightness/quick settings button
        c.save(); c.clipRect(12f, 0f, 24f, 24f)
        solid(0x33FFFFFF); c.drawCircle(12f, 12f, 4.9f, p)
        c.restore()
    }

    private fun alerts(c: Canvas) {
        bg(c, 0xFFFF9466.toInt(), 0xFFE2412F.toInt())
        val m = android.graphics.Matrix(); m.setScale(0.82f, 0.82f, 12f, 12.4f)
        val bell = SvgPath.parse("M12 22c1.1 0 2-.9 2-2h-4c0 1.1.89 2 2 2zm6-6v-5c0-3.07-1.64-5.64-4.5-6.32V4c0-.83-.67-1.5-1.5-1.5s-1.5.67-1.5 1.5v.68C7.63 5.36 6 7.92 6 11v5l-2 2v1h16v-1l-2-2z")
        bell.transform(m)
        raised(c, bell, 3f, 21f, Color.WHITE, 0xFFFFE6D6.toInt())
        solid(0xFFFFD43B.toInt()); c.drawCircle(17.6f, 6.4f, 2.4f, p)
        solid(0xFFFFF3B0.toInt()); c.drawCircle(17.1f, 5.8f, 0.9f, p)
    }

    private fun weather(c: Canvas) {
        bg(c, 0xFF84D4FF.toInt(), 0xFF2F8EE0.toInt())
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.shader = RadialGradient(8.5f, 8f, 5.5f, 0xFFFFF27A.toInt(), 0xFFFFB321.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(9.5f, 9f, 4.6f, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.strokeCap = Paint.Cap.ROUND; p.color = 0xFFFFD84A.toInt()
        for (i in 0 until 8) {
            val a = i * Math.PI / 4
            c.drawLine(9.5f + (cos(a) * 6f).toFloat(), 9f + (sin(a) * 6f).toFloat(), 9.5f + (cos(a) * 7.4f).toFloat(), 9f + (sin(a) * 7.4f).toFloat(), p)
        }
        p.style = Paint.Style.FILL
        val cl = Path()
        cl.addCircle(10.5f, 15.5f, 3.4f, Path.Direction.CW)
        cl.addCircle(14.6f, 13.2f, 4.2f, Path.Direction.CW)
        cl.addCircle(18.3f, 16f, 2.8f, Path.Direction.CW)
        cl.addRoundRect(RectF(7.1f, 15.4f, 21.1f, 18.9f), 1.7f, 1.7f, Path.Direction.CW)
        val u = Path(); u.op(cl, Path.Op.UNION)
        raised(c, u, 9f, 19f, Color.WHITE, 0xFFDDE8F2.toInt(), 0.22f)
    }
}

/**
 * Sticker-style applet icons: a white glyph with a coloured outline, a thick white
 * sticker border and a soft shadow, sitting straight on the strip. Original drawings.
 */
object Stickers {
    enum class Kind(val color: Int) {
        PHONE(0xFF34B95A.toInt()), MESSAGES(0xFF13B3A5.toInt()), CONTACTS(0xFFF58C1F.toInt()),
        BROWSER(0xFF2F7FEA.toInt()), CAMERA(0xFFE2B007.toInt()), NOTES(0xFFE85D8A.toInt()), MUSIC(0xFF8A5CF0.toInt())
    }

    fun render(kind: Kind, px: Int): Bitmap {
        val inner = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(inner)
        val box = px * 0.66f
        c.translate((px - box) / 2f, (px - box) / 2f - px * 0.02f)
        c.scale(box / 24f, box / 24f)
        glyph(c, kind)

        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val mask = inner.extractAlpha()
        val r = px * 0.065f
        val sp = Paint(Paint.ANTI_ALIAS_FLAG)
        // shadow
        sp.color = 0x55000000
        sp.maskFilter = android.graphics.BlurMaskFilter(r * 0.9f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        for (i in 0 until 16) {
            val a = i * Math.PI / 8
            oc.drawBitmap(mask, (cos(a) * r).toFloat(), (sin(a) * r).toFloat() + r * 0.75f, sp)
        }
        sp.maskFilter = null
        // white sticker border
        sp.color = Color.WHITE
        for (i in 0 until 24) {
            val a = i * Math.PI / 12
            oc.drawBitmap(mask, (cos(a) * r).toFloat(), (sin(a) * r).toFloat(), sp)
        }
        oc.drawBitmap(inner, 0f, 0f, null)
        mask.recycle(); inner.recycle()
        return out
    }

    private fun glyph(c: Canvas, k: Kind) {
        val col = k.color
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeWidth = 2.3f; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
        val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col }
        fun both(path: Path) { c.drawPath(path, fill); c.drawPath(path, line) }
        when (k) {
            Kind.PHONE -> {
                val h = SvgPath.parse("M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z")
                val m = android.graphics.Matrix(); m.setScale(0.92f, 0.92f, 12f, 12f); h.transform(m)
                both(h)
            }
            Kind.MESSAGES -> {
                val b = Path(); b.addRoundRect(RectF(2.5f, 3.5f, 21.5f, 16.5f), 4f, 4f, Path.Direction.CW)
                val t = Path(); t.moveTo(6.5f, 15f); t.lineTo(5.5f, 21f); t.lineTo(12f, 16f); t.close()
                b.op(t, Path.Op.UNION)
                both(b)
                for (i in 0..2) c.drawCircle(7.6f + i * 4.4f, 10f, 1.45f, solid)
            }
            Kind.CONTACTS -> {
                val card = Path(); card.addCircle(12f, 12f, 9.6f, Path.Direction.CW)
                both(card)
                c.save(); c.clipPath(Path().apply { addCircle(12f, 12f, 8.4f, Path.Direction.CW) })
                c.drawCircle(12f, 9.4f, 3.3f, solid)
                c.drawRoundRect(RectF(5.6f, 14f, 18.4f, 24f), 6f, 6f, solid)
                c.restore()
            }
            Kind.BROWSER -> {
                val g = Path(); g.addCircle(12f, 12f, 9.6f, Path.Direction.CW)
                both(g)
                line.strokeWidth = 1.8f
                c.drawOval(RectF(7.6f, 2.6f, 16.4f, 21.4f), line)
                c.drawLine(12f, 2.6f, 12f, 21.4f, line)
                c.drawLine(2.6f, 12f, 21.4f, 12f, line)
                c.drawLine(4.2f, 7.6f, 19.8f, 7.6f, line)
                c.drawLine(4.2f, 16.4f, 19.8f, 16.4f, line)
            }
            Kind.NOTES -> {
                c.save(); c.rotate(-8f, 12f, 12f)
                both(Path().apply { addRoundRect(RectF(4f, 2.8f, 18.5f, 21.2f), 2.4f, 2.4f, Path.Direction.CW) })
                line.strokeWidth = 1.7f
                c.drawLine(7.4f, 8.2f, 15f, 8.2f, line); c.drawLine(7.4f, 12.2f, 15f, 12.2f, line); c.drawLine(7.4f, 16.2f, 11.6f, 16.2f, line)
                c.restore()
                // a pen resting across the page
                c.save(); c.rotate(42f, 17.5f, 15f)
                line.strokeWidth = 2.1f
                val pen = Path().apply { addRoundRect(RectF(15.6f, 7.2f, 19.4f, 19f), 1.2f, 1.2f, Path.Direction.CW) }
                c.drawPath(pen, fill); c.drawPath(pen, line)
                val tip = Path(); tip.moveTo(15.6f, 19.4f); tip.lineTo(19.4f, 19.4f); tip.lineTo(17.5f, 22.6f); tip.close()
                c.drawPath(tip, solid)
                c.restore()
            }
            Kind.MUSIC -> {
                // a record with a note on its label
                both(Path().apply { addCircle(12f, 12f, 9.6f, Path.Direction.CW) })
                line.strokeWidth = 1.2f
                c.drawCircle(12f, 12f, 6.8f, line)
                c.drawCircle(12f, 12f, 4.4f, solid)
                fill.color = Color.WHITE
                c.drawCircle(11.1f, 13.6f, 1.25f, fill)
                c.drawRect(11.9f, 9.3f, 12.7f, 13.6f, fill)
                c.drawRect(11.9f, 9.3f, 14.4f, 10.2f, fill)
            }
            Kind.CAMERA -> {
                both(Path().apply { addRoundRect(RectF(8f, 3.6f, 16f, 8f), 1.4f, 1.4f, Path.Direction.CW) })
                both(Path().apply { addRoundRect(RectF(2.5f, 6.8f, 21.5f, 19.8f), 3f, 3f, Path.Direction.CW) })
                c.drawCircle(12f, 13.2f, 4f, line)
                c.drawCircle(12f, 13.2f, 1.6f, solid)
                c.drawCircle(18.2f, 9.7f, 0.95f, solid)
            }
        }
    }
}

/** Icons the user picked from their own pictures. Stored only on the phone. */
object CustomIcons {
    private fun dir(ctx: Context) = File(ctx.filesDir, "icons").apply { mkdirs() }

    private fun name(key: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return d.joinToString("") { "%02x".format(it) } + ".png"
    }

    fun file(ctx: Context, key: String): File = File(dir(ctx), name(key))
    fun has(ctx: Context, key: String) = file(ctx, key).exists()
    fun count(ctx: Context) = dir(ctx).listFiles()?.size ?: 0
    fun reset(ctx: Context, key: String) { file(ctx, key).delete() }
    fun resetAll(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }

    fun load(ctx: Context, key: String): Bitmap? {
        val f = file(ctx, key)
        if (!f.exists()) return null
        return runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()
    }

    /** Centre-crops the picture to a square and keeps a 320px copy. */
    fun set(ctx: Context, key: String, uri: Uri): Boolean = runCatching {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 320) sample *= 2
        val src = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return false
        val side = min(src.width, src.height)
        val out = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val sx = (src.width - side) / 2; val sy = (src.height - side) / 2
        Canvas(out).drawBitmap(src, android.graphics.Rect(sx, sy, sx + side, sy + side), RectF(0f, 0f, 320f, 320f), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        src.recycle()
        file(ctx, key).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        out.recycle()
        true
    }.getOrDefault(false)
}
