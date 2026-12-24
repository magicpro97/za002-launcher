package com.magicpro97.za002launcher

import androidx.compose.runtime.Immutable
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.domain.pane.ALWAYS_FULLSCREEN_PACKAGES
import com.magicpro97.za002launcher.domain.pane.isAlwaysFullscreenPackage

/**
 * Customizable quick-launch shortcut slots on the Left Rail and Right Rail (Radio).
 * Each slot supports an optional custom package override and an independent `Khung` / `Toàn màn`
 * launch mode persisted in DataStore.
 */
enum class QuickLaunchSlot(
    val label: String,
    val defaultFullscreen: Boolean,
) {
    NAV("Bản đồ", defaultFullscreen = false),
    MEDIA1("YouTube", defaultFullscreen = false),
    BROWSER("Chrome", defaultFullscreen = false),
    AUDIO("Âm thanh / EQ", defaultFullscreen = true),
    VOICE("Trợ lý giọng nói", defaultFullscreen = true),
    RADIO("Radio", defaultFullscreen = false),
}

/** Default package candidates tried in priority order when a [QuickLaunchSlot] has no custom override. */
internal fun defaultPackagesForQuickSlot(slot: QuickLaunchSlot): List<String> = when (slot) {
    QuickLaunchSlot.NAV -> DefaultAppGridRepository.NAV_PACKAGES
    QuickLaunchSlot.MEDIA1 -> listOf("com.google.android.youtube")
    QuickLaunchSlot.BROWSER -> listOf("com.android.chrome")
    QuickLaunchSlot.AUDIO -> listOf("com.hcn.autoeq", "com.hcn.dsp", "com.tmas.dsp", "com.android.musicfx")
    QuickLaunchSlot.VOICE -> VOICE_ASSISTANT_PACKAGES
    QuickLaunchSlot.RADIO -> listOf(DefaultAppGridRepository.RADIO_PACKAGE)
}

/** Default human-readable fallback name for [slot] when using system auto-detection. */
internal fun defaultAppNameForQuickSlot(slot: QuickLaunchSlot): String = when (slot) {
    QuickLaunchSlot.NAV -> "Bản đồ mặc định"
    QuickLaunchSlot.MEDIA1 -> "YouTube"
    QuickLaunchSlot.BROWSER -> "Chrome"
    QuickLaunchSlot.AUDIO -> "Âm thanh / EQ"
    QuickLaunchSlot.VOICE -> "Kiki / Trợ lý giọng nói"
    QuickLaunchSlot.RADIO -> "Radio"
}

internal val DEFAULT_FULLSCREEN_QUICK_SLOTS: Set<QuickLaunchSlot> =
    QuickLaunchSlot.entries.filter { it.defaultFullscreen }.toSet()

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

/** Encodes [slots] as a comma-separated stable string for Preferences DataStore. */
internal fun encodeFullscreenQuickSlots(slots: Set<QuickLaunchSlot>): String =
    QuickLaunchSlot.entries.filter { it in slots }.joinToString(",") { it.name }

/**
 * Decodes persisted fullscreen slot names from DataStore; `null` (never written yet) returns
 * [DEFAULT_FULLSCREEN_QUICK_SLOTS], while an explicit empty string `""` returns an empty set.
 */
internal fun parseFullscreenQuickSlots(raw: String?): Set<QuickLaunchSlot> {
    if (raw == null) return DEFAULT_FULLSCREEN_QUICK_SLOTS
    if (raw.isBlank()) return emptySet()
    val out = LinkedHashSet<QuickLaunchSlot>()
    for (token in raw.split(',')) {
        val name = token.trim()
        if (name.isEmpty()) continue
        QuickLaunchSlot.entries.firstOrNull { it.name == name }?.let(out::add)
    }
    return out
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
