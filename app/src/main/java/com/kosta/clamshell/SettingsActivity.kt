package com.kosta.clamshell

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Toast
import java.io.File

/** Hosts the 3DS-style [SettingsView] and does the things only an activity can. */
class SettingsActivity : Activity(), SettingsView.Host {

    companion object { private const val REQ_IMPORT = 41; private const val REQ_SOUNDS = 42; private const val REQ_SLOT = 43; private const val REQ_MUSIC = 44 }

    private lateinit var prefs: Prefs
    private lateinit var view: SettingsView
    private lateinit var status: StatusSource
    private lateinit var sounds: SoundBank
    private lateinit var deck: MusicDeck
    private var onMusicPage = false
    private var pendingRelease: Updater.Release? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        sounds = SoundBank(this)
        deck = MusicDeck(this)
        window.setDecorFitsSystemWindows(false)
        view = SettingsView(this, prefs, this)
        setContentView(view)
        view.setOnApplyWindowInsetsListener { _, ins ->
            val top = maxOf(ins.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top, ins.displayCutout?.safeInsetTop ?: 0)
            view.setInsets(top, ins.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom)
            ins
        }
        status = StatusSource(this, view)
        status.start()
        applyLook()
        if (prefs.latestSeen > installedBuild()) { view.updateBuild = prefs.latestSeen; view.updateStatus = "Build ${prefs.latestSeen} is available." }
        if (intent?.getStringExtra("page") == "update") view.open(SettingsView.Page.UPDATE)
    }

    override fun onResume() {
        super.onResume()
        sounds.enabled = prefs.sounds
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        status.push()
        view.updateAvailable = prefs.latestSeen > installedBuild()
        view.setRunning(true)
        view.refresh()
    }

    override fun onPause() { super.onPause(); view.setRunning(false); deck.stop() }
    override fun onDestroy() { super.onDestroy(); status.stop(); deck.release() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (!view.back()) { @Suppress("DEPRECATION") super.onBackPressed() } }

    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); applyLook() }

    // ------------------------------------------------------------------ Host

    override fun sfx(id: Int) { sounds.enabled = prefs.sounds; sounds.play(id) }
    override fun close() = finish()

    override fun applyLook() {
        val shell = Style.SHELLS[prefs.shell]
        val theme = Themes.resolve(this, prefs.themeId)
        view.setTopSize(prefs.topSize)
        view.applyTheme(shell, theme, systemDark(), prefs.tilt)
        sounds.enabled = prefs.sounds
        sounds.setOverrides(SfxPacks.resolve(this, theme, prefs.themeSfx))
        window.insetsController?.setSystemBarsAppearance(
            if (shell.isLight) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    override fun systemDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    override fun installedBuild() = Updater.currentVersion(this)
    override fun overlayAllowed() = Settings.canDrawOverlays(this)
    override fun notifAllowed() = runCatching {
        getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(this, NotifService::class.java))
    }.getOrDefault(false)

    override fun findThemes() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://themeplaza.art/themes"))) }
    }

    override fun openHomeSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
    }

    override fun requestOverlay() {
        Toast.makeText(this, "Turn on “Allow” for Clamshell, then come back.", Toast.LENGTH_LONG).show()
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
    }

    override fun requestNotifAccess() {
        Toast.makeText(this, "Turn on Clamshell in the list, then come back.", Toast.LENGTH_LONG).show()
        val cn = ComponentName(this, NotifService::class.java)
        runCatching {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, cn.flattenToString()))
        }.onFailure { runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
    }

    override fun previewLock() {
        startActivity(Intent(this, LockActivity::class.java).putExtra(LockActivity.EXTRA_PREVIEW, true))
    }

    override fun lockChanged() { (application as? ClamshellApp)?.updateLockReceiver() }

    override fun sortIcons() {
        prefs.resetLayout()
        Toast.makeText(this, "Icons will be sorted A–Z", Toast.LENGTH_SHORT).show()
    }

    override fun deleteTheme(t: ImportedTheme) {
        if (prefs.themeId == t.id) prefs.themeId = "basic"
        ThemeStore.delete(this, t.id)
        ThemePreview.forget(t.id)
        applyLook()
        view.refresh()
    }

    // ------------------------------------------------------------------ custom sounds

    private var slotPicking = -1

    override fun pickSoundFor(id: Int) {
        slotPicking = id
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "application/octet-stream"))
        }
        runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_SLOT) }
            .onFailure { Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show() }
    }

    // ------------------------------------------------------------------ background music

    override fun musicOptions(forLock: Boolean) = MusicChoice.options(this, Themes.resolve(this, prefs.themeId), forLock)
    private var pickingForLock = false

    override fun pageChanged(p: SettingsView.Page) {
        onMusicPage = p == SettingsView.Page.MUSIC
        if (!onMusicPage) deck.stop()
    }

    override fun chooseMusic(key: String, forLock: Boolean) {
        if (forLock) prefs.lockBgmChoice = key else prefs.bgmChoice = key
        pickingForLock = forLock
        previewMusic()
    }

    private fun previewMusic() {
        val am = getSystemService(android.media.AudioManager::class.java)
        if (am.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL) {
            Toast.makeText(this, "Your phone is on silent, so music won't play.", Toast.LENGTH_SHORT).show(); return
        }
        deck.setVolume(prefs.musicVolume / 100f * 0.8f)
        val choice = if (pickingForLock) prefs.lockBgmChoice.let { if (it == "same") prefs.bgmChoice else it } else prefs.bgmChoice
        deck.play(MusicChoice.resolve(this, choice, Themes.resolve(this, prefs.themeId))) { onMusicPage }
    }

    override fun pickMusicFile() {
        pickingForLock = view.page == SettingsView.Page.MUSIC && view.musicForLock
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "application/octet-stream"))
        }
        runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_MUSIC) }
            .onFailure { Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show() }
    }

    override fun previewSound(id: Int) { sounds.enabled = true; sounds.play(id); sounds.enabled = prefs.sounds }

    override fun resetSound(id: Int) { SfxPacks.resetCustom(this, id); applyLook() }

    override fun isCustomSound(id: Int) = SfxPacks.custom(this).containsKey(id)

    override fun soundSource(id: Int): String {
        SfxPacks.custom(this)[id]?.let { return "Your file" }
        val t = Themes.resolve(this, prefs.themeId)
        if (prefs.themeSfx && t is ImportedTheme && t.sfxFiles().containsKey(id)) return "From the theme"
        return "Built-in"
    }

    override fun customSounds(): List<String> =
        SfxPacks.custom(this).keys.sorted().map { Sfx.NAMES[it]!![0] }

    override fun clearSounds() {
        SfxPacks.clearCustom(this)
        applyLook(); view.refresh()
    }

    override fun importSounds() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_SOUNDS) }
            .onFailure { Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show() }
    }

    private fun importSoundUris(uris: List<Uri>) {
        Thread {
            val files = LinkedHashMap<String, ByteArray>()
            for (u in uris) {
                val name = runCatching {
                    contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull() ?: u.lastPathSegment ?: continue
                val bytes = runCatching { contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull() ?: continue
                if (ThemeStore.isZip(bytes)) runCatching { ThemeStore.unzipInto(bytes, "pack", files) } else files[name] = bytes
            }
            val n = runCatching { SfxPacks.importCustom(this, files) }.getOrDefault(0)
            runOnUiThread {
                if (n == 0) AlertDialog.Builder(this).setTitle("No sounds matched")
                    .setMessage("Name the files after the sound they replace: select, launch, back, button, tick, drag, drop, return or error (for example select.wav).")
                    .setPositiveButton("OK", null).show()
                else { Toast.makeText(this, "Using $n of your sounds", Toast.LENGTH_SHORT).show(); applyLook(); sfx(Sfx.SELECT) }
                view.refresh()
            }
        }.start()
    }

    // ------------------------------------------------------------------ theme import

    override fun importThemes() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { @Suppress("DEPRECATION") startActivityForResult(i, REQ_IMPORT) }
            .onFailure { Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MUSIC) {
            val u = data?.data
            if (resultCode != RESULT_OK || u == null) return
            Toast.makeText(this, "Loading song…", Toast.LENGTH_SHORT).show()
            Thread {
                val name = runCatching {
                    contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull() ?: "song"
                val bytes = runCatching { contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()
                val ok = bytes != null && bytes.size < 60_000_000 && runCatching { MusicChoice.setUserFile(this, name, bytes) }.getOrDefault(false)
                runOnUiThread {
                    if (ok) { if (pickingForLock) prefs.lockBgmChoice = "file" else prefs.bgmChoice = "file"; view.refresh(); previewMusic() }
                    else Toast.makeText(this, if (bytes != null && bytes.size >= 60_000_000) "That song is too big (60 MB max)." else "Couldn't play that file as music.", Toast.LENGTH_LONG).show()
                }
            }.start()
            return
        }
        if (requestCode == REQ_SLOT) {
            val id = slotPicking; slotPicking = -1
            val u = data?.data
            if (resultCode != RESULT_OK || u == null || id < 0) return
            Thread {
                val name = runCatching {
                    contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull() ?: "sound"
                val bytes = runCatching { contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()
                val ok = bytes != null && bytes.size < 8_000_000 && runCatching { SfxPacks.setCustom(this, id, name, bytes) }.getOrDefault(false)
                runOnUiThread {
                    if (ok) {
                        applyLook()
                        view.refresh()
                        // SoundPool loads in the background; play once it's ready
                        view.postDelayed({ previewSound(id) }, 350)
                    } else Toast.makeText(this, if (bytes != null && bytes.size >= 8_000_000) "That file is too big for a sound effect." else "Couldn't use that file as a sound.", Toast.LENGTH_LONG).show()
                }
            }.start()
            return
        }
        if ((requestCode != REQ_IMPORT && requestCode != REQ_SOUNDS) || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { cd -> for (k in 0 until cd.itemCount) uris.add(cd.getItemAt(k).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        if (requestCode == REQ_SOUNDS) { importSoundUris(uris); return }
        Toast.makeText(this, "Importing…", Toast.LENGTH_SHORT).show()
        Thread {
            val r = runCatching { ThemeStore.importUris(this, uris) }
                .getOrElse { ThemeStore.Result(emptyList(), listOf(it.message ?: "Import failed")) }
            runOnUiThread {
                if (r.imported.isNotEmpty()) {
                    prefs.themeId = r.imported.last().id
                    applyLook()
                    sfx(Sfx.LAUNCH)
                    Toast.makeText(this, if (r.imported.size == 1) "Imported “${r.imported[0].name}”" else "Imported ${r.imported.size} themes", Toast.LENGTH_SHORT).show()
                }
                if (r.errors.isNotEmpty()) AlertDialog.Builder(this).setTitle("Some files weren't imported")
                    .setMessage(r.errors.joinToString("\n")).setPositiveButton("OK", null).show()
                view.refresh()
            }
        }.start()
    }

    // ------------------------------------------------------------------ updates

    override fun checkUpdates() {
        if (busy) return
        busy = true
        view.updateStatus = "Checking GitHub…"
        Thread {
            val rel = runCatching { Updater.fetchLatest() }.getOrNull()
            runOnUiThread {
                busy = false
                prefs.lastUpdateCheck = System.currentTimeMillis()
                val cur = installedBuild()
                if (rel == null) view.updateStatus = "Couldn't reach GitHub right now."
                else {
                    prefs.latestSeen = rel.versionCode
                    pendingRelease = rel
                    view.updateBuild = rel.versionCode
                    view.updateStatus = if (rel.versionCode > cur) "Build ${rel.versionCode} is available!" else "You're up to date."
                    view.updateAvailable = rel.versionCode > cur
                }
            }
        }.start()
    }

    override fun installUpdate() {
        if (busy) return
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow Clamshell to install apps, then come back and tap again.", Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
            return
        }
        busy = true
        view.updateStatus = "Looking up the download…"
        Thread {
            val result = runCatching {
                val rel = pendingRelease?.takeIf { it.versionCode == view.updateBuild } ?: Updater.fetchLatest()
                    ?: throw IllegalStateException("couldn't reach GitHub")
                val f = File(cacheDir, "update.apk")
                var last = -1
                Updater.download(rel.apkUrl, f) { pct ->
                    if (pct / 5 != last) { last = pct / 5; runOnUiThread { view.updateStatus = "Downloading build ${rel.versionCode}… $pct%" } }
                }
                runOnUiThread { view.updateStatus = "Installing…" }
                Updater.install(this, f)
            }
            runOnUiThread {
                busy = false
                result.onFailure { view.updateStatus = "Update failed: ${it.message}" }
            }
        }.start()
    }
}
