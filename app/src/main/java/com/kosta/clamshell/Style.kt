package com.kosta.clamshell

import android.graphics.Color

private fun c(hex: Long): Int = hex.toInt()

/** Console body colour. */
data class Shell(
    val name: String,
    val base: Int,
    val hi: Int,
    val lo: Int,
    val ink: Int,
    val isLight: Boolean,
)

/** Colours for the two screens. */
data class Palette(
    val dark: Boolean,
    val topA: Int, val topB: Int, val pattern: Int,
    val botA: Int, val botB: Int, val dots: Int,
    val statusBg: Int, val statusLine: Int, val statusText: Int,
    val text: Int, val subtext: Int,
    val frameTop: Int, val frameBot: Int, val frameEdge: Int,
    val emptyTop: Int, val emptyBot: Int, val emptyEdge: Int,
    val stripTop: Int, val stripBot: Int, val stripLine: Int,
    val btnTop: Int, val btnBot: Int, val btnEdge: Int, val glyph: Int,
    val track: Int, val thumbTop: Int, val thumbBot: Int, val thumbEdge: Int,
    val plate: Int, val zone: Int, val zoneEdge: Int,
    val shadow: Int,
    val accent: Int,
)

object Style {
    val SHELLS = listOf(
        Shell("Cosmo Black", c(0xFF2B3038), c(0xFF4A525D), c(0xFF14171B), c(0xFFDDE3E9), false),
        Shell("Aqua Blue", c(0xFF2FA6D4), c(0xFF86D8F2), c(0xFF17739C), c(0xFFFFFFFF), false),
        Shell("Flame Red", c(0xFFC7212C), c(0xFFF0636A), c(0xFF850E17), c(0xFFFFFFFF), false),
        Shell("Pearl White", c(0xFFE4E8EC), c(0xFFFFFFFF), c(0xFFB9C0C7), c(0xFF5A626B), true),
        Shell("Coral Pink", c(0xFFEC8397), c(0xFFFAC0CA), c(0xFFC0566A), c(0xFFFFFFFF), false),
        Shell("Midnight Blue", c(0xFF26407D), c(0xFF5375BE), c(0xFF13244B), c(0xFFE6ECF7), false),
        Shell("Lime Green", c(0xFF7AB834), c(0xFFB3E07A), c(0xFF4B8415), c(0xFFFFFFFF), false),
        Shell("Ice Purple", c(0xFF8C7BD0), c(0xFFC3B8F0), c(0xFF5E4DA2), c(0xFFFFFFFF), false),
    )

    val LIGHT = Palette(
        dark = false,
        topA = c(0xFFFFFFFF), topB = c(0xFFE3E9EF), pattern = c(0x0D2B5A7A),
        botA = c(0xFFF3F6F8), botB = c(0xFFE2E7EC), dots = c(0x14304A60),
        statusBg = c(0xB3FFFFFF), statusLine = c(0x1A000000), statusText = c(0xFF4A535C),
        text = c(0xFF353C43), subtext = c(0xFF838C95),
        frameTop = c(0xFFFFFFFF), frameBot = c(0xFFEDF1F4), frameEdge = c(0xFFC3CAD1),
        emptyTop = c(0xFFD7DDE3), emptyBot = c(0xFFE6EAEE), emptyEdge = c(0xFFC9D0D7),
        stripTop = c(0xFFFDFEFF), stripBot = c(0xFFE0E5EA), stripLine = c(0xFFC2C9D0),
        btnTop = c(0xFFFFFFFF), btnBot = c(0xFFDCE2E8), btnEdge = c(0xFFB3BCC5), glyph = c(0xFF5B656F),
        track = c(0xFFD0D7DE), thumbTop = c(0xFFFFFFFF), thumbBot = c(0xFFD9DFE5), thumbEdge = c(0xFFA9B3BD),
        plate = c(0xF2FFFFFF), zone = c(0xB3FFFFFF), zoneEdge = c(0xFF9FB4C6),
        shadow = c(0x40203040),
        accent = c(0xFF2AB4F0),
    )

    val DARK = Palette(
        dark = true,
        topA = c(0xFF2D333A), topB = c(0xFF181B1F), pattern = c(0x0FFFFFFF),
        botA = c(0xFF262B31), botB = c(0xFF1A1D21), dots = c(0x12FFFFFF),
        statusBg = c(0x66000000), statusLine = c(0x1FFFFFFF), statusText = c(0xFFE2E7EC),
        text = c(0xFFF0F3F6), subtext = c(0xFF98A2AC),
        frameTop = c(0xFF49515A), frameBot = c(0xFF363C43), frameEdge = c(0xFF5D666F),
        emptyTop = c(0xFF1A1E22), emptyBot = c(0xFF23282D), emptyEdge = c(0xFF30363C),
        stripTop = c(0xFF3A4048), stripBot = c(0xFF2A2F35), stripLine = c(0xFF14171A),
        btnTop = c(0xFF505862), btnBot = c(0xFF393F46), btnEdge = c(0xFF22262A), glyph = c(0xFFE4E9EE),
        track = c(0xFF16191C), thumbTop = c(0xFF68717B), thumbBot = c(0xFF4A525A), thumbEdge = c(0xFF22262A),
        plate = c(0xF0353B42), zone = c(0x80353B42), zoneEdge = c(0xFF5F7486),
        shadow = c(0x80000000),
        accent = c(0xFF3CC8FF),
    )

    fun mix(a: Int, b: Int, t: Float): Int {
        val u = 1f - t
        return Color.argb(
            (Color.alpha(a) * u + Color.alpha(b) * t).toInt(),
            (Color.red(a) * u + Color.red(b) * t).toInt(),
            (Color.green(a) * u + Color.green(b) * t).toInt(),
            (Color.blue(a) * u + Color.blue(b) * t).toInt(),
        )
    }

    fun alpha(color: Int, a: Float): Int =
        (color and 0x00FFFFFF) or ((Color.alpha(color) * a).toInt().coerceIn(0, 255) shl 24)
}
