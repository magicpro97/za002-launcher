package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.pane.isAlwaysFullscreenPackage
import com.magicpro97.za002launcher.domain.quickapps.QuickAppsConfig
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import com.magicpro97.za002launcher.domain.quickapps.defaultPackagesForQuickSlot

/** Default human-readable fallback name for [slot] when using system auto-detection. */
internal fun defaultAppNameForQuickSlot(slot: QuickLaunchSlot): String = when (slot) {
    QuickLaunchSlot.NAV -> "Bản đồ mặc định"
    QuickLaunchSlot.MEDIA1 -> "YouTube"
    QuickLaunchSlot.BROWSER -> "Chrome"
    QuickLaunchSlot.AUDIO -> "Âm thanh / EQ"
    QuickLaunchSlot.VOICE -> "Kiki / Trợ lý giọng nói"
    QuickLaunchSlot.RADIO -> "Radio"
}

/** Resolution result for tapping one [QuickLaunchSlot]. */
internal data class QuickSlotResolution(
    val packageName: String?,
    val isCustom: Boolean,
    val launchFullscreen: Boolean,
)

/**
 * Resolves which package and launch mode (`Full-Screen` vs floating pane) should run for [slot]:
 * - Uses the custom override ONLY when it is currently installed ([isInstalled]); if the custom
 *   app was uninstalled, safely falls back to the first installed system default candidate.
 * - `AUDIO` and any [isAlwaysFullscreenPackage] ALWAYS open full-screen even when `Khung` is set
 *   for built-in Audio/EQ/360 packages; custom non-EQ apps follow the slot's `Khung` / `Toàn màn` toggle.
 */
internal fun resolveQuickSlotTarget(
    slot: QuickLaunchSlot,
    config: QuickAppsConfig,
    isInstalled: (String) -> Boolean,
    defaultCandidates: List<String> = defaultPackagesForQuickSlot(slot),
): QuickSlotResolution {
    val custom = config.customPackageFor(slot)
    val customValid = custom != null && isInstalled(custom)
    val resolvedPkg = if (customValid) {
        custom
    } else {
        defaultCandidates.firstOrNull(isInstalled)
    }
    val alwaysFull = isAlwaysFullscreenPackage(resolvedPkg) ||
        (slot == QuickLaunchSlot.AUDIO && !customValid)
    val launchFull = alwaysFull || config.isFullscreen(slot)
    return QuickSlotResolution(
        packageName = resolvedPkg,
        isCustom = customValid,
        launchFullscreen = launchFull,
    )
}

/**
 * Returns `true` when [activePanePackage] matches the currently resolved app for [slot] so Rail
 * active-highlight pills track custom quick-app replacements automatically.
 */
internal fun isQuickSlotActive(
    slot: QuickLaunchSlot,
    activePanePackage: String?,
    config: QuickAppsConfig,
): Boolean {
    if (activePanePackage.isNullOrBlank()) return false
    val custom = config.customPackageFor(slot)
    if (custom != null) return activePanePackage == custom
    return activePanePackage in defaultPackagesForQuickSlot(slot)
}
