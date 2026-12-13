package com.magicpro97.za002launcher

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Exists only to hold the notification-access grant. `MediaSessionManager.getActiveSessions()` needs
 * MEDIA_CONTENT_CONTROL (signature-only) or an enabled notification listener; this empty subclass is
 * the listener the grant is given to.
 */
class MediaListener : NotificationListenerService()

/** One active session, flattened for [pickSession] so the choice is testable without Android. */
internal class SessionInfo(
    val id: Int,
    val app: String,
    val title: String?,
    val playing: Boolean,
    val lastActive: Long,
)

/**
 * Which session the card narrates: a playing one first (so a paused Spotify does not shadow the
 * radio that is actually sounding), otherwise the one that last moved. Null when there is none.
 */
internal fun pickSession(sessions: List<SessionInfo>): SessionInfo? =
    sessions.firstOrNull { it.playing } ?: sessions.maxByOrNull { it.lastActive }

/** What the media card prints; a null [app]/[title] is drawn as a dash, never invented. */
@Immutable
internal data class NowPlaying(
    val app: String? = null,
    val title: String? = null,
    val playing: Boolean = false,
    val needsGrant: Boolean = false,
)

/**
 * Reads the active MediaSession (music apps and AOSP's AVRCP Bluetooth player both publish there)
 * and steers it through TransportControls. Follows the notification-listener grant; with no grant
 * the card says so instead of guessing.
 */
internal class MediaWatcher(private val context: Context) {

    private val component = ComponentName(context, MediaListener::class.java)
    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now.asStateFlow()

    private var manager: MediaSessionManager? = null
    private var controllers: List<MediaController> = emptyList()
    private var current: MediaController? = null
    private val labels = HashMap<String, String>()

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }

    private val sessions =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> attach(list ?: emptyList()) }

    fun start() {
        if (!NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)) {
            _now.value = NowPlaying(needsGrant = true)
            return
        }
        val m = context.getSystemService(MediaSessionManager::class.java) ?: return
        manager = m
        try {
            attach(m.getActiveSessions(component))
            m.addOnActiveSessionsChangedListener(sessions, component)
        } catch (e: SecurityException) {
            // The grant was revoked or belongs to another component; the card asks again.
            _now.value = NowPlaying(needsGrant = true)
        }
    }

    fun stop() {
        manager?.let {
            try {
                it.removeOnActiveSessionsChangedListener(sessions)
            } catch (e: RuntimeException) {
                // The listener was never added (no grant, or the manager already dropped it).
            }
        }
        manager = null
        attach(emptyList())
        _now.value = NowPlaying()
    }

    /**
     * Steers the picked session. False when there is none, so the caller can fall back to
     * AudioManager's media-key dispatch the way the stock card does.
     */
    fun control(keyCode: Int): Boolean {
        val controller = current ?: return false
        val controls = controller.transportControls
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> controls.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> controls.pause()
            KeyEvent.KEYCODE_MEDIA_NEXT -> controls.skipToNext()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> controls.skipToPrevious()
            else -> return false
        }
        return true
    }

    private fun attach(list: List<MediaController>) {
        // A controller that died between two refreshes throws on both calls; a callback on it is moot.
        controllers.forEach { controller ->
            try {
                controller.unregisterCallback(callback)
            } catch (e: RuntimeException) {
                // Session already gone.
            }
        }
        controllers = list
        controllers.forEach { controller ->
            try {
                controller.registerCallback(callback)
            } catch (e: RuntimeException) {
                // Session already gone.
            }
        }
        refresh()
    }

    private fun refresh() {
        val infos = controllers.mapIndexed { index, controller ->
            SessionInfo(
                id = index,
                app = appLabel(controller.packageName),
                title = controller.metadata?.description?.title?.toString()?.ifBlank { null },
                playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING,
                lastActive = controller.playbackState?.lastPositionUpdateTime ?: 0L,
            )
        }
        val best = pickSession(infos)
        current = best?.let { controllers[it.id] }
        _now.value = NowPlaying(best?.app, best?.title, best?.playing ?: false)
    }

    private fun appLabel(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }
}
