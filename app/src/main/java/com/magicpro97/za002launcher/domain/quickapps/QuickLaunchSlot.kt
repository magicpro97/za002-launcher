package com.magicpro97.za002launcher.domain.quickapps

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

internal val DEFAULT_FULLSCREEN_QUICK_SLOTS: Set<QuickLaunchSlot> =
    QuickLaunchSlot.entries.filter { it.defaultFullscreen }.toSet()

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

internal const val RADIO_PACKAGE = "com.hcn.autoradio"
internal val NAV_PACKAGES = listOf("vn.vietmap.live", "com.autonavi.amapauto", "com.google.android.apps.maps")

/** Preferred Vietnamese automotive voice assistant packages installed on TMAS ZA002 units. */
internal val VOICE_ASSISTANT_PACKAGES = listOf(
    "ai.zalo.kiki.car",
    "com.tmas.assistant",
    "com.asvoice.asvoiceai",
)

/** Default package candidates tried in priority order when a [QuickLaunchSlot] has no custom override. */
internal fun defaultPackagesForQuickSlot(slot: QuickLaunchSlot): List<String> = when (slot) {
    QuickLaunchSlot.NAV -> NAV_PACKAGES
    QuickLaunchSlot.MEDIA1 -> listOf("com.google.android.youtube")
    QuickLaunchSlot.BROWSER -> listOf("com.android.chrome")
    QuickLaunchSlot.AUDIO -> listOf("com.hcn.autoeq", "com.hcn.dsp", "com.tmas.dsp", "com.android.musicfx")
    QuickLaunchSlot.VOICE -> VOICE_ASSISTANT_PACKAGES
    QuickLaunchSlot.RADIO -> listOf(RADIO_PACKAGE)
}
