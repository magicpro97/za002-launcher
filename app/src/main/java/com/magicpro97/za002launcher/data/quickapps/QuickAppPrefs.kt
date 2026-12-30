package com.magicpro97.za002launcher.data.quickapps

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.domain.quickapps.QuickAppsConfig
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import com.magicpro97.za002launcher.domain.quickapps.encodeFullscreenQuickSlots
import com.magicpro97.za002launcher.domain.quickapps.parseFullscreenQuickSlots

internal val KEY_QUICK_NAV_PKG = stringPreferencesKey("quick_slot_nav_pkg")
internal val KEY_QUICK_MEDIA1_PKG = stringPreferencesKey("quick_slot_media1_pkg")
internal val KEY_QUICK_BROWSER_PKG = stringPreferencesKey("quick_slot_browser_pkg")
internal val KEY_QUICK_AUDIO_PKG = stringPreferencesKey("quick_slot_audio_pkg")
internal val KEY_QUICK_VOICE_PKG = stringPreferencesKey("quick_slot_voice_pkg")
internal val KEY_QUICK_RADIO_PKG = stringPreferencesKey("quick_slot_radio_pkg")
internal val KEY_QUICK_FULLSCREEN_SLOTS = stringPreferencesKey("quick_slot_fullscreen_slots")

internal fun quickSlotKey(slot: QuickLaunchSlot) = when (slot) {
    QuickLaunchSlot.NAV -> KEY_QUICK_NAV_PKG
    QuickLaunchSlot.MEDIA1 -> KEY_QUICK_MEDIA1_PKG
    QuickLaunchSlot.BROWSER -> KEY_QUICK_BROWSER_PKG
    QuickLaunchSlot.AUDIO -> KEY_QUICK_AUDIO_PKG
    QuickLaunchSlot.VOICE -> KEY_QUICK_VOICE_PKG
    QuickLaunchSlot.RADIO -> KEY_QUICK_RADIO_PKG
}

internal fun readQuickAppsFromPreferences(p: Preferences): QuickAppsConfig = QuickAppsConfig(
    navPkg = p[KEY_QUICK_NAV_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    media1Pkg = p[KEY_QUICK_MEDIA1_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    browserPkg = p[KEY_QUICK_BROWSER_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    audioPkg = p[KEY_QUICK_AUDIO_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    voicePkg = p[KEY_QUICK_VOICE_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    radioPkg = p[KEY_QUICK_RADIO_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    fullscreenSlots = parseFullscreenQuickSlots(p[KEY_QUICK_FULLSCREEN_SLOTS]),
)

internal suspend fun writeQuickSlotPackage(
    dataStore: DataStore<Preferences>,
    slot: QuickLaunchSlot,
    packageName: String?,
    authorized: () -> Boolean = { true },
) {
    val clean = packageName?.trim()?.takeIf { it.isNotEmpty() }
    val key = quickSlotKey(slot)
    dataStore.edit { p ->
        if (!authorized()) return@edit
        if (clean == null) p.remove(key) else p[key] = clean
    }
}

internal suspend fun writeQuickSlotFullscreen(
    dataStore: DataStore<Preferences>,
    slot: QuickLaunchSlot,
    fullscreen: Boolean,
    authorized: () -> Boolean = { true },
) {
    dataStore.edit { p ->
        if (!authorized()) return@edit
        val current = parseFullscreenQuickSlots(p[KEY_QUICK_FULLSCREEN_SLOTS])
        val updated = if (fullscreen) current + slot else current - slot
        p[KEY_QUICK_FULLSCREEN_SLOTS] = encodeFullscreenQuickSlots(updated)
    }
}

internal suspend fun resetQuickAppsInDataStore(dataStore: DataStore<Preferences>, authorized: () -> Boolean = { true }): Boolean {
    var admitted = false
    dataStore.edit { p ->
        if (!authorized()) return@edit
        admitted = true
        p.remove(KEY_QUICK_NAV_PKG)
        p.remove(KEY_QUICK_MEDIA1_PKG)
        p.remove(KEY_QUICK_BROWSER_PKG)
        p.remove(KEY_QUICK_AUDIO_PKG)
        p.remove(KEY_QUICK_VOICE_PKG)
        p.remove(KEY_QUICK_RADIO_PKG)
        p.remove(KEY_QUICK_FULLSCREEN_SLOTS)
    }
    return admitted
}
