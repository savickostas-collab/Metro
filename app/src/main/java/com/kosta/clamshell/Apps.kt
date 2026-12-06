package com.kosta.clamshell

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.os.UserManager

class AppEntry(
    val key: String,
    val label: String,
    val subtitle: String,
    val icon: Bitmap,
    val component: ComponentName?,
    val user: UserHandle?,
    val isSystem: Boolean,
    val source: Any? = null,
)

object IconRenderer {
    /** Renders a launcher icon as full-bleed square art with rounded corners. */
    fun render(d: Drawable, size: Int, workBadge: Boolean = false): Bitmap {
        val art = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(art)
        if (d is AdaptiveIconDrawable) {
            val inset = size / 4
            d.background?.let { it.setBounds(-inset, -inset, size + inset, size + inset); it.draw(c) }
            d.foreground?.let { it.setBounds(-inset, -inset, size + inset, size + inset); it.draw(c) }
        } else {
            // Legacy icon: sit it on a soft white tile.
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = Color.BLACK; p.shader = LinearGradient(0f, 0f, 0f, size.toFloat(), Color.WHITE, 0xFFE9EEF2.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
            val pad = (size * 0.13f).toInt()
            d.setBounds(pad, pad, size - pad, size - pad)
            d.draw(c)
        }
        if (workBadge) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val r = size * 0.13f
            val cx = size - r * 1.35f
            p.color = Color.WHITE; c.drawCircle(cx, cx, r * 1.2f, p)
            p.color = 0xFFF57C00.toInt(); c.drawCircle(cx, cx, r, p)
        }
        return round(art, size, recycle = true)
    }

    /** Corner radius of icon art, shared with the grid's gloss. */
    const val CORNER = 0.13f

    /** Scales [art] to [size] and rounds its corners. */
    fun round(art: Bitmap, size: Int, recycle: Boolean = false): Bitmap {
        val src = if (art.width == size && art.height == size) art else Bitmap.createScaledBitmap(art, size, size, true)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val rad = size * CORNER
        oc.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), rad, rad, p)
        if (src !== art) src.recycle()
        if (recycle) art.recycle()
        return out
    }
}

class AppRepository(private val ctx: Context) {
    private val la = ctx.getSystemService(LauncherApps::class.java)
    private val um = ctx.getSystemService(UserManager::class.java)
    private val prefs = Prefs(ctx)
    @Volatile private var roles: Map<String, SystemIcons.Role> = emptyMap()

    /** Your own picture first, then the console-style system icon, then the app's real icon. */
    private fun iconFor(key: String, info: LauncherActivityInfo, user: UserHandle, px: Int): Bitmap {
        CustomIcons.load(ctx, key)?.let { return IconRenderer.round(it, px, recycle = true) }
        val me = Process.myUserHandle()
        if (prefs.consoleIcons && user == me) {
            roles[info.componentName.packageName]?.let { return IconRenderer.round(SystemIcons.render(it, px), px, recycle = true) }
        }
        return IconRenderer.render(info.getIcon(640), px, user != me)
    }

    fun load(iconPx: Int): List<AppEntry> {
        val out = ArrayList<AppEntry>()
        val me = Process.myUserHandle()
        roles = runCatching { SystemIcons.roles(ctx) }.getOrDefault(emptyMap())
        for (user in la.profiles) {
            val serial = um.getSerialNumberForUser(user)
            val list = runCatching { la.getActivityList(null, user) }.getOrDefault(emptyList())
            for (info in list) {
                val cn = info.componentName
                if (cn.packageName == ctx.packageName) continue
                val key = cn.flattenToString() + "#" + serial
                val label = info.label?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: cn.packageName
                val ai = info.applicationInfo
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                val ver = runCatching {
                    @Suppress("DEPRECATION")
                    ctx.packageManager.getPackageInfo(cn.packageName, 0).versionName
                }.getOrNull()
                val subtitle = if (ver.isNullOrBlank()) cn.packageName else "Ver. " + ver.take(18)
                val icon = runCatching { iconFor(key, info, user, iconPx) }
                    .getOrElse { blank(iconPx) }
                out.add(AppEntry(key, label, subtitle, icon, cn, user, isSystem, info))
            }
        }
        // Clamshell's own built-in apps
        val gcn = ComponentName(ctx, GuitarActivity::class.java)
        out.add(AppEntry(BUILTIN_GUITAR, "Guitar", "Clamshell · strum with the S Pen",
            CustomIcons.load(ctx, BUILTIN_GUITAR)?.let { IconRenderer.round(it, iconPx, recycle = true) }
                ?: IconRenderer.round(SystemIcons.render(SystemIcons.Role.GUITAR, iconPx), iconPx, recycle = true), gcn, me, true, BUILTIN))
        return out
    }

    companion object {
        const val BUILTIN = "builtin"
        const val BUILTIN_GUITAR = "builtin:guitar"
    }

    fun bannerIcon(app: AppEntry, px: Int): Bitmap? {
        if (app.source == BUILTIN) return CustomIcons.load(ctx, app.key)?.let { IconRenderer.round(it, px, recycle = true) }
            ?: IconRenderer.round(SystemIcons.render(SystemIcons.Role.GUITAR, px), px, recycle = true)
        val info = app.source as? LauncherActivityInfo ?: return null
        return runCatching { iconFor(app.key, info, app.user ?: Process.myUserHandle(), px) }.getOrNull()
    }

    private fun blank(px: Int): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.LTGRAY)
        return b
    }
}

object SlotLayout {
    /**
     * Keeps the saved arrangement, drops apps that are gone (leaving a gap, like the
     * real thing) and drops new apps into the first free slot.
     */
    fun reconcile(saved: List<String?>, apps: Map<String, AppEntry>, initialized: Boolean): MutableList<String?> {
        if (!initialized || saved.isEmpty()) {
            return apps.values.sortedBy { it.label.lowercase() }.map<AppEntry, String?> { it.key }.toMutableList()
        }
        val out: MutableList<String?> = saved.map { if (it != null && apps.containsKey(it)) it else null }.toMutableList()
        val seen = HashSet<String>()
        for (i in out.indices) {
            val k = out[i] ?: continue
            if (!seen.add(k)) out[i] = null
        }
        val fresh = apps.values.filter { it.key !in seen }.sortedBy { it.label.lowercase() }
        for (a in fresh) {
            val i = out.indexOf(null)
            if (i >= 0) out[i] = a.key else out.add(a.key)
        }
        trim(out)
        return out
    }

    fun trim(list: MutableList<String?>) {
        while (list.isNotEmpty() && list.last() == null) list.removeAt(list.size - 1)
    }
}
