package com.magicpro97.za002launcher.activitycenter

import com.magicpro97.za002launcher.data.TrimCallbacks
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.Za002App
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

internal const val MAX_IN_MEMORY_NOTIFICATIONS = 50
internal const val MAX_PERSISTED_NOTIFICATIONS = 30
internal const val AUTO_CLEAR_GUARD_TTL_MS = 15_000L
private const val PERSIST_DEBOUNCE_MS = 500L
private const val ICON_CACHE_MAX_ENTRIES = 32
private const val ICON_DECODE_PX = 48

/** Lightweight immutable representation of one imported notification shown in Activity Center. */
@Immutable
data class ActivityNotification(
    val id: String,
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String,
    val postedAtMs: Long,
    val isClearable: Boolean,
    val isOngoing: Boolean,
    val unread: Boolean = true,
)

/** Incoming status-bar notification metadata handed to [NotificationStoreLogic]. */
data class IncomingNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String,
    val postedAtMs: Long,
    val isClearable: Boolean,
    val isOngoing: Boolean,
    val isGroupSummary: Boolean,
)

/** Outcome of importing one notification into [NotificationStoreLogic]. */
data class NotificationImportResult(
    val accepted: Boolean,
    val shouldAutoClearStatusBar: Boolean,
    val items: List<ActivityNotification>,
)

/** Outcome of handling an OS `onNotificationRemoved(key)` callback. */
data class NotificationRemovalResult(
    val ignoredBecauseAutoCleared: Boolean,
    val removed: Boolean,
    val items: List<ActivityNotification>,
)

/**
 * Pure, deterministic state holder for Activity Center notifications and the auto-clear race guard.
 *
 * CRITICAL BUG GUARD: when `autoClearStatusBar == true` and a clearable non-ongoing notification
 * arrives, [onPosted] records `key` in [autoClearedKeys] BEFORE returning
 * `shouldAutoClearStatusBar = true`. When the OS immediately calls `onNotificationRemoved(key)`
 * after `cancelNotification(key)`, [onSystemRemoved] recognizes and consumes that key so the
 * newly imported notification is NEVER deleted from Activity Center.
 */
