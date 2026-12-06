package com.kosta.clamshell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** "System Settings" in the style of the handheld: info on the top screen, big buttons below. */
@SuppressLint("ViewConstructor")
class SettingsView(context: Context, private val prefs: Prefs, private val host: Host) : ConsoleView(context) {

    interface Host {
        fun sfx(id: Int)
        fun close()
        fun applyLook()
        fun importThemes()
        fun findThemes()
        fun openHomeSettings()
        fun requestOverlay()
        fun requestNotifAccess()
        fun previewLock()
        fun lockChanged()
        fun checkUpdates()
        fun installUpdate()
        fun sortIcons()
        fun deleteTheme(t: ImportedTheme)
        fun systemDark(): Boolean
        fun overlayAllowed(): Boolean
        fun notifAllowed(): Boolean
        fun installedBuild(): Int
        fun importSounds()
        fun clearSounds()
        fun customSounds(): List<String>
        fun pickSoundFor(id: Int)
        fun previewSound(id: Int)
        fun resetSound(id: Int)
        /** "Built-in", "From theme" or the file name. */
        fun soundSource(id: Int): String
        fun isCustomSound(id: Int): Boolean
        fun musicOptions(forLock: Boolean): List<MusicChoice.Option>
        fun chooseMusic(key: String, forLock: Boolean)
        fun pickMusicFile()
        fun pageChanged(p: Page)
    }

    enum class Page(val title: String, val glyph: Int, val desc: String) {
        MAIN("System Settings", Glyphs.GEAR, "Change how Clamshell looks, sounds and behaves. Touch a button to open it."),
        THEMES("Themes", Glyphs.PALETTE, "Touch a theme to try it right away. Real 3DS themes can be imported from a Theme Plaza .zip, or a body_LZ.bin plus BGM.bcstm."),
        COLOR("Console Color", Glyphs.SHELL, "The colour of the console body around the screens."),
        SOUND("Sound", Glyphs.MUSIC, "Each theme has its own music. It only plays on the HOME screen, stays quiet in silent mode and never plays over other music."),
        MUSIC("Background Music", Glyphs.MUSIC, "Choose what plays on the HOME screen: your theme's music, a built-in track, another theme's music, or a song from your phone. Touch one to hear it."),
        SOUNDS("Sound Effects", Glyphs.BELL, "Touch a sound to choose any audio file from your phone for it. ▶ plays it, × goes back to the built-in one."),
        HOME("HOME Menu", Glyphs.GRID, "How the HOME Menu's icon grid behaves."),
        LOCK("Lock Screen", Glyphs.LOCK, "A 3DS-style screen when you wake your phone. Touch it to open; your PIN or fingerprint is still asked for as usual."),
        UPDATE("System Update", Glyphs.DOWNLOAD, "New builds come from the clamshell branch of your Metro repo. When one is waiting, the light on the left of the hinge blinks."),
        ABOUT("About", Glyphs.INFO, "Clamshell: a 3DS-style HOME screen for Android."),
    }

    private class Item(
        val kind: Int, val label: String, val desc: String, val glyph: Int = -1,
        val options: List<String> = emptyList(), val selected: Int = 0,
        var value: Int = 0, val min: Int = 0, val max: Int = 100,
        val theme: HomeTheme? = null, val shellIdx: Int = -1, val primary: Boolean = false,
        val act: ((Int) -> Unit)? = null,
    ) {
        val r = RectF()
        var layout: StaticLayout? = null
    }

    private class Modal(val msg: String, val ok: String, val action: () -> Unit) {
        val box = RectF(); val okR = RectF(); val cancelR = RectF()
    }

    companion object {
        private const val K_TILE = 0
        private const val K_ACTION = 1
        private const val K_TOGGLE = 2
        private const val K_SLIDER = 3
        private const val K_STEPPER = 4
        private const val K_THEME = 5
        private const val K_SWATCH = 6
        private const val K_TEXT = 7
        private const val K_SLOT = 8
        private const val K_RADIO = 9
        private const val BACK_ID = 900
    }

    var page = Page.MAIN
        private set
    /** The music page is picking for the lock screen instead of HOME. */
    var musicForLock = false
        private set
    var updateStatus = ""
        set(v) { field = v; if (page == Page.UPDATE) refresh() }
    var updateBuild = 0
        set(v) { field = v; if (page == Page.UPDATE) refresh() }

    private val items = ArrayList<Item>()
    private val header = RectF(); private val footer = RectF(); private val content = RectF(); private val backBtn = RectF()
    private var contentH = 0f
    private var scrollY2 = 0f
    private val scroller = OverScroller(context)
    private var pageAt = 0L
    private var pageDir = 1
    private var hoverIdx = -1
    private var pressIdx = -1
    private var sliderIdx = -1
    private var scrolling = false
    private var downX = 0f; private var downY = 0f; private var lastY = 0f
    private var velocity: VelocityTracker? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var modal: Modal? = null
    private var modalPress = 0
    private val descPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var descCacheKey = ""
    private var descLayout: StaticLayout? = null

    private val longPress = Runnable {
        val it = items.getOrNull(pressIdx) ?: return@Runnable
        val t = it.theme as? ImportedTheme ?: return@Runnable
        pressIdx = -1
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        modal = Modal("Delete the theme “${t.name}”?", "Delete") { host.deleteTheme(t) }
        invalidate()
    }

    fun refresh() { if (width > 0) buildPage(); invalidate() }

    fun open(p: Page, dir: Int = 1) {
        page = p; pageDir = dir
        host.pageChanged(p)
        pageAt = SystemClock.uptimeMillis()
        hoverIdx = -1; scrollY2 = 0f; scroller.forceFinished(true)
        refresh()
    }

    /** Back: modal > sub page > close. */
    fun back(): Boolean {
        if (modal != null) { modal = null; invalidate(); return true }
        if (page == Page.MUSIC && musicForLock) { host.sfx(Sfx.BACK); open(Page.LOCK, -1); return true }
        if (page == Page.SOUNDS || page == Page.MUSIC) { host.sfx(Sfx.BACK); open(Page.SOUND, -1); return true }
        if (page != Page.MAIN) { host.sfx(Sfx.BACK); open(Page.MAIN, -1); return true }
        return false
    }

    // ================================================================== layout

    override fun layoutContent() {
        header.set(botScreen.left, botScreen.top, botScreen.right, botScreen.top + dp(42f))
        footer.set(botScreen.left, botScreen.bottom - dp(48f), botScreen.right, botScreen.bottom)
        content.set(botScreen.left, header.bottom, botScreen.right, footer.top)
        backBtn.set(footer.left + dp(8f), footer.centerY() - dp(16f), footer.left + dp(8f) + dp(104f), footer.centerY() + dp(16f))
        buildPage()
    }

