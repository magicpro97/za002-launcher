package com.magicpro97.za002launcher.domain.pane

/** Target column slot on the 1600×720 home screen where a floating pane app can open. */
enum class PaneSlot {
    /** Column 1 (left of center car pane, beside left rail). */
    LEFT,

    /** Column 3 (right of center car pane, beside right rail). */
    RIGHT,
}

/** 3-way app launch target chosen in the App Grid segmented selector (`Trái | Phải | Toàn màn`). */
enum class PaneLaunchMode {
    LEFT,
    RIGHT,
    FULLSCREEN,
}

/** Maps a [PaneLaunchMode] to its floating [PaneSlot], or `null` when launching full-screen. */
internal fun PaneLaunchMode.toPaneSlotOrNull(): PaneSlot? = when (this) {
    PaneLaunchMode.LEFT -> PaneSlot.LEFT
    PaneLaunchMode.RIGHT -> PaneSlot.RIGHT
    PaneLaunchMode.FULLSCREEN -> null
}

/** Maps a physical floating [PaneSlot] to its corresponding [PaneLaunchMode]. */
internal fun PaneSlot.toLaunchMode(): PaneLaunchMode = when (this) {
    PaneSlot.LEFT -> PaneLaunchMode.LEFT
    PaneSlot.RIGHT -> PaneLaunchMode.RIGHT
}

/** Parses persisted DataStore string into [PaneLaunchMode], defaulting cleanly to [PaneLaunchMode.LEFT]. */
internal fun parsePaneLaunchMode(raw: String?): PaneLaunchMode = when (raw) {
    PaneLaunchMode.LEFT.name -> PaneLaunchMode.LEFT
    PaneLaunchMode.RIGHT.name -> PaneLaunchMode.RIGHT
    PaneLaunchMode.FULLSCREEN.name -> PaneLaunchMode.FULLSCREEN
    else -> PaneLaunchMode.LEFT
}

/** Opposite floating side slot (`LEFT ↔ RIGHT`). */
internal fun PaneSlot.opposite(): PaneSlot =
    if (this == PaneSlot.LEFT) PaneSlot.RIGHT else PaneSlot.LEFT
