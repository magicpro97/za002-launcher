package com.magicpro97.za002launcher

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationManagerCompat
import com.magicpro97.za002launcher.activitycenter.ActivityCenterNotificationRepository
import com.magicpro97.za002launcher.activitycenter.IncomingNotification
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * Shared [NotificationListenerService] for both [MediaSessionManager.getActiveSessions] and
 * Activity Center notification import + optional status-bar auto-clear.
 *
 * Reused instead of declaring a second listener service so Android grants one permission once.
 */
@AndroidEntryPoint
class MediaListener : NotificationListenerService() {

    @Inject lateinit var notificationRepository: ActivityCenterNotificationRepository

    private val appLabels = ConcurrentHashMap<String, String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        notificationRepository.onListenerConnected(true)
        notificationRepository.registerCancelHandler { key ->
            try { cancelNotification(key) } catch (_: Throwable) {}
        }
        val current = runCatching { activeNotifications }.getOrNull() ?: return
        current.forEach { sbn -> importNotification(sbn) }
    }

    override fun onListenerDisconnected() {
        notificationRepository.registerCancelHandler(null)
        notificationRepository.onListenerConnected(false)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        notificationRepository.registerCancelHandler(null)
        appLabels.clear()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        importNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        notificationRepository.onNotificationRemoved(key)
    }

    private fun importNotification(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val notif = sbn.notification ?: return
        val extras = notif.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ""
        val body = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
            ?: ""
        val incoming = IncomingNotification(
            key = sbn.key,
            packageName = pkg,
            appName = resolveAppLabel(pkg),
            title = title,
            body = body,
            postedAtMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
            isClearable = sbn.isClearable,
            isOngoing = sbn.isOngoing,
            isGroupSummary = (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
        )
        // Repository records `sbn.key` in `autoClearedKeys` BEFORE returning true, so the
        // asynchronous `onNotificationRemoved(sbn)` callback will NOT delete this entry.
        val shouldAutoClear = notificationRepository.onNotificationPosted(incoming, notif.contentIntent)
        if (shouldAutoClear && sbn.isClearable && !sbn.isOngoing) {
            try { cancelNotification(sbn.key) } catch (_: Throwable) {}
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        appLabels[pkg]?.let { return it }
        if (appLabels.size >= MAX_LABEL_CACHE) appLabels.clear()
        val label = runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
        appLabels[pkg] = label
        return label
    }

    private companion object {
        const val MAX_LABEL_CACHE = 64
    }
}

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
data class NowPlaying(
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
class MediaWatcher(context: Context) {

    private val appContext = context.applicationContext
    private val component = ComponentName(appContext, MediaListener::class.java)
    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now.asStateFlow()

    private val workerThread = HandlerThread("media-watch").apply { start() }
    private val workerHandler = Handler(workerThread.looper)

    @Volatile private var closed = false
    @Volatile private var manager: MediaSessionManager? = null
    @Volatile private var controllers: List<MediaController> = emptyList()
    @Volatile private var current: MediaController? = null
    private val labels = HashMap<String, String>()

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }

    private val sessions =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> attach(list ?: emptyList()) }

    fun start() {
        if (closed) return
        workerHandler.post {
            if (closed) return@post
            if (!NotificationManagerCompat.getEnabledListenerPackages(appContext).contains(appContext.packageName)) {
                _now.value = NowPlaying(needsGrant = true)
                return@post
            }
            val m = appContext.getSystemService(MediaSessionManager::class.java) ?: return@post
            manager = m
            try {
                attach(m.getActiveSessions(component))
                m.addOnActiveSessionsChangedListener(sessions, component, workerHandler)
            } catch (e: SecurityException) {
                // The grant was revoked or belongs to another component; the card asks again.
                _now.value = NowPlaying(needsGrant = true)
            }
        }
    }

    fun stop() {
        if (closed) return
        workerHandler.post { detachAll() }
        // Preserve the last known `_now.value` while backgrounded (e.g. during brief Cam 360 turns)
        // so the media widget never flashes blank on return; `start()` immediately refreshes live state.
    }

    fun close() {
        if (closed) return
        closed = true
        workerHandler.post {
            detachAll()
            labels.clear()
            workerThread.quitSafely()
        }
    }

    private fun detachAll() {
        manager?.let {
            try {
                it.removeOnActiveSessionsChangedListener(sessions)
            } catch (_: RuntimeException) {
                // The listener was never added (no grant, or the manager already dropped it).
            }
        }
        manager = null
        controllers.forEach { controller ->
            try {
                controller.unregisterCallback(callback)
            } catch (_: RuntimeException) {
                // Session already gone.
            }
        }
        controllers = emptyList()
        current = null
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
                controller.registerCallback(callback, workerHandler)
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

    private fun appLabel(pkg: String): String {
        labels[pkg]?.let { return it }
        if (labels.size >= 64) labels.clear()
        val label = runCatching {
            appContext.packageManager.getApplicationLabel(appContext.packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        labels[pkg] = label
        return label
    }
}
