package org.openpagesync.app

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat

/**
 * Notification listener access is the only way to call MediaSessionManager.getActiveSessions. This service does
 * nothing else: it never reads or stores notifications.
 */
class PageSyncListenerService : NotificationListenerService()

/** Reads the position of, and seeks in, the player the user already uses, through its media session. */
class MediaSessionPlayerAccess(private val context: Context) : PlayerAccess {
    private val listener = ComponentName(context, PageSyncListenerService::class.java)

    override fun hasAccess(): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    private fun controllers(): List<MediaController> {
        if (!hasAccess()) return emptyList()
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        return try { manager.getActiveSessions(listener) } catch (e: SecurityException) { emptyList() }
    }

    private fun keyOf(c: MediaController) = "${c.packageName}/${c.sessionToken.hashCode()}"

    override fun activeSessions(): List<PlayerSession> {
        val now = SystemClock.elapsedRealtime()
        return controllers().map { c ->
            val md = c.metadata
            val st = c.playbackState
            val duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
            val playing = st?.state == PlaybackState.STATE_PLAYING
            PlayerSession(
                key = keyOf(c),
                packageName = c.packageName,
                title = md?.getString(MediaMetadata.METADATA_KEY_TITLE),
                album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM),
                artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST),
                durationMs = duration,
                positionMs = if (st == null) 0 else PlayerPositions.extrapolate(
                    st.position, st.lastPositionUpdateTime, now, st.playbackSpeed, playing, duration,
                ),
                playing = playing,
            )
        }
    }

    override fun seekTo(key: String, positionMs: Long): Boolean {
        val c = controllers().firstOrNull { keyOf(it) == key } ?: return false
        c.transportControls.seekTo(positionMs)
        return true
    }
}
