package com.kosta.clamshell

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/** Small 24x24 glyphs drawn with paths and primitives. */
object Glyphs {
    const val SUN = 0
    const val PHONE = 1
    const val MESSAGE = 2
    const val CONTACTS = 3
    const val GLOBE = 4
    const val CAMERA = 5
    const val BELL = 6
    const val INFO = 7
    const val TRASH = 8
    const val HOME = 9
    const val MINUS = 10
    const val PLUS = 11
    const val GEAR = 12
    const val BOLT = 13
    const val CLOCK = 14

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val r = RectF()

    private val PATHS = HashMap<String, Path>()
    private fun svg(d: String): Path = PATHS.getOrPut(d) { SvgPath.parse(d) }

    private const val P_CALL =
        "M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z"
    private const val P_CHAT =
        "M20 2H4c-1.1 0-1.99.9-1.99 2L2 22l4-4h14c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2z"
    private const val P_PERSON =
        "M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z"
    private const val P_BELL =
        "M12 22c1.1 0 2-.9 2-2h-4c0 1.1.89 2 2 2zm6-6v-5c0-3.07-1.64-5.64-4.5-6.32V4c0-.83-.67-1.5-1.5-1.5s-1.5.67-1.5 1.5v.68C7.63 5.36 6 7.92 6 11v5l-2 2v1h16v-1l-2-2z"
    private const val P_TRASH =
        "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z"
    private const val P_HOME = "M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z"
    private const val P_BOLT = "M13.5 1.5L4.5 13.5h6l-1.5 9 9.5-13h-6.2l1.2-8z"

    /** Draws glyph [id] centred at (cx, cy) in a box [size] wide. [bg] is used for cut-outs. */
    fun draw(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, color: Int, bg: Int) {
        val s = size / 24f
        c.save()
        c.translate(cx - size / 2f, cy - size / 2f)
        c.scale(s, s)
        fill.color = color
        hole.color = bg
        stroke.color = color
        stroke.strokeWidth = 2f
        when (id) {
            SUN -> {
                c.drawCircle(12f, 12f, 4.3f, fill)
                stroke.strokeWidth = 2.1f
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4
                    c.drawLine(
                        (12 + cos(a) * 7.0).toFloat(), (12 + sin(a) * 7.0).toFloat(),
                        (12 + cos(a) * 9.8).toFloat(), (12 + sin(a) * 9.8).toFloat(), stroke
                    )
                }
            }
            PHONE -> c.drawPath(svg(P_CALL), fill)
            MESSAGE -> {
                c.drawPath(svg(P_CHAT), fill)
                c.drawCircle(8f, 10f, 1.35f, hole)
                c.drawCircle(12f, 10f, 1.35f, hole)
                c.drawCircle(16f, 10f, 1.35f, hole)
            }
            CONTACTS -> c.drawPath(svg(P_PERSON), fill)
            GLOBE -> {
                stroke.strokeWidth = 1.8f
                c.drawCircle(12f, 12f, 9f, stroke)
                r.set(7.6f, 3f, 16.4f, 21f); c.drawOval(r, stroke)
                c.drawLine(3f, 12f, 21f, 12f, stroke)
                c.drawLine(12f, 3f, 12f, 21f, stroke)
                c.drawLine(4.6f, 7.6f, 19.4f, 7.6f, stroke)
                c.drawLine(4.6f, 16.4f, 19.4f, 16.4f, stroke)
            }
            CAMERA -> {
                r.set(2.5f, 6.8f, 21.5f, 19.5f); c.drawRoundRect(r, 2.6f, 2.6f, fill)
                val p = Path(); p.moveTo(7.6f, 7.2f); p.lineTo(9.3f, 4.3f); p.lineTo(14.7f, 4.3f); p.lineTo(16.4f, 7.2f); p.close()
                c.drawPath(p, fill)
                c.drawCircle(12f, 13.1f, 4.4f, hole)
                c.drawCircle(12f, 13.1f, 2.6f, fill)
                c.drawCircle(18.4f, 9.4f, 0.9f, hole)
            }
            BELL -> c.drawPath(svg(P_BELL), fill)
            INFO -> {
                stroke.strokeWidth = 2f
                c.drawCircle(12f, 12f, 9.2f, stroke)
                c.drawCircle(12f, 7.6f, 1.45f, fill)
                stroke.strokeWidth = 2.6f
                c.drawLine(12f, 11f, 12f, 17f, stroke)
            }
            TRASH -> c.drawPath(svg(P_TRASH), fill)
            HOME -> c.drawPath(svg(P_HOME), fill)
            MINUS -> { stroke.strokeWidth = 2.8f; c.drawLine(6f, 12f, 18f, 12f, stroke) }
            PLUS -> {
                stroke.strokeWidth = 2.8f
                c.drawLine(6f, 12f, 18f, 12f, stroke); c.drawLine(12f, 6f, 12f, 18f, stroke)
            }
            GEAR -> {
                for (i in 0 until 8) {
                    c.save(); c.rotate(i * 45f, 12f, 12f)
                    r.set(10.2f, 2.2f, 13.8f, 6.6f); c.drawRoundRect(r, 1f, 1f, fill)
                    c.restore()
                }
                c.drawCircle(12f, 12f, 6.8f, fill)
                c.drawCircle(12f, 12f, 2.9f, hole)
            }
            BOLT -> c.drawPath(svg(P_BOLT), fill)
            CLOCK -> {
                stroke.strokeWidth = 2f
                c.drawCircle(12f, 12f, 9f, stroke)
                c.drawLine(12f, 12f, 12f, 7f, stroke)
                c.drawLine(12f, 12f, 15.5f, 14f, stroke)
            }
        }
        c.restore()
    }
}

