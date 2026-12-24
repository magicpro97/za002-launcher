package com.magicpro97.za002launcher.domain.quickapps

/**
 * Immutable persisted configuration for all 6 quick-launch slots:
 * - `null` package means automatic system default.
 * - [fullscreenSlots] stores which slots open Full-Screen (`AUDIO` & `VOICE` default to Full-Screen;
 *   `NAV`, `MEDIA1`, `BROWSER`, `RADIO` default to floating pane unless toggled by owner).
 */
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