    private fun onOff(b: Boolean) = if (b) 0 else 1

    private fun buildPage() {
        items.clear()
        val sd = host.systemDark()
        when (page) {
            Page.MAIN -> {
                tile("Themes", Glyphs.PALETTE, "Change the look and music of both screens, or import real 3DS themes.") { go(Page.THEMES) }
                tile("Color", Glyphs.SHELL, "Pick the colour of the console body.") { go(Page.COLOR) }
                tile("Sound", Glyphs.MUSIC, "Background music, its volume, and button sounds.") { go(Page.SOUND) }
                tile("HOME Menu", Glyphs.GRID, "Icon rows, how apps open, and the 3D tilt effect.") { go(Page.HOME) }
                tile("Lock Screen", Glyphs.LOCK, "A 3DS-style lock screen that shows before your normal unlock.") { go(Page.LOCK) }
                tile("Updates", Glyphs.DOWNLOAD, if (updateBuild > host.installedBuild()) "Build $updateBuild is ready to install!" else "Get new builds of Clamshell from GitHub.") { go(Page.UPDATE) }
                tile("Home App", Glyphs.HOME, "Make Clamshell your phone's home app, or switch back to another one.") { host.sfx(Sfx.SELECT); host.openHomeSettings() }
                tile("About", Glyphs.INFO, "Version and credits.") { go(Page.ABOUT) }
            }
            Page.THEMES -> {
                val current = Themes.resolve(context, prefs.themeId).id
                for (t in Themes.all(context)) {
                    val imported = t is ImportedTheme
                    val desc = when {
                        imported -> "Imported 3DS theme" + ((t as ImportedTheme).author?.let { " by $it" } ?: "") +
                                (if (t.hasBgm) ", with its own music." else ".") + " Hold to delete."
                        t is BasicColorTheme || t is BasicTheme -> "One of the Basic themes, with the HOME Menu tune."
                        else -> "An animated theme with its own music."
                    }
                    items.add(Item(K_THEME, t.name, desc, Glyphs.PALETTE, theme = t, selected = if (t.id == current) 1 else 0) {
                        if (prefs.themeId != t.id) { prefs.themeId = t.id; host.sfx(Sfx.SELECT); host.applyLook(); refresh() }
                    })
                }
                action("Import 3DS theme", Glyphs.DOWNLOAD, "Pick a theme .zip from Theme Plaza, or its body_LZ.bin and BGM.bcstm files.", primary = true) { host.importThemes() }
                action("Find themes online", Glyphs.GLOBE, "Opens Theme Plaza in your browser. Download a theme there, then import it here.") { host.findThemes() }
            }
            Page.COLOR -> {
                Style.SHELLS.forEachIndexed { i, s ->
                    items.add(Item(K_SWATCH, s.name, "Console colour: ${s.name}.", Glyphs.SHELL, shellIdx = i, selected = if (i == prefs.shell) 1 else 0) {
                        if (prefs.shell != i) { prefs.shell = i; host.sfx(Sfx.SELECT); host.applyLook(); refresh() }
                    })
                }
            }
            Page.SOUND -> {
                val cur = host.musicOptions(false).firstOrNull { it.key == prefs.bgmChoice }?.label ?: "Theme's music"
                action("Music: $cur", Glyphs.MUSIC, "Choose which background music plays on the HOME screen.", primary = true) { musicForLock = false; go(Page.MUSIC) }
                action("Change sounds one by one", Glyphs.BELL, "Pick your own audio file for each sound: selecting, opening apps, going back and more.", primary = true) { go(Page.SOUNDS) }
                toggle("Background music", Glyphs.MUSIC, "Plays the theme's music on the HOME screen.", listOf("On", "Off"), onOff(prefs.music)) { prefs.music = it == 0 }
                items.add(Item(K_SLIDER, "Music volume", "How loud the background music plays.", Glyphs.MUSIC, value = prefs.musicVolume) { prefs.musicVolume = it })
                toggle("Sound effects", Glyphs.BELL, "Little sounds when you touch icons and buttons.", listOf("On", "Off"), onOff(prefs.sounds)) { prefs.sounds = it == 0; host.applyLook() }
                items.add(Item(K_SLIDER, "Sound effects volume", "How loud the button sounds are. Let go to hear it.", Glyphs.BELL, value = prefs.sfxVolume) { prefs.sfxVolume = it })
                toggle("Theme sound effects", Glyphs.PALETTE, "Imported 3DS themes that come with their own sound effects use them instead of the built-in ones.",
                    listOf("Use them", "Built-in"), if (prefs.themeSfx) 0 else 1) { prefs.themeSfx = it == 0; host.applyLook() }
            }
            Page.MUSIC -> {
                val chosen = if (musicForLock) prefs.lockBgmChoice else prefs.bgmChoice
                for (o in host.musicOptions(musicForLock)) {
                    items.add(Item(K_RADIO, o.label, o.sub + ". Touch to use it.", Glyphs.MUSIC, selected = if (o.key == chosen) 1 else 0) {
                        host.chooseMusic(o.key, musicForLock); refresh()
                    })
                }
                action("Pick a song from your phone", Glyphs.DOWNLOAD, "Any MP3, OGG, M4A, WAV or 3DS .bcstm file. It loops on the HOME screen.", primary = true) { host.pickMusicFile() }
            }
            Page.SOUNDS -> {
                for (id in Sfx.ORDER) {
                    val custom = host.isCustomSound(id)
                    items.add(Item(K_SLOT, Sfx.LABELS[id]!!, "Touch to choose any audio file from your phone for “${Sfx.LABELS[id]}”. ▶ plays it" +
                            (if (custom) ", × goes back to the built-in sound." else "."), Glyphs.MUSIC,
                        value = id, primary = custom) { what ->
                        when (what) {
                            0 -> { host.sfx(Sfx.BUTTON); host.pickSoundFor(id) }
                            1 -> host.previewSound(id)
                            2 -> { host.resetSound(id); host.sfx(Sfx.BACK); refresh() }
                        }
                    })
                }
                val mine = host.customSounds()
                action("Add several named files", Glyphs.DOWNLOAD, "Pick many files at once, or a .zip. They must be named select, launch, return, back, button, tick, drag, drop or error.") { host.importSounds() }
                if (mine.isNotEmpty()) action("Remove all my sounds", Glyphs.TRASH, "Go back to the built-in (or theme) sounds.") {
                    modal = Modal("Remove all your own sounds?", "Remove") { host.clearSounds() }
                }
            }
            Page.HOME -> {
                items.add(Item(K_STEPPER, "Icon rows", "How many rows of icons the HOME Menu shows. You can also pinch the grid.", Glyphs.GRID,
                    value = prefs.rows, min = HomeView.MIN_ROWS, max = HomeView.MAX_ROWS) { d ->
                    val n = (prefs.rows + d).coerceIn(HomeView.MIN_ROWS, HomeView.MAX_ROWS)
                    if (n != prefs.rows) { prefs.rows = n; host.sfx(Sfx.BUTTON) } else host.sfx(Sfx.NOPE)
                    refresh()
                })
                toggle("Open apps with", Glyphs.STAR, "Two taps: the first shows the app on the top screen, the second opens it.", listOf("Two taps", "One tap"), if (prefs.oneTap) 1 else 0) { prefs.oneTap = it == 1 }
                toggle("Icon style", Glyphs.GRID, "Console style swaps the icons of everyday apps (store, camera, gallery, settings...) for Clamshell's own console-style ones.",
                    listOf("Console", "Original"), if (prefs.consoleIcons) 0 else 1) {
                    prefs.consoleIcons = it == 0; prefs.iconsVersion = prefs.iconsVersion + 1
                }
                toggle("Basic theme background", Glyphs.PALETTE, "Classic is the plain pinstriped look of the original HOME Menu. Tiles is the rounded tile wall.",
                    listOf("Classic", "Tiles"), if (prefs.basicPattern == "tiles") 1 else 0) {
                    prefs.basicPattern = if (it == 1) "tiles" else "classic"; host.applyLook()
                }
                val mine = CustomIcons.count(context)
                if (mine > 0) action("Reset my icons ($mine)", Glyphs.BACK, "Put back the normal icon for every app you gave your own picture.") {
                    modal = Modal("Put back the normal icon for all $mine apps with your own pictures?", "Reset") {
                        CustomIcons.resetAll(context); prefs.iconsVersion = prefs.iconsVersion + 1; refresh()
                    }
                }
                text("Tip: hold an icon on the HOME Menu and drag it to \"Change icon\" to use any picture from your phone.", Glyphs.INFO)
                toggle("3D effect", Glyphs.SUN, "Tilt the phone: the top screen looks like a deep box and the icon floats out in front of it.", listOf("On", "Off"), onOff(prefs.tilt)) { prefs.tilt = it == 0; refresh() }
                if (prefs.tilt) items.add(Item(K_SLIDER, "3D depth", "Like the console's 3D slider: how deep the top screen looks.", Glyphs.SUN, value = prefs.depth3d) { prefs.depth3d = it })
                action("Sort all icons A–Z", Glyphs.GRID, "Put every icon back in alphabetical order.") {
                    modal = Modal("Put every icon back in alphabetical order? Your arrangement will be lost.", "Sort") { host.sortIcons() }
                }
            }
            Page.LOCK -> {
                toggle("3DS lock screen", Glyphs.LOCK, "Shows when you wake your phone. Your normal unlock still protects it.", listOf("On", "Off"), onOff(prefs.lockScreen)) {
                    prefs.lockScreen = it == 0
                    host.lockChanged()
                    if (prefs.lockScreen && !host.overlayAllowed()) host.requestOverlay()
                }
                if (host.overlayAllowed()) text("✓ Allowed to appear over other apps.", Glyphs.CHECK)
                else action("Allow it to appear over apps", Glyphs.LOCK, "Android needs this so the lock screen can show the moment your screen turns on.", primary = true) { host.requestOverlay() }
                if (host.notifAllowed()) text("✓ Shows which apps have new notifications (names and counts only).", Glyphs.BELL)
                else action("Show notifications on it", Glyphs.BELL, "Lets the lock screen list which apps have new notifications. Only app names and counts are shown.") { host.requestNotifAccess() }
                toggle("Lock screen music", Glyphs.MUSIC, "Plays music while the lock screen is showing. Quiet in silent mode and during calls.",
                    listOf("On", "Off"), onOff(prefs.lockMusic)) { prefs.lockMusic = it == 0 }
                if (prefs.lockMusic) {
                    val cur = host.musicOptions(true).firstOrNull { it.key == prefs.lockBgmChoice }?.label ?: "Same as HOME"
                    action("Lock music: $cur", Glyphs.MUSIC, "Choose what plays on the lock screen.") { musicForLock = true; go(Page.MUSIC) }
                }
                action("Preview lock screen", Glyphs.STAR, "See what it looks like now.") { host.previewLock() }
            }
            Page.UPDATE -> {
                text("Installed: build ${host.installedBuild()}" + (if (updateStatus.isNotEmpty()) "\n$updateStatus" else ""), Glyphs.DOWNLOAD)
                if (updateBuild > host.installedBuild())
                    action("Install build $updateBuild", Glyphs.DOWNLOAD, "Downloads the new build from GitHub and installs it over this one.", primary = true) { host.installUpdate() }
                action("Check for updates", Glyphs.GLOBE, "Look for a newer build on GitHub now.") { host.checkUpdates() }
                toggle("Check automatically", Glyphs.CLOCK, "Looks for new builds every few hours.", listOf("On", "Off"), onOff(prefs.autoUpdateCheck)) { prefs.autoUpdateCheck = it == 0 }
            }
            Page.ABOUT -> {
                text("Clamshell — build ${host.installedBuild()}\nA 3DS-style HOME screen for Android, made for Kosta's S22 Ultra.", Glyphs.SHELL)
                text("Music and sounds are original, synthesised on the phone.\nFont: Nunito (SIL Open Font License).", Glyphs.MUSIC)
                text("3DS theme support follows the open-source Usagi 3DS Theme Editor and vgmstream.\nNot affiliated with Nintendo.", Glyphs.INFO)
            }
        }
        layoutItems()
    }