internal class NotificationStoreLogic(
    private val ownPackageName: String,
    private val maxInMemory: Int = MAX_IN_MEMORY_NOTIFICATIONS,
    private val guardTtlMs: Long = AUTO_CLEAR_GUARD_TTL_MS,
) {
    private val items = ArrayList<ActivityNotification>(maxInMemory)
    private val autoClearedKeys = LinkedHashMap<String, Long>()
    private var autoClearEnabled: Boolean = true

    @Synchronized
    fun snapshot(): List<ActivityNotification> = items.toList()

    @Synchronized
    fun unreadCount(): Int = items.count { it.unread }

    @Synchronized
    fun isAutoClearEnabled(): Boolean = autoClearEnabled

    @Synchronized
    fun setAutoClearEnabled(enabled: Boolean) {
        autoClearEnabled = enabled
    }

    @Synchronized
    fun seedFromPersisted(restored: List<ActivityNotification>): List<ActivityNotification> {
        if (restored.isEmpty()) return items.toList()
        val existingKeys = items.mapTo(HashSet()) { it.key }
        restored.forEach { entry ->
            if (entry.packageName != ownPackageName && entry.key !in existingKeys) {
                items.add(entry)
                existingKeys.add(entry.key)
            }
        }
        sortAndTrimLocked()
        return items.toList()
    }

    @Synchronized
    fun onPosted(
        incoming: IncomingNotification,
        nowMs: Long = incoming.postedAtMs,
    ): NotificationImportResult {
        pruneExpiredGuardsLocked(nowMs)
        if (incoming.packageName == ownPackageName || incoming.isGroupSummary) {
            return NotificationImportResult(
                accepted = false,
                shouldAutoClearStatusBar = false,
                items = items.toList(),
            )
        }
        val cleanTitle = incoming.title.trim()
        val cleanBody = incoming.body.trim()
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) {
            return NotificationImportResult(
                accepted = false,
                shouldAutoClearStatusBar = false,
                items = items.toList(),
            )
        }

        val existingIdx = items.indexOfFirst { it.key == incoming.key }
        val entry = ActivityNotification(
            id = incoming.key,
            key = incoming.key,
            packageName = incoming.packageName,
            appName = incoming.appName.ifBlank { incoming.packageName },
            title = cleanTitle.ifEmpty { incoming.appName.ifBlank { incoming.packageName } },
            body = cleanBody,
            postedAtMs = incoming.postedAtMs,
            isClearable = incoming.isClearable,
            isOngoing = incoming.isOngoing,
            unread = true,
        )
        if (existingIdx >= 0) {
            items[existingIdx] = entry
        } else {
            items.add(entry)
        }
        sortAndTrimLocked()

        val shouldAutoClear = autoClearEnabled && incoming.isClearable && !incoming.isOngoing
        if (shouldAutoClear) {
            autoClearedKeys[incoming.key] = nowMs
        }
        return NotificationImportResult(
            accepted = true,
            shouldAutoClearStatusBar = shouldAutoClear,
            items = items.toList(),
        )
    }

    @Synchronized
    fun onSystemRemoved(
        key: String,
        nowMs: Long,
    ): NotificationRemovalResult {
        pruneExpiredGuardsLocked(nowMs)
        val guardedAt = autoClearedKeys.remove(key)
        if (guardedAt != null && (nowMs - guardedAt) <= guardTtlMs) {
            return NotificationRemovalResult(
                ignoredBecauseAutoCleared = true,
                removed = false,
                items = items.toList(),
            )
        }
        val removed = items.removeAll { it.key == key }
        return NotificationRemovalResult(
            ignoredBecauseAutoCleared = false,
            removed = removed,
            items = items.toList(),
        )
    }

    @Synchronized
    fun dismiss(key: String): List<ActivityNotification> {
        autoClearedKeys.remove(key)
        items.removeAll { it.key == key }
        return items.toList()
    }

    @Synchronized
    fun clearAll(): List<ActivityNotification> {
        autoClearedKeys.clear()
        items.clear()
        return emptyList()
    }

    @Synchronized
    fun markAllRead(): List<ActivityNotification> {
        for (i in items.indices) {
            if (items[i].unread) {
                items[i] = items[i].copy(unread = false)
            }
        }
        return items.toList()
    }

    private fun sortAndTrimLocked() {
        items.sortByDescending { it.postedAtMs }
        while (items.size > maxInMemory) {
            items.removeAt(items.lastIndex)
        }
    }

    private fun pruneExpiredGuardsLocked(nowMs: Long) {
        val it = autoClearedKeys.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val age = nowMs - entry.value
            if (age > guardTtlMs || age < -guardTtlMs) {
                it.remove()
            }
        }
    }
}

/** Encodes up to [MAX_PERSISTED_NOTIFICATIONS] lightweight text entries as JSON for DataStore. */
internal fun List<ActivityNotification>.encodePersistedNotifications(
    limit: Int = MAX_PERSISTED_NOTIFICATIONS,
): String {
    val array = JSONArray()
    take(limit).forEach { n ->
        array.put(
            JSONObject().apply {
                put("key", n.key)
                put("pkg", n.packageName)
                put("app", n.appName)
                put("title", n.title)
                put("body", n.body)
                put("ts", n.postedAtMs)
                put("clr", n.isClearable)
                put("ong", n.isOngoing)
                put("unr", n.unread)
            },
        )
    }
    return array.toString()
}

