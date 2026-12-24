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
