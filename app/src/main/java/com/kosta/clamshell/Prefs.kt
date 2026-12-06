package com.kosta.clamshell

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("clamshell", Context.MODE_PRIVATE)

    var shell: Int
        get() = sp.getInt("shell", 1).coerceIn(0, Style.SHELLS.size - 1)
        set(v) = sp.edit().putInt("shell", v).apply()

    /** 0 = follow system, 1 = light, 2 = dark */
    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) = sp.edit().putInt("theme", v).apply()

    /** Theme id: a built-in id or "custom:<folder>". */
    var themeId: String
        get() = sp.getString("themeId", null) ?: when (theme) { 1 -> "basic_white"; 2 -> "basic_black"; else -> "basic" }
        set(v) = sp.edit().putString("themeId", v).apply()

    var music: Boolean
        get() = sp.getBoolean("music", true)
        set(v) = sp.edit().putBoolean("music", v).apply()

    /** 0..100 */
    var musicVolume: Int
        get() = sp.getInt("musicVolume", 55)
        set(v) = sp.edit().putInt("musicVolume", v.coerceIn(0, 100)).apply()

    /** Sound-effect volume, 0..100 */
    var sfxVolume: Int
        get() = sp.getInt("sfxVolume", 100)
        set(v) = sp.edit().putInt("sfxVolume", v.coerceIn(0, 100)).apply()

    /** Swap everyday apps' icons for Clamshell's own console-style ones. */
    var consoleIcons: Boolean
        get() = sp.getBoolean("consoleIcons", false)
        set(v) = sp.edit().putBoolean("consoleIcons", v).apply()

    /** Background for the Basic themes: "classic" or "tiles". */
    var basicPattern: String
        get() = sp.getString("basicPattern", "classic") ?: "classic"
        set(v) = sp.edit().putString("basicPattern", v).apply()

    /** Bumped whenever icons change so HOME reloads them. */
    var iconsVersion: Int
        get() = sp.getInt("iconsVersion", 0)
        set(v) = sp.edit().putInt("iconsVersion", v).apply()

    var autoUpdateCheck: Boolean
        get() = sp.getBoolean("autoUpdate", true)
        set(v) = sp.edit().putBoolean("autoUpdate", v).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit().putLong("lastUpdateCheck", v).apply()

    /** Newest build seen on GitHub (0 = none). */
    var latestSeen: Int
        get() = sp.getInt("latestSeen", 0)
        set(v) = sp.edit().putInt("latestSeen", v).apply()

    var lockScreen: Boolean
        get() = sp.getBoolean("lockScreen", false)
        set(v) = sp.edit().putBoolean("lockScreen", v).apply()

    var themeSfx: Boolean
        get() = sp.getBoolean("themeSfx", true)
        set(v) = sp.edit().putBoolean("themeSfx", v).apply()

    /** 0 = Normal, 1 = Tall, 2 = Taller */
    var topSize: Int
        get() = sp.getInt("topSize", 1).coerceIn(0, 2)
        set(v) = sp.edit().putInt("topSize", v).apply()

    /** "theme", "track:N", "themebgm:<id>" or "file" */
    var bgmChoice: String
        get() = sp.getString("bgmChoice", "theme") ?: "theme"
        set(v) = sp.edit().putString("bgmChoice", v).apply()

    var lockMusic: Boolean
        get() = sp.getBoolean("lockMusic", false)
        set(v) = sp.edit().putBoolean("lockMusic", v).apply()

    /** "same" (as HOME) or any [bgmChoice] value */
    var lockBgmChoice: String
        get() = sp.getString("lockBgm", "same") ?: "same"
        set(v) = sp.edit().putString("lockBgm", v).apply()

    var sounds: Boolean
        get() = sp.getBoolean("sounds", true)
        set(v) = sp.edit().putBoolean("sounds", v).apply()

    /** 3D depth, 0..100 (like the console's 3D slider). */
    var depth3d: Int
        get() = sp.getInt("depth3d", 65)
        set(v) = sp.edit().putInt("depth3d", v.coerceIn(0, 100)).apply()

    var tilt: Boolean
        get() = sp.getBoolean("tilt", true)
        set(v) = sp.edit().putBoolean("tilt", v).apply()

    var oneTap: Boolean
        get() = sp.getBoolean("oneTap", false)
        set(v) = sp.edit().putBoolean("oneTap", v).apply()

    var rows: Int
        get() = sp.getInt("rows", 5).coerceIn(HomeView.MIN_ROWS, HomeView.MAX_ROWS)
        set(v) = sp.edit().putInt("rows", v).apply()

    /** Which launcher HOME shows: "clamshell" or "plaza". */
    var launcherMode: String
        get() = sp.getString("launcherMode", "clamshell") ?: "clamshell"
        set(v) = sp.edit().putString("launcherMode", v).apply()

    var layoutInitialized: Boolean
        get() = sp.getBoolean("layoutInit", false)
        set(v) = sp.edit().putBoolean("layoutInit", v).apply()

    /** Slot layout; null = empty slot. */
    var layout: List<String?>
        get() {
            val raw = sp.getString("layout", null) ?: return emptyList()
            if (raw.isEmpty()) return emptyList()
            return raw.split('\n').map { it.ifEmpty { null } }
        }
        set(v) = sp.edit().putString("layout", v.joinToString("\n") { it ?: "" }).apply()

    fun resetLayout() {
        sp.edit().remove("layout").putBoolean("layoutInit", false).apply()
    }
}