    private fun go(p: Page) { host.sfx(Sfx.SELECT); open(p, 1) }
    private fun tile(label: String, glyph: Int, desc: String, act: (Int) -> Unit) { items.add(Item(K_TILE, label, desc, glyph, act = act)) }
    private fun action(label: String, glyph: Int, desc: String, primary: Boolean = false, act: (Int) -> Unit) {
        items.add(Item(K_ACTION, label, desc, glyph, primary = primary) { host.sfx(Sfx.BUTTON); act(it) })
    }
    private fun toggle(label: String, glyph: Int, desc: String, opts: List<String>, sel: Int, set: (Int) -> Unit) {
        items.add(Item(K_TOGGLE, label, desc, glyph, options = opts, selected = sel) { i ->
            if (i != sel) { set(i); host.sfx(Sfx.BUTTON); refresh() }
        })
    }
    private fun text(t: String, glyph: Int) { items.add(Item(K_TEXT, t, t, glyph)) }

    private fun layoutItems() {
        val w = content.width()
        val pad = dp(10f)
        var y = pad
        val tiles = items.filter { it.kind == K_TILE }
        if (tiles.isNotEmpty()) {
            val rowsN = (tiles.size + 1) / 2
            val th = ((content.height() - pad * (rowsN + 1)) / rowsN).coerceIn(dp(56f), dp(84f))
            val tw = (w - pad * 3) / 2
            tiles.forEachIndexed { i, it ->
                val x = pad + (i % 2) * (tw + pad); val yy = pad + (i / 2) * (th + pad)
                it.r.set(x, yy, x + tw, yy + th)
            }
            y = pad + rowsN * (th + pad)
        }
        val themes = items.filter { it.kind == K_THEME }
        if (themes.isNotEmpty()) {
            val cw = (w - pad * 4) / 3
            val ch = cw * 1.27f + dp(30f)
            themes.forEachIndexed { i, it ->
                val x = pad + (i % 3) * (cw + pad); val yy = y + (i / 3) * (ch + pad)
                it.r.set(x, yy, x + cw, yy + ch)
            }
            y += ((themes.size + 2) / 3) * (ch + pad)
        }
        val sw = items.filter { it.kind == K_SWATCH }
        if (sw.isNotEmpty()) {
            val cw = (w - pad * 5) / 4
            val ch = cw + dp(24f)
            sw.forEachIndexed { i, it ->
                val x = pad + (i % 4) * (cw + pad); val yy = y + (i / 4) * (ch + pad)
                it.r.set(x, yy, x + cw, yy + ch)
            }
            y += ((sw.size + 3) / 4) * (ch + pad)
        }
        for (it in items) {
            when (it.kind) {
                K_ACTION -> { it.r.set(pad, y, w - pad, y + dp(50f)); y += dp(50f) + pad }
                K_TOGGLE -> { it.r.set(pad, y, w - pad, y + dp(86f)); y += dp(86f) + pad }
                K_SLIDER -> { it.r.set(pad, y, w - pad, y + dp(78f)); y += dp(78f) + pad }
                K_STEPPER -> { it.r.set(pad, y, w - pad, y + dp(62f)); y += dp(62f) + pad }
                K_SLOT -> { it.r.set(pad, y, w - pad, y + dp(58f)); y += dp(58f) + pad }
                K_RADIO -> { it.r.set(pad, y, w - pad, y + dp(56f)); y += dp(56f) + pad }
                K_TEXT -> {
                    descPaint.reset(); descPaint.isAntiAlias = true; descPaint.typeface = fontReg; descPaint.textSize = dp(13.5f)
                    val lw = (w - pad * 2 - dp(56f)).toInt().coerceAtLeast(10)
                    val lay = StaticLayout.Builder.obtain(it.label, 0, it.label.length, TextPaint(descPaint), lw)
                        .setLineSpacing(dp(2f), 1f).build()
                    it.layout = lay
                    val h = max(dp(52f), lay.height + dp(24f))
                    it.r.set(pad, y, w - pad, y + h); y += h + pad
                }
            }
        }
        contentH = y
        scrollY2 = scrollY2.coerceIn(0f, maxScrollY())
    }