/** Decodes persisted JSON notification snapshots; returns empty list on malformed input. */
internal fun String?.decodePersistedNotifications(): List<ActivityNotification> {
    if (isNullOrBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(this)
        buildList(array.length().coerceAtMost(MAX_PERSISTED_NOTIFICATIONS)) {
            for (i in 0 until array.length().coerceAtMost(MAX_PERSISTED_NOTIFICATIONS)) {
                val obj = array.optJSONObject(i) ?: continue
                val key = obj.optString("key").ifBlank { continue }
                val pkg = obj.optString("pkg").ifBlank { continue }
                add(
                    ActivityNotification(
                        id = key,
                        key = key,
                        packageName = pkg,
                        appName = obj.optString("app").ifBlank { pkg },
                        title = obj.optString("title"),
                        body = obj.optString("body"),
                        postedAtMs = obj.optLong("ts", 0L),
                        isClearable = obj.optBoolean("clr", true),
                        isOngoing = obj.optBoolean("ong", false),
                        unread = obj.optBoolean("unr", false),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
}

/** Formats relative Vietnamese timestamp for notification cards (e.g. "Vừa xong", "5 phút trước"). */
internal fun Long.formatRelativeTimeVi(nowMs: Long): String {
    val diffMs = (nowMs - this).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    return when {
        minutes < 1L -> "Vừa xong"
        minutes < 60L -> "$minutes phút trước"
        minutes < 24L * 60L -> "${minutes / 60L} giờ trước"
        else -> "${minutes / (24L * 60L)} ngày trước"
    }
}

/** Formats unread count for the StatusStrip badge (`1..99`, `99+`, or null when zero). */
internal fun Int.formatUnreadBadge(): String? = when {
    this <= 0 -> null
    this > 99 -> "99+"
    else -> toString()
}

/**
 * Bounded LRU cache (max 32 icons) decoding notification app icons off the main thread and
 * clearing automatically on [Za002App.onTrimMemory] / `onLowMemory`.
 */
internal class NotificationIconCache(
    context: Context,
    trimCallbacks: TrimCallbacks,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val cache = LruCache<String, ImageBitmap>(ICON_CACHE_MAX_ENTRIES)
    private val trimCallback: () -> Unit = { clear() }

    init {
        trimCallbacks.register(trimCallback)
    }

    suspend fun iconFor(packageName: String): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        return withContext(ioDispatcher) {
            cache.get(packageName)?.let { return@withContext it }
            val decoded = runCatching {
                val drawable = appContext.packageManager.getApplicationIcon(packageName)
                drawable.toScaledImageBitmap(ICON_DECODE_PX)
            }.getOrNull()
            if (decoded != null) {
                cache.put(packageName, decoded)
            }
            decoded
        }
    }

    fun clear() {
        cache.evictAll()
    }
}

private fun Drawable.toScaledImageBitmap(sizePx: Int): ImageBitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    setBounds(0, 0, sizePx, sizePx)
    draw(canvas)
    return bmp.asImageBitmap()
}

/** Reactive repository backing Activity Center notifications and the shared [NotificationListenerService]. */
interface ActivityCenterNotificationRepository {
    val notifications: StateFlow<List<ActivityNotification>>
    val unreadCount: StateFlow<Int>
    val autoClearStatusBar: StateFlow<Boolean>
    val hasNotificationAccess: StateFlow<Boolean>

    fun refreshAccessState()
    fun registerCancelHandler(handler: ((String) -> Unit)?)
    fun onListenerConnected(connected: Boolean)
    fun onNotificationPosted(incoming: IncomingNotification, contentIntent: PendingIntent?): Boolean
    fun onNotificationRemoved(key: String)
    fun pendingIntentFor(key: String): PendingIntent?
    fun setAutoClearStatusBar(enabled: Boolean)
    fun dismiss(key: String)
    fun clearAll()
    fun markAllRead()
    suspend fun loadAppIcon(packageName: String): ImageBitmap?
}

internal class DefaultActivityCenterNotificationRepository(
    context: Context,
    trimCallbacks: TrimCallbacks,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ActivityCenterNotificationRepository {

    private val appContext = context.applicationContext
    private val dataStore = appContext.activityCenterDataStore
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val store = NotificationStoreLogic(ownPackageName = appContext.packageName)
    private val iconCache = NotificationIconCache(appContext, trimCallbacks, ioDispatcher)
    private val pendingIntents = ConcurrentHashMap<String, PendingIntent>()

    private val _notifications = MutableStateFlow<List<ActivityNotification>>(emptyList())
    override val notifications: StateFlow<List<ActivityNotification>> = _notifications.asStateFlow()

    private val _unreadCount = MutableStateFlow(0)
    override val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    private val _autoClearStatusBar = MutableStateFlow(true)
    override val autoClearStatusBar: StateFlow<Boolean> = _autoClearStatusBar.asStateFlow()

    private val _hasNotificationAccess = MutableStateFlow(isNotificationListenerEnabled())
    override val hasNotificationAccess: StateFlow<Boolean> = _hasNotificationAccess.asStateFlow()

    @Volatile private var cancelHandler: ((String) -> Unit)? = null
    private var persistJob: Job? = null

    init {
        scope.launch {
            val prefs = dataStore.data
                .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
                .first()
            val autoClear = prefs[KEY_AUTO_CLEAR] ?: true
            store.setAutoClearEnabled(autoClear)
            _autoClearStatusBar.value = autoClear
            val restored = prefs[KEY_PERSISTED_ITEMS].decodePersistedNotifications()
            publish(store.seedFromPersisted(restored), schedulePersist = false)
        }
    }

    override fun refreshAccessState() {
        _hasNotificationAccess.value = isNotificationListenerEnabled()
    }

    override fun registerCancelHandler(handler: ((String) -> Unit)?) {
        cancelHandler = handler
    }

    override fun onListenerConnected(connected: Boolean) {
        _hasNotificationAccess.value = connected || isNotificationListenerEnabled()
    }

    override fun onNotificationPosted(
        incoming: IncomingNotification,
        contentIntent: PendingIntent?,
    ): Boolean {
        val result = store.onPosted(incoming, System.currentTimeMillis())
        if (!result.accepted) return false
        if (contentIntent != null) {
            pendingIntents[incoming.key] = contentIntent
        } else {
            pendingIntents.remove(incoming.key)
        }
        prunePendingIntents(result.items)
        publish(result.items, schedulePersist = true)
        return result.shouldAutoClearStatusBar
    }

    override fun onNotificationRemoved(key: String) {
        val result = store.onSystemRemoved(key, System.currentTimeMillis())
        if (result.removed) {
            pendingIntents.remove(key)
            publish(result.items, schedulePersist = true)
        }
    }

    override fun pendingIntentFor(key: String): PendingIntent? = pendingIntents[key]

    override fun setAutoClearStatusBar(enabled: Boolean) {
        store.setAutoClearEnabled(enabled)
        _autoClearStatusBar.value = enabled
        scope.launch {
            try { dataStore.edit { it[KEY_AUTO_CLEAR] = enabled } } catch (_: Throwable) {}
        }
    }

    override fun dismiss(key: String) {
        val target = _notifications.value.firstOrNull { it.key == key }
        pendingIntents.remove(key)
        val updated = store.dismiss(key)
        publish(updated, schedulePersist = true)
        if (target != null && target.isClearable && !target.isOngoing) {
            try { cancelHandler?.invoke(key) } catch (_: Throwable) {}
        }
    }

    override fun clearAll() {
        val clearableKeys = _notifications.value
            .filter { it.isClearable && !it.isOngoing }
            .map { it.key }
        pendingIntents.clear()
        publish(store.clearAll(), schedulePersist = true)
        val handler = cancelHandler
        if (handler != null) {
            clearableKeys.forEach { key -> try { handler(key) } catch (_: Throwable) {} }
        }
    }

    override fun markAllRead() {
        val updated = store.markAllRead()
        publish(updated, schedulePersist = true)
    }

    override suspend fun loadAppIcon(packageName: String): ImageBitmap? =
        iconCache.iconFor(packageName)

    private fun isNotificationListenerEnabled(): Boolean =
        runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(appContext)
                .contains(appContext.packageName)
        }.getOrDefault(false)

    private fun prunePendingIntents(active: List<ActivityNotification>) {
        val liveKeys = active.mapTo(HashSet()) { it.key }
        pendingIntents.keys.retainAll(liveKeys)
    }

    private fun publish(list: List<ActivityNotification>, schedulePersist: Boolean) {
        _notifications.value = list
        _unreadCount.value = list.count { it.unread }
        if (schedulePersist) {
            persistJob?.cancel()
            persistJob = scope.launch {
                delay(PERSIST_DEBOUNCE_MS)
                val encoded = list.encodePersistedNotifications()
                try {
                    dataStore.edit { it[KEY_PERSISTED_ITEMS] = encoded }
                } catch (_: Throwable) {
                }
            }
        }
    }

    private companion object {
        val KEY_AUTO_CLEAR = booleanPreferencesKey("auto_clear_status_bar")
        val KEY_PERSISTED_ITEMS = stringPreferencesKey("persisted_notifications_json")
    }
}
