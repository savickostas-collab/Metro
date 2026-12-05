package com.savickostas.dualscreen

import android.graphics.Color

/** One colour scheme for the whole "console": body, both screens, tiles and accent. */
data class DsTheme(
    val name: String,
    val body: Int,          // the console shell around the screens
    val hinge: Int,         // the hinge bar between the screens
    val screenTop: Int,     // screen gradient, top colour
    val screenBottom: Int,  // screen gradient, bottom colour
    val bezel: Int,         // thin border around each screen
    val tile: Int,
    val tileStroke: Int,
    val accent: Int,        // selection highlight, buttons
    val text: Int,
    val subText: Int,
    val isLight: Boolean,
)

private fun c(hex: String) = Color.parseColor(hex)

object Themes {
    val all = listOf(
        DsTheme(
            "Silver", body = c("#C9D0D6"), hinge = c("#9AA3AB"),
            screenTop = c("#FFFFFF"), screenBottom = c("#E4E9ED"), bezel = c("#7D868E"),
            tile = c("#FFFFFF"), tileStroke = c("#C7CFD6"), accent = c("#1FA3DE"),
            text = c("#353C43"), subText = c("#76808A"), isLight = true,
        ),
        DsTheme(
            "Midnight", body = c("#14171D"), hinge = c("#262B34"),
            screenTop = c("#202736"), screenBottom = c("#0E1219"), bezel = c("#000000"),
            tile = c("#2A3242"), tileStroke = c("#3C465A"), accent = c("#5AC8FA"),
            text = c("#E9EEF6"), subText = c("#9AA6B8"), isLight = false,
        ),
        DsTheme(
            "Flame Red", body = c("#C4261C"), hinge = c("#8F1810"),
            screenTop = c("#FFFFFF"), screenBottom = c("#FFE6E3"), bezel = c("#6E120C"),
            tile = c("#FFFFFF"), tileStroke = c("#F0BDB8"), accent = c("#E03224"),
            text = c("#4E1A16"), subText = c("#9C5C56"), isLight = true,
        ),
        DsTheme(
            "Aqua Blue", body = c("#1C8FD0"), hinge = c("#13679A"),
            screenTop = c("#F4FBFF"), screenBottom = c("#CFEBFA"), bezel = c("#0B4A70"),
            tile = c("#FFFFFF"), tileStroke = c("#A7D7F1"), accent = c("#0088CC"),
            text = c("#0F3550"), subText = c("#4E7690"), isLight = true,
        ),
        DsTheme(
            "Coral Pink", body = c("#F07AA2"), hinge = c("#C9557D"),
            screenTop = c("#FFF7FA"), screenBottom = c("#FFD9E6"), bezel = c("#8E2E52"),
            tile = c("#FFFFFF"), tileStroke = c("#F6B9CF"), accent = c("#EC4C85"),
            text = c("#5A1E35"), subText = c("#A05A75"), isLight = true,
        ),
        DsTheme(
            "Mint", body = c("#3DBB83"), hinge = c("#2A8C61"),
            screenTop = c("#F5FFF9"), screenBottom = c("#CDF3DD"), bezel = c("#1C5E40"),
            tile = c("#FFFFFF"), tileStroke = c("#A9E3C3"), accent = c("#13A862"),
            text = c("#16452F"), subText = c("#4F8068"), isLight = true,
        ),
        DsTheme(
            "Cosmos", body = c("#1A1030"), hinge = c("#2C1D4D"),
            screenTop = c("#2B1C4E"), screenBottom = c("#0F0820"), bezel = c("#000000"),
            tile = c("#34255A"), tileStroke = c("#4D3A80"), accent = c("#C08CFF"),
            text = c("#F0E9FF"), subText = c("#A99CC9"), isLight = false,
        ),
    )

    fun byName(name: String?) = all.firstOrNull { it.name == name } ?: all.first()
}
