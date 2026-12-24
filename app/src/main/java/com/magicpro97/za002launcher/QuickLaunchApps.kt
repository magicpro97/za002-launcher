package com.magicpro97.za002launcher

import androidx.compose.runtime.Immutable
import com.magicpro97.za002launcher.domain.pane.ALWAYS_FULLSCREEN_PACKAGES
import com.magicpro97.za002launcher.domain.pane.isAlwaysFullscreenPackage
import com.magicpro97.za002launcher.domain.quickapps.DEFAULT_FULLSCREEN_QUICK_SLOTS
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

/**
 * Immutable persisted configuration for all 6 quick-launch slots:
 * - `null` package means automatic system default.
 * - [fullscreenSlots] stores which slots open Full-Screen (`AUDIO` & `VOICE` default to Full-Screen;
 *   `NAV`, `MEDIA1`, `BROWSER`, `RADIO` default to floating pane unless toggled by owner).
 */
@Immutable
data class QuickAppsConfig(
    val navPkg: String? = null,
    val media1Pkg: String? = null,
    val browserPkg: String? = null,
    val audioPkg: String? = null,
    val voicePkg: String? = null,
    val radioPkg: String? = null,
    val fullscreenSlots: Set<QuickLaunchSlot> = DEFAULT_FULLSCREEN_QUICK_SLOTS,
) {
    fun customPackageFor(slot: QuickLaunchSlot): String? = when (slot) {
        QuickLaunchSlot.NAV -> navPkg
        QuickLaunchSlot.MEDIA1 -> media1Pkg
        QuickLaunchSlot.BROWSER -> browserPkg
        QuickLaunchSlot.AUDIO -> audioPkg
        QuickLaunchSlot.VOICE -> voicePkg
        QuickLaunchSlot.RADIO -> radioPkg
    }?.trim()?.takeIf { it.isNotEmpty() }

    fun isFullscreen(slot: QuickLaunchSlot): Boolean = slot in fullscreenSlots

    fun withPackage(slot: QuickLaunchSlot, packageName: String?): QuickAppsConfig {
        val clean = packageName?.trim()?.takeIf { it.isNotEmpty() }
        return when (slot) {
            QuickLaunchSlot.NAV -> copy(navPkg = clean)
            QuickLaunchSlot.MEDIA1 -> copy(media1Pkg = clean)
            QuickLaunchSlot.BROWSER -> copy(browserPkg = clean)
            QuickLaunchSlot.AUDIO -> copy(audioPkg = clean)
            QuickLaunchSlot.VOICE -> copy(voicePkg = clean)
            QuickLaunchSlot.RADIO -> copy(radioPkg = clean)
        }
    }

    fun withFullscreen(slot: QuickLaunchSlot, fullscreen: Boolean): QuickAppsConfig {
        val updated = if (fullscreen) fullscreenSlots + slot else fullscreenSlots - slot
        return copy(fullscreenSlots = updated)
    }

    /**
     * Extra packages that should always launch full-screen based on the owner's quick-slot
     * `Toàn màn` toggles (in addition to [ALWAYS_FULLSCREEN_PACKAGES]).
     */
    fun extraFullscreenPackages(): Set<String> = buildSet {
        for (slot in fullscreenSlots) {
            val custom = customPackageFor(slot)
            if (custom != null) {
                add(custom)
            } else {
                addAll(defaultPackagesForQuickSlot(slot))
            }
        }
    }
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
