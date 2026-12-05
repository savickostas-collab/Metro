package com.savickostas.dualscreen

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** A vertical gradient with a soft staggered dot pattern on top — the bottom screen's backdrop. */
class DotPatternDrawable(
    private val top: Int,
    private val bottom: Int,
    private val dotColor: Int,
    private val spacing: Float,
    private val radius: Float,
) : Drawable() {

    private val bgPaint = Paint()
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }

    override fun draw(canvas: Canvas) {
        val b = bounds
        bgPaint.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(b, bgPaint)
        var row = 0
        var y = b.top + spacing / 2
        while (y < b.bottom) {
            var x = b.left + spacing / 2 + if (row % 2 == 1) spacing / 2 else 0f
            while (x < b.right) {
                canvas.drawCircle(x, y, radius, dotPaint)
                x += spacing
            }
            y += spacing * 0.866f
            row++
        }
    }

    override fun setAlpha(alpha: Int) { dotPaint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { dotPaint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
