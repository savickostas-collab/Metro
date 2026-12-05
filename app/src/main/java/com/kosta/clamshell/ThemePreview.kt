package com.kosta.clamshell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader

/** Small two-screen thumbnails of themes, cached. */
object ThemePreview {
    private val cache = HashMap<String, Bitmap>()

    fun forget(id: String) { cache.keys.removeAll { it.startsWith(id) } }

    fun get(ctx: Context, t: HomeTheme, systemDark: Boolean, wPx: Int): Bitmap {
        val key = t.id + "|" + systemDark + "|" + wPx
        cache[key]?.let { return it }
        val d = ctx.resources.displayMetrics.density
        val w = wPx; val h = (wPx * 1.27f).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val pal = t.palette(systemDark)
        val topH = (h * 0.42f).toInt()
        val gap = (h * 0.05f).toInt()
        val sd = d * (wPx / (104f * d)) * 0.55f
        c.drawColor(0xFF2B3038.toInt())
        runCatching {
            val tb = Bitmap.createBitmap(w, topH, Bitmap.Config.ARGB_8888)
            val tc = Canvas(tb)
            t.buildTop(tc, w.toFloat(), topH.toFloat(), pal, sd)
            if (t.animatedTop) t.drawTop(tc, RectF(0f, 0f, w.toFloat(), topH.toFloat()), 3.3f, sd)
            c.drawBitmap(tb, 0f, 0f, null)
        }
        val by = topH + gap
        val bh = h - by
        runCatching {
            val bb = Bitmap.createBitmap(w, bh, Bitmap.Config.ARGB_8888)
            val bc = Canvas(bb)
            t.buildBottom(bc, w.toFloat(), bh.toFloat(), pal, sd)
            if (t.animatedBottom) t.drawBottom(bc, RectF(0f, 0f, w.toFloat(), bh.toFloat()), 3.3f, 0f, sd)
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
        cache[key] = b
        return b
    }
}
