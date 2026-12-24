package com.magicpro97.za002launcher.data.pane

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.pane.isAutoRestoreBlockedPackage
import com.magicpro97.za002launcher.domain.pane.parsePaneLaunchMode
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

internal val KEY_PANE_APP = stringPreferencesKey("pane_app")
internal val KEY_TARGET_PANE = stringPreferencesKey("target_pane")
internal val KEY_ACTIVE_PANE_SLOT = stringPreferencesKey("active_pane_slot")
internal val KEY_LEFT_PANE_APP = stringPreferencesKey("left_pane_app")
internal val KEY_RIGHT_PANE_APP = stringPreferencesKey("right_pane_app")
internal val KEY_LAST_RESTORE_ATTEMPT_MS = longPreferencesKey("last_restore_attempt_ms")
internal val KEY_LAST_RESTORE_SUCCESS_MS = longPreferencesKey("last_restore_success_ms")

/** Snapshot of persisted floating-pane state + crash-loop timestamps restored on cold start. */
data class PersistedPaneState(
    val targetPane: PaneLaunchMode = PaneLaunchMode.LEFT,
    val activeSlot: PaneSlot? = null,
    val activeApp: String? = null,
    val leftApp: String? = null,
    val rightApp: String? = null,
    val lastRestoreAttemptMs: Long = 0L,
    val lastRestoreSuccessMs: Long = 0L,
)

internal fun parseSlot(raw: String?): PaneSlot? = when (raw) {
    PaneSlot.LEFT.name -> PaneSlot.LEFT
    PaneSlot.RIGHT.name -> PaneSlot.RIGHT
    else -> null
}

internal suspend fun readPersistedPaneState(dataStore: DataStore<Preferences>): PersistedPaneState {
    val p = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .first()
    return PersistedPaneState(
        targetPane = parsePaneLaunchMode(p[KEY_TARGET_PANE]),
        activeSlot = parseSlot(p[KEY_ACTIVE_PANE_SLOT]),
        activeApp = p[KEY_PANE_APP],
        leftApp = p[KEY_LEFT_PANE_APP],
        rightApp = p[KEY_RIGHT_PANE_APP],
        lastRestoreAttemptMs = p[KEY_LAST_RESTORE_ATTEMPT_MS] ?: 0L,
        lastRestoreSuccessMs = p[KEY_LAST_RESTORE_SUCCESS_MS] ?: 0L,
    )
}

internal suspend fun writeTargetPaneState(
    dataStore: DataStore<Preferences>,
    mode: PaneLaunchMode,
) {
    dataStore.edit { it[KEY_TARGET_PANE] = mode.name }
}

internal fun isFlattenedComponentBlockedFromPane(
    flattenedComponent: String?,
    extraFullscreenPackages: Set<String> = emptySet(),
): Boolean {
    val pkg = flattenedComponent?.substringBefore('/')?.trim().orEmpty()
    if (pkg.isEmpty()) return false
    return isAutoRestoreBlockedPackage(pkg, extraFullscreenPackages)
}

/**
 * Reads persisted floating-pane state and actively scrubs any stale legacy entries (e.g.
 * `ivicar.cn.ivicaravm`, `com.hcn.autoeq`, `com.hcn.autosetting`, `com.termux`,
 * `com.android.settings`, or fullscreen quick-slot apps left over from an older APK install)
 * directly from [dataStore] so they can NEVER be `auto-restore`d into a floating slot.
 */
internal suspend fun sanitizePersistedPaneState(
    dataStore: DataStore<Preferences>,
    extraFullscreenPackages: Set<String> = emptySet(),
): PersistedPaneState {
    val raw = readPersistedPaneState(dataStore)
    val activeBlocked = isFlattenedComponentBlockedFromPane(raw.activeApp, extraFullscreenPackages)
    val leftBlocked = isFlattenedComponentBlockedFromPane(raw.leftApp, extraFullscreenPackages)
    val rightBlocked = isFlattenedComponentBlockedFromPane(raw.rightApp, extraFullscreenPackages)
    if (activeBlocked || leftBlocked || rightBlocked) {
        dataStore.edit { p ->
            if (activeBlocked) {
                p.remove(KEY_ACTIVE_PANE_SLOT)
                p.remove(KEY_PANE_APP)
            }
            if (leftBlocked) {
                p.remove(KEY_LEFT_PANE_APP)
            }
            if (rightBlocked) {
                p.remove(KEY_RIGHT_PANE_APP)
            }
        }
    }
    return raw.copy(
        activeSlot = if (activeBlocked) null else raw.activeSlot,
        activeApp = if (activeBlocked) null else raw.activeApp,
        leftApp = if (leftBlocked) null else raw.leftApp,
        rightApp = if (rightBlocked) null else raw.rightApp,
    )
}

internal suspend fun writeActivePaneState(
    dataStore: DataStore<Preferences>,
    slot: PaneSlot?,
    flattenedComponent: String?,
    syncedTargetPane: PaneLaunchMode? = null,
    extraFullscreenPackages: Set<String> = emptySet(),
) {
    val blocked = isFlattenedComponentBlockedFromPane(flattenedComponent, extraFullscreenPackages)
    dataStore.edit { p ->
        if (slot == null || flattenedComponent == null || blocked) {
            p.remove(KEY_ACTIVE_PANE_SLOT)
            p.remove(KEY_PANE_APP)
        } else {
            p[KEY_ACTIVE_PANE_SLOT] = slot.name
            p[KEY_PANE_APP] = flattenedComponent
            if (slot == PaneSlot.LEFT) {
                p[KEY_LEFT_PANE_APP] = flattenedComponent
                if (p[KEY_RIGHT_PANE_APP] == flattenedComponent) {
                    p.remove(KEY_RIGHT_PANE_APP)
                }
            } else {
                p[KEY_RIGHT_PANE_APP] = flattenedComponent
                if (p[KEY_LEFT_PANE_APP] == flattenedComponent) {
                    p.remove(KEY_LEFT_PANE_APP)
                }
            }
            if (syncedTargetPane != null) {
                p[KEY_TARGET_PANE] = syncedTargetPane.name
            }
        }
    }
}
