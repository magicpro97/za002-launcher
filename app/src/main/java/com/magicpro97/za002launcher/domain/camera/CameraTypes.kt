package com.magicpro97.za002launcher.domain.camera

/** Active camera view angle shown in the launcher's AR viewport. */
enum class CameraViewAngle {
    FRONT,
    REAR,
    LEFT,
    RIGHT,
    ALL_4;

    /** 1-tap driver cycle order: Trước → Trái → Phải → Sau → 4 Cam → Trước. */
    fun nextAngle(): CameraViewAngle = when (this) {
        FRONT -> LEFT
        LEFT -> RIGHT
        RIGHT -> REAR
        REAR -> ALL_4
        ALL_4 -> FRONT
    }
}

/**
 * How the head unit's primary Camera2 stream (ID `"0"`) packs its video feed:
 * - [QUAD_2X2]: ZA002 AHD 4-channel decoder mosaic packing Front/Rear/Left/Right into 2×2 quadrants
 *   verified on VF3 ZA002 hardware (see [CameraMap.DEFAULT]).
 * - [SINGLE_FULL]: standard single-camera full-frame feed (fallback for non-AVM units / emulators).
 */
enum class CameraFeedMode {
    QUAD_2X2,
    SINGLE_FULL,
}

/** One quadrant inside a 2×2 quad-mosaic frame. */
enum class CameraQuadrant(
    val index: Int,
    val col: Int,
    val row: Int,
) {
    TOP_LEFT(0, 0, 0),
    TOP_RIGHT(1, 1, 0),
    BOTTOM_LEFT(2, 0, 1),
    BOTTOM_RIGHT(3, 1, 1);

    companion object {
        fun fromIndex(index: Int): CameraQuadrant = when (index) {
            0 -> TOP_LEFT
            1 -> TOP_RIGHT
            2 -> BOTTOM_LEFT
            3 -> BOTTOM_RIGHT
            else -> TOP_LEFT
        }
    }
}

/** Visual presentation mode for the center car ADAS viewport (1-tap toggle). */
enum class AdasViewMode {
    /** Live 30 fps front-camera hardware preview with AR lane & bounding-box HUD overlay. */
    AR,

    /** Top-down speed-adaptive vehicle & lane simulation with the VF3 model. */
    SIMULATION,
}
