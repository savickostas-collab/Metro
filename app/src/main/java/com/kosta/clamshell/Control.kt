package com.kosta.clamshell

import android.app.Activity
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlin.math.pow

/** What the control center shows. null = can't tell (no permission). */
class CcState(
    val wifi: Boolean?, val bt: Boolean?, val torch: Boolean, val dnd: Boolean?, val autoRotate: Boolean?,
    val ringer: Int, val music: Boolean, val sfx: Boolean,
    /** 0..1, or -1 when we aren't allowed to change it */
    val brightness: Float, val autoBrightness: Boolean, val volume: Float,
)

class MediaInfo(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean)

/**
 * The phone controls behind the control center. Only uses public APIs: some things
 * (Wi-Fi, Bluetooth) Android only lets apps open, not switch, so those open the system panel.
 */
class Controls(private val act: Activity) {
    companion object {
        const val WIFI = 0; const val BT = 1; const val TORCH = 2; const val DND = 3
        const val ROTATE = 4; const val RINGER = 5; const val MUSIC = 6; const val SFX = 7
        const val QUICK = 8; const val SETTINGS = 9; const val AUTO_BRIGHT = 10; const val ALLOW_WRITE = 11; const val ALLOW_NOTIF = 12

        const val S_BRIGHT = 0; const val S_VOLUME = 1
        const val M_PREV = 0; const val M_PLAY = 1; const val M_NEXT = 2
    }

    private val am = act.getSystemService(AudioManager::class.java)
    private val nm = act.getSystemService(NotificationManager::class.java)
    private val cam = act.getSystemService(CameraManager::class.java)
    private val wifi = act.applicationContext.getSystemService(WifiManager::class.java)
    private val bt = act.getSystemService(BluetoothManager::class.java)
    private val prefs = Prefs(act)
    private val main = Handler(Looper.getMainLooper())

    var onChange: (() -> Unit)? = null
    var onPrefsChanged: (() -> Unit)? = null

    private var torchId: String? = null
    private var torchOn = false
    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) {
            if (id == torchId) { torchOn = enabled; onChange?.invoke() }
        }
    }
    private var started = false

    fun start() {
        if (started) return
        started = true
        if (torchId == null) torchId = runCatching {
            cam.cameraIdList.firstOrNull { cam.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        }.getOrNull()
        runCatching { cam.registerTorchCallback(torchCb, main) }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { cam.unregisterTorchCallback(torchCb) }
    }

    private fun canWrite() = Settings.System.canWrite(act)
    private fun dndAccess() = nm.isNotificationPolicyAccessGranted

    fun state(): CcState {
        val cr = act.contentResolver
        val write = canWrite()
        val raw = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
        val auto = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC }.getOrDefault(false)
        val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return CcState(
            wifi = runCatching { wifi.isWifiEnabled }.getOrNull(),
            bt = runCatching { bt.adapter?.isEnabled }.getOrNull(),
            torch = torchOn,
            dnd = nm.currentInterruptionFilter.let { it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN },
            autoRotate = runCatching { Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION) == 1 }.getOrNull(),
            ringer = am.ringerMode,
            music = prefs.music, sfx = prefs.sounds,
            brightness = if (write) (raw / 255f).coerceIn(0f, 1f).pow(1f / 2.2f) else -1f,
            autoBrightness = auto,
            volume = am.getStreamVolume(AudioManager.STREAM_MUSIC) / maxV.toFloat(),
        )
    }

    private fun open(i: Intent) = runCatching { act.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    private fun askWrite() = open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + act.packageName)))

    /** Returns false when it had to send you to a system screen instead. */
    fun tap(id: Int): Boolean {
        val cr = act.contentResolver
        when (id) {
            WIFI -> { if (!open(Intent(Settings.Panel.ACTION_WIFI))) open(Intent(Settings.ACTION_WIFI_SETTINGS)); return false }
            BT -> { open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); return false }
            TORCH -> { val t = torchId ?: return true; runCatching { cam.setTorchMode(t, !torchOn) } }
            DND -> {
                if (!dndAccess()) { open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); return false }
                val on = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            }
            ROTATE -> {
                if (!canWrite()) { askWrite(); return false }
                val on = runCatching { Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION) == 1 }.getOrDefault(false)
                runCatching { Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, if (on) 0 else 1) }
            }
            RINGER -> {
                val next = when (am.ringerMode) {
                    AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                    AudioManager.RINGER_MODE_VIBRATE -> if (dndAccess()) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_NORMAL
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                runCatching { am.ringerMode = next }
            }
            MUSIC -> { prefs.music = !prefs.music; onPrefsChanged?.invoke() }
            SFX -> { prefs.sounds = !prefs.sounds; onPrefsChanged?.invoke() }
            AUTO_BRIGHT -> {
                if (!canWrite()) { askWrite(); return false }
                val auto = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) == 1 }.getOrDefault(false)
                runCatching { Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, if (auto) 0 else 1) }
            }
            ALLOW_WRITE -> { askWrite(); return false }
            ALLOW_NOTIF -> { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); return false }
        }
        onChange?.invoke()
        return true
    }

    fun slide(id: Int, v: Float) {
        val x = v.coerceIn(0f, 1f)
        when (id) {
            S_BRIGHT -> {
                if (!canWrite()) return
                val cr = act.contentResolver
                runCatching {
                    if (Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) == 1)
                        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (1 + x.pow(2.2f) * 254).toInt())
                }
            }
            S_VOLUME -> {
                val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(x * maxV), 0) }
            }
        }
    }

    // ------------------------------------------------------------------ media

    /** null when we can't see media sessions (needs notification access). */
    var mediaAllowed = true
        private set

    private fun controller(): MediaController? {
        val msm = act.getSystemService(MediaSessionManager::class.java)
        val list = try {
            msm.getActiveSessions(ComponentName(act, NotifService::class.java)).also { mediaAllowed = true }
        } catch (t: SecurityException) { mediaAllowed = false; return null }
        return list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull { it.metadata != null }
    }

    private var lastArtKey: String? = null
    private var lastArt: Bitmap? = null

    fun media(): MediaInfo? {
        val c = runCatching { controller() }.getOrNull() ?: return null
        val md = c.metadata ?: return null
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return null
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val key = c.packageName + title
        if (key != lastArtKey) {
            lastArtKey = key
            val b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            lastArt = b?.let { runCatching { if (it.width > 320) Bitmap.createScaledBitmap(it, 320, 320 * it.height / it.width, true) else it }.getOrNull() }
        }
        return MediaInfo(title, artist, lastArt, c.playbackState?.state == PlaybackState.STATE_PLAYING)
    }

    fun mediaAction(id: Int) {
        val c = runCatching { controller() }.getOrNull() ?: return
        val t = c.transportControls
        when (id) {
            M_PREV -> t.skipToPrevious()
            M_NEXT -> t.skipToNext()
            M_PLAY -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
        }
        main.postDelayed({ onChange?.invoke() }, 250)
    }
}
