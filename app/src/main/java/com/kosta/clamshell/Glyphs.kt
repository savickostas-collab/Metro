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
    const val PALETTE = 15
    const val MUSIC = 16
    const val GRID = 17
    const val LOCK = 18
    const val DOWNLOAD = 19
    const val STAR = 20
    const val BACK = 21
    const val SHELL = 22
    const val CHECK = 23
    const val PLAY = 24
    const val CLOSE = 25
    const val WIFI = 26
    const val BLUETOOTH = 27
    const val TORCH = 28
    const val MOON = 29
    const val ROTATE = 30
    const val VIBRATE = 31
    const val SPEAKER = 32
    const val MUTE = 33
    const val PREV = 34
    const val NEXT = 35
    const val PAUSE = 36
    const val PEN = 37
    const val ERASER = 38
    const val UNDO = 39
    const val NOTES = 40
    /** A TV with a tablet controller in front: "switch to the Plaza". */
    const val TV = 41
    /** Two stacked screens: "switch to Clamshell". */
    const val CLAMSHELL = 42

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
            PALETTE -> {
                val pal = Path()
                pal.moveTo(12f, 3f)
                pal.cubicTo(6.5f, 3f, 2.5f, 7f, 2.5f, 12f)
                pal.cubicTo(2.5f, 17f, 6.5f, 21f, 11.5f, 21f)
                pal.cubicTo(13.2f, 21f, 13.6f, 19.6f, 12.8f, 18.4f)
                pal.cubicTo(12f, 17.2f, 12.6f, 15.6f, 14.2f, 15.6f)
                pal.lineTo(16.5f, 15.6f)
                pal.cubicTo(19.3f, 15.6f, 21.5f, 13.6f, 21.5f, 10.8f)
                pal.cubicTo(21.5f, 6.4f, 17.3f, 3f, 12f, 3f)
                pal.close()
                c.drawPath(pal, fill)
                c.drawCircle(7.3f, 11.4f, 1.6f, hole); c.drawCircle(9.8f, 7.3f, 1.6f, hole)
                c.drawCircle(14.6f, 7.1f, 1.6f, hole); c.drawCircle(17.6f, 10.6f, 1.6f, hole)
            }
            MUSIC -> {
                c.drawCircle(7.5f, 17.5f, 3.2f, fill); c.drawCircle(17f, 15.5f, 3.2f, fill)
                r.set(9.2f, 4f, 10.7f, 17.5f); c.drawRect(r, fill)
                r.set(18.7f, 2.2f, 20.2f, 15.5f); c.drawRect(r, fill)
                val beam = Path(); beam.moveTo(9.2f, 4f); beam.lineTo(20.2f, 2f); beam.lineTo(20.2f, 5.6f); beam.lineTo(9.2f, 7.6f); beam.close()
                c.drawPath(beam, fill)
            }
            GRID -> {
                for (i in 0..1) for (j in 0..1) { r.set(3.5f + i * 9f, 3.5f + j * 9f, 11.5f + i * 9f, 11.5f + j * 9f); c.drawRoundRect(r, 2f, 2f, fill) }
            }
            LOCK -> {
                stroke.strokeWidth = 2.4f
                r.set(7.2f, 3f, 16.8f, 13f); c.drawArc(r, 180f, 180f, false, stroke)
                c.drawLine(7.2f, 8f, 7.2f, 11f, stroke); c.drawLine(16.8f, 8f, 16.8f, 11f, stroke)
                r.set(4.5f, 10.5f, 19.5f, 21f); c.drawRoundRect(r, 2.4f, 2.4f, fill)
                c.drawCircle(12f, 15f, 1.8f, hole)
                r.set(11.2f, 15f, 12.8f, 18.3f); c.drawRect(r, hole)
            }
            DOWNLOAD -> {
                stroke.strokeWidth = 2.6f
                c.drawLine(12f, 3f, 12f, 14.5f, stroke)
                c.drawLine(7f, 10f, 12f, 15f, stroke); c.drawLine(17f, 10f, 12f, 15f, stroke)
                c.drawLine(4f, 16.5f, 4f, 20f, stroke); c.drawLine(4f, 20f, 20f, 20f, stroke); c.drawLine(20f, 20f, 20f, 16.5f, stroke)
            }
            STAR -> {
                val st = Path()
                for (i in 0 until 10) {
                    val a = -Math.PI / 2 + i * Math.PI / 5
                    val rr = if (i % 2 == 0) 9.5 else 4.2
                    val x = (12 + cos(a) * rr).toFloat(); val y = (12.6 + sin(a) * rr).toFloat()
                    if (i == 0) st.moveTo(x, y) else st.lineTo(x, y)
                }
                st.close(); c.drawPath(st, fill)
            }
            BACK -> {
                stroke.strokeWidth = 2.8f
                c.drawLine(9f, 6f, 3.5f, 11.5f, stroke); c.drawLine(3.5f, 11.5f, 9f, 17f, stroke)
                val bp = Path(); bp.moveTo(3.5f, 11.5f); bp.lineTo(15f, 11.5f); bp.cubicTo(19f, 11.5f, 20.5f, 14f, 20.5f, 16.5f); bp.lineTo(20.5f, 19f)
                c.drawPath(bp, stroke)
            }
            SHELL -> {
                r.set(5f, 2.5f, 19f, 11f); c.drawRoundRect(r, 2f, 2f, fill)
                r.set(7f, 4.3f, 17f, 9.4f); c.drawRect(r, hole)
                r.set(4f, 11.8f, 20f, 13.2f); c.drawRoundRect(r, 0.7f, 0.7f, fill)
                r.set(5f, 14f, 19f, 21.5f); c.drawRoundRect(r, 2f, 2f, fill)
                r.set(9f, 15.3f, 15f, 19.6f); c.drawRect(r, hole)
            }
            CHECK -> {
                stroke.strokeWidth = 3f
                c.drawLine(4.5f, 12.5f, 9.5f, 17.5f, stroke); c.drawLine(9.5f, 17.5f, 19.5f, 6.5f, stroke)
            }
            PLAY -> {
                val pl = Path(); pl.moveTo(7.5f, 4.5f); pl.lineTo(19.5f, 12f); pl.lineTo(7.5f, 19.5f); pl.close()
                c.drawPath(pl, fill)
            }
            CLOSE -> {
                stroke.strokeWidth = 2.8f
                c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, stroke); c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, stroke)
            }
            WIFI -> {
                stroke.strokeWidth = 2.3f
                for ((i, rr) in listOf(9.2f, 6.1f, 3.1f).withIndex()) {
                    r.set(12f - rr * 1.25f, 18.5f - rr * 1.25f, 12f + rr * 1.25f, 18.5f + rr * 1.25f)
                    c.drawArc(r, 225f, 90f, false, stroke)
                    if (i == 2) Unit
                }
                c.drawCircle(12f, 18.6f, 1.6f, fill)
            }
            BLUETOOTH -> {
                stroke.strokeWidth = 2.1f
                val b = Path(); b.moveTo(6.5f, 7.5f); b.lineTo(17f, 16.5f); b.lineTo(12f, 21f); b.lineTo(12f, 3f); b.lineTo(17f, 7.5f); b.lineTo(6.5f, 16.5f)
                c.drawPath(b, stroke)
            }
            TORCH -> {
                val t = Path(); t.moveTo(7f, 2.5f); t.lineTo(17f, 2.5f); t.lineTo(17f, 6.5f); t.lineTo(14.6f, 10.5f); t.lineTo(14.6f, 21.5f); t.lineTo(9.4f, 21.5f); t.lineTo(9.4f, 10.5f); t.lineTo(7f, 6.5f); t.close()
                c.drawPath(t, fill)
                r.set(7.4f, 3.4f, 16.6f, 4.8f); c.drawRect(r, hole)
                c.drawCircle(12f, 14f, 1.3f, hole)
            }
            MOON -> {
                val mo = Path(); mo.addCircle(11.5f, 12.5f, 8.5f, Path.Direction.CW)
                val cut = Path(); cut.addCircle(16.5f, 8f, 7.2f, Path.Direction.CW)
                mo.op(cut, Path.Op.DIFFERENCE); c.drawPath(mo, fill)
            }
            ROTATE -> {
                stroke.strokeWidth = 2.1f
                r.set(4f, 4f, 20f, 20f); c.drawArc(r, -60f, 290f, false, stroke)
                val ah = Path(); ah.moveTo(20.6f, 3.8f); ah.lineTo(20.6f, 9.4f); ah.lineTo(15f, 9.4f); ah.close(); c.drawPath(ah, fill)
                r.set(9f, 8.5f, 15f, 15.5f); c.drawRoundRect(r, 1f, 1f, fill)
                r.set(10f, 13.2f, 14f, 14.4f); c.drawRect(r, hole)
            }
            VIBRATE -> {
                r.set(8f, 3.5f, 16f, 20.5f); c.drawRoundRect(r, 1.8f, 1.8f, fill)
                r.set(9.4f, 5.4f, 14.6f, 17.4f); c.drawRect(r, hole)
                stroke.strokeWidth = 1.7f
                c.drawLine(5f, 8.5f, 5f, 15.5f, stroke); c.drawLine(19f, 8.5f, 19f, 15.5f, stroke)
                c.drawLine(2.2f, 10.2f, 2.2f, 13.8f, stroke); c.drawLine(21.8f, 10.2f, 21.8f, 13.8f, stroke)
            }
            SPEAKER, MUTE -> {
                val sp = Path(); sp.moveTo(3.5f, 9f); sp.lineTo(7.5f, 9f); sp.lineTo(12.5f, 4.5f); sp.lineTo(12.5f, 19.5f); sp.lineTo(7.5f, 15f); sp.lineTo(3.5f, 15f); sp.close()
                c.drawPath(sp, fill)
                stroke.strokeWidth = 2f
                if (id == SPEAKER) {
                    r.set(9f, 7.5f, 17f, 16.5f); c.drawArc(r, -50f, 100f, false, stroke)
                    r.set(8.5f, 4f, 21f, 20f); c.drawArc(r, -50f, 100f, false, stroke)
                } else {
                    c.drawLine(15.5f, 9f, 21f, 15f, stroke); c.drawLine(21f, 9f, 15.5f, 15f, stroke)
                }
            }
            PREV, NEXT -> {
                c.save(); if (id == PREV) c.scale(-1f, 1f, 12f, 12f)
                val a = Path(); a.moveTo(4f, 5.5f); a.lineTo(13f, 12f); a.lineTo(4f, 18.5f); a.close(); c.drawPath(a, fill)
                val b = Path(); b.moveTo(11.5f, 5.5f); b.lineTo(20.5f, 12f); b.lineTo(11.5f, 18.5f); b.close(); c.drawPath(b, fill)
                c.restore()
            }
            PAUSE -> {
                r.set(6.2f, 4.5f, 10.2f, 19.5f); c.drawRoundRect(r, 1.2f, 1.2f, fill)
                r.set(13.8f, 4.5f, 17.8f, 19.5f); c.drawRoundRect(r, 1.2f, 1.2f, fill)
            }
            PEN -> {
                c.save(); c.rotate(45f, 12f, 12f)
                r.set(9.6f, 2.5f, 14.4f, 16.5f); c.drawRoundRect(r, 1.2f, 1.2f, fill)
                val t = Path(); t.moveTo(9.6f, 17.3f); t.lineTo(14.4f, 17.3f); t.lineTo(12f, 22f); t.close(); c.drawPath(t, fill)
                c.restore()
            }
            ERASER -> {
                c.save(); c.rotate(-40f, 12f, 12f)
                r.set(4.5f, 8f, 19.5f, 16f); c.drawRoundRect(r, 2f, 2f, stroke)
                r.set(4.5f, 8f, 10.5f, 16f); c.drawRoundRect(r, 2f, 2f, fill)
                c.restore()
                c.drawLine(9f, 20.5f, 20f, 20.5f, stroke)
            }
            UNDO -> {
                stroke.strokeWidth = 2.2f
                val a = Path(); a.moveTo(8f, 9f); a.lineTo(15f, 9f); a.cubicTo(18.5f, 9f, 20.5f, 11.5f, 20.5f, 14.25f); a.cubicTo(20.5f, 17f, 18.5f, 19.5f, 15f, 19.5f); a.lineTo(10f, 19.5f)
                c.drawPath(a, stroke)
                val h = Path(); h.moveTo(3.5f, 9f); h.lineTo(9f, 4.2f); h.lineTo(9f, 13.8f); h.close(); c.drawPath(h, fill)
            }
            NOTES -> {
                stroke.strokeWidth = 2f
                r.set(4f, 3f, 18f, 21f); c.drawRoundRect(r, 2f, 2f, stroke)
                c.drawLine(7.5f, 8f, 14.5f, 8f, stroke); c.drawLine(7.5f, 12f, 14.5f, 12f, stroke); c.drawLine(7.5f, 16f, 11.5f, 16f, stroke)
            }
            CLOCK -> {
                stroke.strokeWidth = 2f
                c.drawCircle(12f, 12f, 9f, stroke)
                c.drawLine(12f, 12f, 12f, 7f, stroke)
                c.drawLine(12f, 12f, 15.5f, 14f, stroke)
            }
            TV -> {
                // the TV
                stroke.strokeWidth = 1.9f
                r.set(2.5f, 3f, 21.5f, 15f); c.drawRoundRect(r, 2f, 2f, stroke)
                c.drawLine(9f, 18.2f, 15f, 18.2f, stroke)
                c.drawLine(12f, 15f, 12f, 18f, stroke)
                // the pad in front, cut out of the TV
                r.set(6f, 11f, 18f, 21.5f); c.drawRoundRect(r, 2.6f, 2.6f, hole)
                r.set(7f, 12f, 17f, 20.5f); c.drawRoundRect(r, 2.2f, 2.2f, fill)
                r.set(9.4f, 13.6f, 14.6f, 18.4f); c.drawRoundRect(r, 0.8f, 0.8f, hole)
            }
            CLAMSHELL -> {
                r.set(4.5f, 2.5f, 19.5f, 11f); c.drawRoundRect(r, 1.8f, 1.8f, fill)
                r.set(6.3f, 4.2f, 17.7f, 9.3f); c.drawRoundRect(r, 0.6f, 0.6f, hole)
                r.set(4.5f, 12.8f, 19.5f, 21.5f); c.drawRoundRect(r, 1.8f, 1.8f, fill)
                r.set(7.5f, 14.4f, 16.5f, 19.8f); c.drawRoundRect(r, 0.6f, 0.6f, hole)
                c.drawRect(5.5f, 11f, 18.5f, 12.8f, fill)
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