    private fun maxScrollY() = max(0f, contentH - content.height())

    // ================================================================== drawing

    override fun step(now: Long) {
        if (scroller.computeScrollOffset()) scrollY2 = scroller.currY.toFloat().coerceIn(0f, maxScrollY())
    }

    override fun isBusy(now: Long) = !scroller.isFinished || now - pageAt < 400 || pressIdx >= 0 || sliderIdx >= 0

    override fun drawTopContent(c: Canvas, now: Long) {
        val it = items.getOrNull(hoverIdx)
        val title = it?.let { if (it.kind == K_TEXT) page.title else it.label } ?: page.title
        val desc = it?.desc ?: page.desc
        val glyph = it?.glyph?.takeIf { g -> g >= 0 } ?: page.glyph
        val t = ((now - pageAt) / 260f).coerceIn(0f, 1f)

        // breadcrumb pill
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(11f); tp.letterSpacing = 0.08f
        val crumb = when (page) {
            Page.MAIN -> "SYSTEM SETTINGS"
            Page.SOUNDS -> "SETTINGS  ›  SOUND  ›  EFFECTS"
            else -> "SYSTEM SETTINGS  ›  " + page.title.uppercase()
        }
        val cw = tp.measureText(crumb) + dp(20f)
        tmp.set(stage.left + dp(10f), stage.top + dp(8f), stage.left + dp(10f) + cw, stage.top + dp(30f))
        p.style = Paint.Style.FILL; p.shader = null; p.color = Style.alpha(pal.plate, 0.9f)
        c.drawRoundRect(tmp, tmp.height() / 2, tmp.height() / 2, p)
        tp.color = pal.subtext
        c.drawText(crumb, tmp.left + dp(10f), tmp.centerY() + dp(4f), tp)
        tp.letterSpacing = 0f

        // info plate
        val pl = RectF(stage.left + dp(10f), stage.top + dp(38f) + (1f - easeOutCubic(t)) * dp(10f), stage.right - dp(10f), stage.bottom - dp(10f))
        if (page == Page.THEMES) pl.top = max(pl.top, stage.bottom - dp(96f))
        p.color = Style.alpha(pal.plate, 0.94f)
        p.setShadowLayer(dp(4f), 0f, dp(1.5f), pal.shadow)
        c.drawRoundRect(pl, dp(14f), dp(14f), p)
        p.clearShadowLayer()

        val gs = min(dp(56f), pl.height() - dp(20f))
        val gr = RectF(pl.left + dp(12f), pl.top + dp(12f), pl.left + dp(12f) + gs, pl.top + dp(12f) + gs)
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, gr.top, 0f, gr.bottom, Style.mix(pal.accent, Color.WHITE, 0.3f), pal.accent, Shader.TileMode.CLAMP)
        c.drawRoundRect(gr, gs * 0.24f, gs * 0.24f, p); p.shader = null
        Glyphs.draw(c, glyph, gr.centerX(), gr.centerY(), gs * 0.58f, Color.WHITE, pal.accent)

