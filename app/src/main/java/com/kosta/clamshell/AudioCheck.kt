package com.kosta.clamshell

import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState

/**
 * Decides whether another app is really making sound, so the background music can step aside.
 *
 * Android's list of "active" players also holds players that are only paused, so a paused
 * Spotify or YouTube used to keep HOME silent until that app was closed. Now:
 *  - with notification access, the media sessions say exactly who is playing;
 *  - without it, a listed media player only counts while music is actually coming out
 *    of the speaker and that music isn't ours.
 */
object AudioCheck {
    private val PLAYING = setOf(
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
    )

    fun othersPlaying(ctx: Context, ownPlaying: Boolean): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return false
        if (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION) return true
        sessionsPlaying(ctx)?.let { return it }
        val listed = runCatching {
            am.activePlaybackConfigurations.any {
                val u = it.audioAttributes.usage
                u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_VOICE_COMMUNICATION
            }
        }.getOrDefault(false)
        if (!listed) return false
        return !ownPlaying && am.isMusicActive
    }

    /** null when we aren't allowed to look at media sessions. */
    fun sessionsPlaying(ctx: Context): Boolean? = try {
        val msm = ctx.getSystemService(MediaSessionManager::class.java)
        msm.getActiveSessions(ComponentName(ctx, NotifService::class.java))
            .any { it.packageName != ctx.packageName && (it.playbackState?.state ?: -1) in PLAYING }
    } catch (t: Throwable) { null }
}