/** Minimal SVG path-data parser (M L H V C S Q Z, absolute and relative). */
object SvgPath {
    private val TOKEN = Regex("[MmLlHhVvCcSsQqZz]|-?(?:\\d+\\.?\\d*|\\.\\d+)")

    fun parse(d: String): Path {
        val toks = TOKEN.findAll(d).map { it.value }.toList()
        val p = Path()
        var k = 0
        var cmd = 'M'
        var cx = 0f; var cy = 0f; var sx = 0f; var sy = 0f
        var lcx = 0f; var lcy = 0f
        var prev = ' '
        fun num(): Float = toks[k++].toFloat()
        while (k < toks.size) {
            val t = toks[k]
            if (t[0].isLetter()) { cmd = t[0]; k++ }
            val rel = cmd.isLowerCase()
            val ox = if (rel) cx else 0f
            val oy = if (rel) cy else 0f
            when (cmd.uppercaseChar()) {
                'M' -> {
                    val x = num() + ox; val y = num() + oy
                    p.moveTo(x, y); cx = x; cy = y; sx = x; sy = y
                    cmd = if (rel) 'l' else 'L'
                }
                'L' -> { val x = num() + ox; val y = num() + oy; p.lineTo(x, y); cx = x; cy = y }
                'H' -> { val x = num() + ox; p.lineTo(x, cy); cx = x }
                'V' -> { val y = num() + oy; p.lineTo(cx, y); cy = y }
                'C' -> {
                    val x1 = num() + ox; val y1 = num() + oy
                    val x2 = num() + ox; val y2 = num() + oy
                    val x = num() + ox; val y = num() + oy
                    p.cubicTo(x1, y1, x2, y2, x, y); lcx = x2; lcy = y2; cx = x; cy = y
                }
                'S' -> {
                    val smooth = prev.uppercaseChar() == 'C' || prev.uppercaseChar() == 'S'
                    val x1 = if (smooth) 2 * cx - lcx else cx
                    val y1 = if (smooth) 2 * cy - lcy else cy
                    val x2 = num() + ox; val y2 = num() + oy
                    val x = num() + ox; val y = num() + oy
                    p.cubicTo(x1, y1, x2, y2, x, y); lcx = x2; lcy = y2; cx = x; cy = y
                }
                'Q' -> {
                    val x1 = num() + ox; val y1 = num() + oy
                    val x = num() + ox; val y = num() + oy
                    p.quadTo(x1, y1, x, y); cx = x; cy = y
                }
                'Z' -> { p.close(); cx = sx; cy = sy }
            }
            prev = cmd
        }
        return p
    }
}