        val tx = gr.right + dp(12f)
        val tw = pl.right - dp(12f) - tx
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = fontBold; tp.textSize = dp(18f); tp.color = pal.text
        c.drawText(TextUtils.ellipsize(title, tp, tw, TextUtils.TruncateAt.END).toString(), tx, pl.top + dp(30f), tp)
        descPaint.reset(); descPaint.isAntiAlias = true; descPaint.typeface = fontReg; descPaint.textSize = dp(13f); descPaint.color = pal.subtext
        val key = desc + "|" + tw.toInt() + "|" + pal.subtext
        if (key != descCacheKey) {
            descCacheKey = key
            descLayout = StaticLayout.Builder.obtain(desc, 0, desc.length, TextPaint(descPaint), tw.toInt().coerceAtLeast(10))
                .setLineSpacing(dp(1.5f), 1f).setMaxLines(max(1, ((pl.bottom - pl.top - dp(44f)) / dp(18f)).toInt()))
                .setEllipsize(TextUtils.TruncateAt.END).build()
        }
        c.save(); c.translate(tx, pl.top + dp(38f)); descLayout?.draw(c); c.restore()
    }

    override fun drawBottomContent(c: Canvas, now: Long) {
        val t = ((now - pageAt) / 260f).coerceIn(0f, 1f)
        val slide = (1f - easeOutCubic(t)) * dp(36f) * pageDir
        c.save()
        c.clipRect(content)
        c.translate(content.left + slide, content.top - scrollY2)
        for ((i, it) in items.withIndex()) {
            if (it.r.bottom < scrollY2 - dp(4f) || it.r.top > scrollY2 + content.height() + dp(4f)) continue
            drawItem(c, it, i == pressIdx, now)
        }
        c.restore()
        // scroll hint
        val ms = maxScrollY()
        if (ms > 0f) {
            val trackH = content.height() - dp(16f)
            val th = max(dp(30f), trackH * content.height() / contentH)
            val y = content.top + dp(8f) + (trackH - th) * (scrollY2 / ms)
            p.style = Paint.Style.FILL; p.shader = null; p.color = Style.alpha(pal.glyph, 0.35f)
            c.drawRoundRect(content.right - dp(5f), y, content.right - dp(2f), y + th, dp(2f), dp(2f), p)
        }
        drawHeader(c)
        drawFooter(c)
        modal?.let { drawModal(c, it) }
    }

    private fun card(c: Canvas, r: RectF, pressed: Boolean = false) {
        p.style = Paint.Style.FILL; p.shader = null
        p.color = if (pal.dark) 0x40000000 else 0x18000000
        tmp.set(r); tmp.offset(0f, dp(1.5f)); c.drawRoundRect(tmp, dp(14f), dp(14f), p)
        p.color = pal.frameEdge; c.drawRoundRect(r, dp(14f), dp(14f), p)
        tmp.set(r); tmp.inset(dp(1f), dp(1f)); if (pressed) tmp.offset(0f, dp(1f))
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, if (pressed) pal.btnBot else pal.btnTop, if (pressed) pal.btnTop else pal.btnBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, dp(13f), dp(13f), p); p.shader = null
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = true, maxW: Float = 9999f, align: Paint.Align = Paint.Align.LEFT) {
        tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.isAntiAlias = true; tp.typeface = if (bold) fontBold else fontReg; tp.textSize = size; tp.color = color; tp.textAlign = align
        c.drawText(TextUtils.ellipsize(s, tp, maxW, TextUtils.TruncateAt.END).toString(), x, y, tp)
    }

    private fun glyphBadge(c: Canvas, g: Int, cx: Float, cy: Float, s: Float) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(0f, cy - s / 2, 0f, cy + s / 2, Style.mix(pal.accent, Color.WHITE, 0.25f), pal.accent, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, s / 2, p); p.shader = null
        Glyphs.draw(c, g, cx, cy, s * 0.56f, Color.WHITE, pal.accent)
    }

    private fun segRects(it: Item, out: Array<RectF>) {
        val n = it.options.size
        val top = it.r.top + dp(40f); val bot = it.r.bottom - dp(10f)
        val l = it.r.left + dp(10f); val w = (it.r.width() - dp(20f) - dp(6f) * (n - 1)) / n
        for (i in 0 until n) out[i].set(l + i * (w + dp(6f)), top, l + i * (w + dp(6f)) + w, bot)
    }
    private val segs = Array(4) { RectF() }

    private fun sliderTrack(it: Item, out: RectF) { out.set(it.r.left + dp(18f), it.r.top + dp(50f), it.r.right - dp(18f), it.r.top + dp(58f)) }
    private fun stepRects(it: Item, minus: RectF, plus: RectF) {
        val s = dp(40f); val cy = it.r.centerY()
        plus.set(it.r.right - dp(10f) - s, cy - s / 2, it.r.right - dp(10f), cy + s / 2)
        minus.set(plus.left - dp(56f) - s, cy - s / 2, plus.left - dp(56f), cy + s / 2)
    }
    private val rMinus = RectF(); private val rPlus = RectF(); private val rTrack = RectF()
    private val rPlay = RectF(); private val rReset = RectF()
    private fun slotRects(it: Item) {
        val s = dp(38f); val cy = it.r.centerY()
        rPlay.set(it.r.right - dp(10f) - s, cy - s / 2, it.r.right - dp(10f), cy + s / 2)
        rReset.set(rPlay.left - dp(8f) - s, cy - s / 2, rPlay.left - dp(8f), cy + s / 2)
    }

    private fun drawItem(c: Canvas, it: Item, pressed: Boolean, now: Long) {
        val r = it.r
        when (it.kind) {
            K_TILE -> {
                card(c, r, pressed)
                val s = min(dp(38f), r.height() - dp(18f))
                glyphBadge(c, it.glyph, r.left + dp(10f) + s / 2, r.centerY() + if (pressed) dp(1f) else 0f, s)
                label(c, it.label, r.left + dp(18f) + s, r.centerY() + dp(5.5f) + if (pressed) dp(1f) else 0f, dp(15f), pal.text, maxW = r.width() - s - dp(24f))
            }
            K_ACTION -> {
                if (it.primary) {
                    p.style = Paint.Style.FILL; p.color = if (pal.dark) 0x40000000 else 0x20000000
                    tmp.set(r); tmp.offset(0f, dp(1.5f)); c.drawRoundRect(tmp, dp(14f), dp(14f), p)
                    p.color = Color.BLACK
                    p.shader = LinearGradient(0f, r.top, 0f, r.bottom, Style.mix(pal.accent, Color.WHITE, if (pressed) 0.05f else 0.3f), pal.accent, Shader.TileMode.CLAMP)
                    c.drawRoundRect(r, dp(14f), dp(14f), p); p.shader = null
                } else card(c, r, pressed)
                val ink = if (it.primary) Color.WHITE else pal.text
                tp.reset(); tp.textAlign = Paint.Align.LEFT; tp.typeface = fontBold; tp.textSize = dp(15f)
                val lw = tp.measureText(it.label)
                val gx = r.centerX() - lw / 2 - dp(14f)
                Glyphs.draw(c, it.glyph, gx, r.centerY() + if (pressed) dp(1f) else 0f, dp(20f), ink, if (it.primary) pal.accent else pal.btnBot)
                label(c, it.label, gx + dp(16f), r.centerY() + dp(5.5f) + if (pressed) dp(1f) else 0f, dp(15f), ink, maxW = r.width() - dp(60f))
            }
            K_TOGGLE -> {
                card(c, r)
                Glyphs.draw(c, it.glyph, r.left + dp(22f), r.top + dp(21f), dp(18f), pal.glyph, pal.btnTop)
                label(c, it.label, r.left + dp(38f), r.top + dp(26f), dp(14.5f), pal.text, maxW = r.width() - dp(50f))
                segRects(it, segs)
                for (i in it.options.indices) {
                    val sr = segs[i]
                    val on = i == it.selected
                    p.style = Paint.Style.FILL; p.shader = null
                    if (on) {
                        p.color = Color.BLACK
                        p.shader = LinearGradient(0f, sr.top, 0f, sr.bottom, Style.mix(pal.accent, Color.WHITE, 0.3f), pal.accent, Shader.TileMode.CLAMP)
                        c.drawRoundRect(sr, dp(10f), dp(10f), p); p.shader = null
                    } else {
                        p.color = pal.btnEdge; c.drawRoundRect(sr, dp(10f), dp(10f), p)
                        tmp.set(sr); tmp.inset(dp(1f), dp(1f))
                        p.color = Style.mix(pal.btnBot, pal.btnTop, 0.5f); c.drawRoundRect(tmp, dp(9f), dp(9f), p)
                    }
                    label(c, it.options[i], sr.centerX(), sr.centerY() + dp(5f), dp(14f), if (on) Color.WHITE else pal.glyph, align = Paint.Align.CENTER, maxW = sr.width() - dp(8f))
                }
            }
            K_SLIDER -> {
                card(c, r)
                Glyphs.draw(c, it.glyph, r.left + dp(22f), r.top + dp(21f), dp(18f), pal.glyph, pal.btnTop)
                label(c, it.label, r.left + dp(38f), r.top + dp(26f), dp(14.5f), pal.text)
                label(c, "${it.value}%", r.right - dp(16f), r.top + dp(26f), dp(14f), pal.subtext, align = Paint.Align.RIGHT)
                sliderTrack(it, rTrack)
                p.style = Paint.Style.FILL; p.shader = null
                p.color = pal.track; c.drawRoundRect(rTrack, dp(4f), dp(4f), p)
                val fx = rTrack.left + rTrack.width() * (it.value - it.min) / (it.max - it.min).toFloat()
                p.color = pal.accent; c.drawRoundRect(rTrack.left, rTrack.top, fx, rTrack.bottom, dp(4f), dp(4f), p)
                val kr = dp(12f)
                p.color = pal.thumbEdge; c.drawCircle(fx, rTrack.centerY(), kr + dp(1f), p)
                p.color = Color.BLACK
                p.shader = LinearGradient(0f, rTrack.centerY() - kr, 0f, rTrack.centerY() + kr, pal.thumbTop, pal.thumbBot, Shader.TileMode.CLAMP)
                c.drawCircle(fx, rTrack.centerY(), kr, p); p.shader = null
            }
            K_STEPPER -> {
                card(c, r)
                Glyphs.draw(c, it.glyph, r.left + dp(22f), r.centerY(), dp(18f), pal.glyph, pal.btnTop)
                label(c, it.label, r.left + dp(38f), r.centerY() + dp(5f), dp(14.5f), pal.text, maxW = r.width() * 0.4f)
                stepRects(it, rMinus, rPlus)
                drawPanelButton(c, rMinus, false, Glyphs.MINUS, it.value > it.min)
                drawPanelButton(c, rPlus, false, Glyphs.PLUS, it.value < it.max)
                label(c, it.value.toString(), (rMinus.right + rPlus.left) / 2, r.centerY() + dp(8f), dp(22f), pal.text, align = Paint.Align.CENTER)
            }
            K_RADIO -> {
                card(c, r, pressed)
                val on = it.selected == 1
                val dy = if (pressed) dp(1f) else 0f
                val cx = r.right - dp(26f); val cy = r.centerY() + dy
                p.style = Paint.Style.FILL; p.shader = null
                if (on) {
                    p.color = pal.accent; c.drawCircle(cx, cy, dp(12f), p)
                    Glyphs.draw(c, Glyphs.CHECK, cx, cy, dp(15f), Color.WHITE, pal.accent)
                } else {
                    p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f); p.color = pal.btnEdge
                    c.drawCircle(cx, cy, dp(11f), p); p.style = Paint.Style.FILL
                }
                Glyphs.draw(c, Glyphs.MUSIC, r.left + dp(22f), r.centerY() + dy, dp(18f), if (on) pal.accent else pal.glyph, pal.btnTop)
                label(c, it.label, r.left + dp(40f), r.top + dp(24f) + dy, dp(14.5f), pal.text, maxW = r.width() - dp(84f))
                label(c, it.desc.substringBefore(". Touch"), r.left + dp(40f), r.top + dp(42f) + dy, dp(11.5f), pal.subtext, false, maxW = r.width() - dp(84f))
            }
            K_SLOT -> {
                card(c, r, pressed)
                val dy = if (pressed) dp(1f) else 0f
                Glyphs.draw(c, Glyphs.MUSIC, r.left + dp(22f), r.centerY() + dy, dp(18f), if (it.primary) pal.accent else pal.glyph, pal.btnTop)
                slotRects(it)
                val textR = (if (it.primary) rReset.left else rPlay.left) - dp(8f)
                label(c, it.label, r.left + dp(40f), r.top + dp(25f) + dy, dp(14.5f), pal.text, maxW = textR - r.left - dp(40f))
                label(c, host.soundSource(it.value), r.left + dp(40f), r.top + dp(44f) + dy, dp(12f),
                    if (it.primary) pal.accent else pal.subtext, false, maxW = textR - r.left - dp(40f))
                drawPanelButton(c, rPlay, false, Glyphs.PLAY, true)
                if (it.primary) drawPanelButton(c, rReset, false, Glyphs.CLOSE, true)
            }
            K_TEXT -> {
                card(c, r)
                Glyphs.draw(c, it.glyph, r.left + dp(24f), r.top + dp(24f), dp(20f), pal.accent, pal.btnTop)
                val lay = it.layout
                if (lay != null) {
                    lay.paint.color = pal.text
                    c.save(); c.translate(r.left + dp(46f), r.top + dp(12f)); lay.draw(c); c.restore()
                }
            }
            K_THEME -> {
                val t = it.theme ?: return
                val sel = it.selected == 1
                p.style = Paint.Style.FILL; p.shader = null
                p.color = if (pal.dark) 0x50000000 else 0x22000000
                tmp.set(r); tmp.offset(0f, dp(1.5f)); c.drawRoundRect(tmp, dp(12f), dp(12f), p)
                p.color = if (sel) pal.accent else pal.frameEdge; c.drawRoundRect(r, dp(12f), dp(12f), p)
                tmp.set(r); tmp.inset(if (sel) dp(3f) else dp(1f), if (sel) dp(3f) else dp(1f))
                p.color = pal.frameTop; c.drawRoundRect(tmp, dp(10f), dp(10f), p)
                val iw = (r.width() - dp(10f)).toInt()
                val bmp = ThemePreview.get(context, t, host.systemDark(), iw)
                val ir = RectF(r.left + dp(5f), r.top + dp(5f), r.left + dp(5f) + iw, r.top + dp(5f) + bmp.height)
                if (pressed) { c.save(); c.scale(0.96f, 0.96f, ir.centerX(), ir.centerY()) }
                c.save(); val path = android.graphics.Path(); path.addRoundRect(ir, dp(8f), dp(8f), android.graphics.Path.Direction.CW)
                c.clipPath(path); c.drawBitmap(bmp, null, ir, bmpPaint); c.restore()
                if (pressed) c.restore()
                label(c, t.name, r.centerX(), ir.bottom + dp(17f), dp(11.5f), pal.text, align = Paint.Align.CENTER, maxW = r.width() - dp(8f))
                if (t is ImportedTheme) label(c, "3DS THEME", r.centerX(), ir.bottom + dp(28f), dp(8.5f), pal.accent, align = Paint.Align.CENTER)
                if (sel) {
                    val cx = ir.right - dp(4f); val cy = ir.top + dp(4f)
                    p.color = pal.accent; c.drawCircle(cx, cy, dp(10f), p)
                    p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); c.drawCircle(cx, cy, dp(10f), p); p.style = Paint.Style.FILL
                    Glyphs.draw(c, Glyphs.CHECK, cx, cy, dp(13f), Color.WHITE, pal.accent)
                }
            }
            K_SWATCH -> {
                val s = Style.SHELLS[it.shellIdx]
                val sel = it.selected == 1
                val cr = min(r.width(), r.height() - dp(24f)) / 2f - dp(4f)
                val cx = r.centerX(); val cy = r.top + cr + dp(4f)
                p.style = Paint.Style.FILL
                if (sel) { p.color = pal.accent; c.drawCircle(cx, cy, cr + dp(4f), p) }
                p.color = Color.BLACK
                p.shader = LinearGradient(0f, cy - cr, 0f, cy + cr, s.hi, s.lo, Shader.TileMode.CLAMP)
                c.drawCircle(cx, cy, cr * (if (pressed) 0.94f else 1f), p); p.shader = null
                p.color = 0x55FFFFFF; c.drawOval(cx - cr * 0.55f, cy - cr * 0.8f, cx + cr * 0.3f, cy - cr * 0.25f, p)
                if (sel) Glyphs.draw(c, Glyphs.CHECK, cx, cy, cr * 0.9f, s.ink, s.base)
                label(c, s.name, cx, r.bottom - dp(4f), dp(10.5f), pal.text, align = Paint.Align.CENTER, maxW = r.width() + dp(8f))
            }
        }
    }

    private fun drawHeader(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(0f, header.top, 0f, header.bottom, pal.stripTop, pal.stripBot, Shader.TileMode.CLAMP)
        c.drawRect(header, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(header.left, header.bottom - dp(1f), header.right, header.bottom, p)
        p.color = if (pal.dark) 0x30000000 else 0x14000000
        c.drawRect(header.left, header.bottom, header.right, header.bottom + dp(3f), p)
        Glyphs.draw(c, page.glyph, header.left + dp(22f), header.centerY(), dp(20f), pal.glyph, pal.stripTop)
        label(c, page.title, header.centerX(), header.centerY() + dp(6f), dp(17f), pal.text, align = Paint.Align.CENTER)
    }

    private fun drawFooter(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK
        p.shader = LinearGradient(0f, footer.top, 0f, footer.bottom, pal.stripBot, pal.stripTop, Shader.TileMode.CLAMP)
        c.drawRect(footer, p); p.shader = null
        p.color = pal.stripLine; c.drawRect(footer.left, footer.top, footer.right, footer.top + dp(1f), p)
        val pressed = pressedButton == BACK_ID
        val r = backBtn
        p.color = pal.btnEdge; c.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
        tmp.set(r); tmp.inset(dp(1f), dp(1f)); if (pressed) tmp.offset(0f, dp(1f))
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, if (pressed) pal.btnBot else pal.btnTop, if (pressed) pal.btnTop else pal.btnBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, tmp.height() / 2, tmp.height() / 2, p); p.shader = null
        Glyphs.draw(c, Glyphs.BACK, tmp.left + dp(22f), tmp.centerY(), dp(18f), pal.glyph, pal.btnBot)
        label(c, if (page == Page.MAIN) "Close" else "Back", tmp.left + dp(38f), tmp.centerY() + dp(5.5f), dp(15f), pal.text)
        if (page == Page.MAIN) label(c, "Clamshell · build ${host.installedBuild()}", footer.right - dp(12f), footer.centerY() + dp(4.5f), dp(11.5f), pal.subtext, false, align = Paint.Align.RIGHT)
    }

    private fun drawModal(c: Canvas, m: Modal) {
        p.style = Paint.Style.FILL; p.shader = null
        p.color = 0x88000000.toInt(); c.drawRect(botScreen, p)
        val w = botScreen.width() - dp(36f)
        descPaint.reset(); descPaint.isAntiAlias = true; descPaint.typeface = fontBold; descPaint.textSize = dp(15f); descPaint.color = pal.text
        val lay = StaticLayout.Builder.obtain(m.msg, 0, m.msg.length, TextPaint(descPaint), (w - dp(32f)).toInt())
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(dp(2f), 1f).build()
        val h = lay.height + dp(100f)
        m.box.set(botScreen.centerX() - w / 2, botScreen.centerY() - h / 2, botScreen.centerX() + w / 2, botScreen.centerY() + h / 2)
        p.color = pal.frameEdge; c.drawRoundRect(m.box, dp(18f), dp(18f), p)
        tmp.set(m.box); tmp.inset(dp(1.5f), dp(1.5f))
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, tmp.top, 0f, tmp.bottom, pal.btnTop, pal.btnBot, Shader.TileMode.CLAMP)
        c.drawRoundRect(tmp, dp(17f), dp(17f), p); p.shader = null
        c.save(); c.translate(m.box.left + dp(16f), m.box.top + dp(20f)); lay.draw(c); c.restore()
        val bw = (w - dp(16f) * 3) / 2
        val by = m.box.bottom - dp(16f) - dp(46f)
        m.cancelR.set(m.box.left + dp(16f), by, m.box.left + dp(16f) + bw, by + dp(46f))
        m.okR.set(m.cancelR.right + dp(16f), by, m.cancelR.right + dp(16f) + bw, by + dp(46f))
        card(c, m.cancelR, modalPress == 1)
        label(c, "Cancel", m.cancelR.centerX(), m.cancelR.centerY() + dp(5.5f), dp(15f), pal.text, align = Paint.Align.CENTER)
        p.color = Color.BLACK
        p.shader = LinearGradient(0f, m.okR.top, 0f, m.okR.bottom, Style.mix(pal.accent, Color.WHITE, if (modalPress == 2) 0.05f else 0.3f), pal.accent, Shader.TileMode.CLAMP)
        c.drawRoundRect(m.okR, dp(14f), dp(14f), p); p.shader = null
        label(c, m.ok, m.okR.centerX(), m.okR.centerY() + dp(5.5f), dp(15f), Color.WHITE, align = Paint.Align.CENTER)
    }

    // ================================================================== touch

    private fun itemAt(x: Float, y: Float): Int {
        if (!content.contains(x, y)) return -1
        val cx = x - content.left; val cy = y - content.top + scrollY2
        return items.indexOfFirst { it.kind != K_TEXT && it.r.contains(cx, cy) }
    }

    private fun setSlider(it: Item, x: Float) {
        sliderTrack(it, rTrack)
        val v = (((x - content.left) - rTrack.left) / rTrack.width()).coerceIn(0f, 1f)
        it.value = (it.min + v * (it.max - it.min)).toInt()
        it.act?.invoke(it.value)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        if (velocity == null) velocity = VelocityTracker.obtain()
        velocity?.addMovement(e)
        val m = modal
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; lastY = y; scrolling = false
                scroller.forceFinished(true)
                pressIdx = -1; sliderIdx = -1; pressedButton = -1; modalPress = 0
                if (m != null) {
                    modalPress = when { m.okR.contains(x, y) -> 2; m.cancelR.contains(x, y) -> 1; else -> 0 }
                } else {
                    val sb = shellButtonAt(x, y)
                    when {
                        sb >= 0 -> pressedButton = sb
                        RectF(backBtn).apply { inset(-dp(6f), -dp(6f)) }.contains(x, y) -> pressedButton = BACK_ID
                        else -> {
                            val idx = itemAt(x, y)
                            if (idx >= 0) {
                                pressIdx = idx; hoverIdx = idx
                                val it = items[idx]
                                if (it.kind == K_SLIDER) {
                                    sliderTrack(it, rTrack)
                                    val ly = y - content.top + scrollY2
                                    if (ly > rTrack.top - dp(22f)) { sliderIdx = idx; setSlider(it, x) }
                                }
                                if (it.theme is ImportedTheme) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                            }
                        }
                    }
                    if (pressedButton >= 0 || pressIdx >= 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (m == null) {
                    if (sliderIdx >= 0) setSlider(items[sliderIdx], x)
                    else if (!scrolling && abs(y - downY) > slop && maxScrollY() > 0f && content.contains(downX, downY)) {
                        scrolling = true; pressIdx = -1; removeCallbacks(longPress)
                    }
                    if (scrolling) scrollY2 = (scrollY2 - (y - lastY)).coerceIn(0f, maxScrollY())
                    if (pressedButton >= 0 && abs(y - downY) > slop * 3) pressedButton = -1
                }
                lastY = y
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (m != null) {
                    val hit = when { m.okR.contains(x, y) -> 2; m.cancelR.contains(x, y) -> 1; else -> 0 }
                    if (hit == 2 && modalPress == 2) { modal = null; host.sfx(Sfx.SELECT); m.action() }
                    else if (hit == 1 && modalPress == 1) { modal = null; host.sfx(Sfx.BACK) }
                    modalPress = 0
                } else if (scrolling) {
                    velocity?.computeCurrentVelocity(1000)
                    scroller.fling(0, scrollY2.toInt(), 0, (-(velocity?.yVelocity ?: 0f)).toInt(), 0, 0, 0, maxScrollY().toInt())
                } else if (sliderIdx >= 0) {
                    host.sfx(Sfx.BUTTON)
                } else when (pressedButton) {
                    BACK_ID -> if (!back()) { host.sfx(Sfx.BACK); host.close() }
                    B_HOME -> { host.sfx(Sfx.BACK); host.close() }
                    B_SELECT, B_START -> host.sfx(Sfx.NOPE)
                    else -> {
                        val idx = pressIdx
                        val it = items.getOrNull(idx)
                        if (it != null && itemAt(x, y) == idx) activate(it, x - content.left, y - content.top + scrollY2)
                    }
                }
                pressIdx = -1; sliderIdx = -1; pressedButton = -1; scrolling = false
                velocity?.recycle(); velocity = null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                pressIdx = -1; sliderIdx = -1; pressedButton = -1; scrolling = false; modalPress = 0
                velocity?.recycle(); velocity = null
                invalidate()
            }
        }
        return true
    }

    private fun activate(it: Item, cx: Float, cy: Float) {
        when (it.kind) {
            K_TOGGLE -> {
                segRects(it, segs)
                for (i in it.options.indices) if (RectF(segs[i]).apply { inset(-dp(3f), -dp(8f)) }.contains(cx, cy)) { it.act?.invoke(i); return }
            }
            K_STEPPER -> {
                stepRects(it, rMinus, rPlus)
                if (RectF(rMinus).apply { inset(-dp(8f), -dp(8f)) }.contains(cx, cy)) it.act?.invoke(-1)
                else if (RectF(rPlus).apply { inset(-dp(8f), -dp(8f)) }.contains(cx, cy)) it.act?.invoke(1)
            }
            K_SLOT -> {
                slotRects(it)
                when {
                    RectF(rPlay).apply { inset(-dp(6f), -dp(8f)) }.contains(cx, cy) -> it.act?.invoke(1)
                    it.primary && RectF(rReset).apply { inset(-dp(6f), -dp(8f)) }.contains(cx, cy) -> it.act?.invoke(2)
                    else -> it.act?.invoke(0)
                }
            }
            K_SLIDER, K_TEXT -> {}
            else -> it.act?.invoke(0)
        }
    }

    // debug for screenshots
    fun debugHover(i: Int) { hoverIdx = i; pageAt = -100000L }
    fun debugModal(msg: String) { modal = Modal(msg, "OK") {} }
}
