package com.magicpro97.za002launcher.domain.camera

/** Active side-camera overlay driven by the vehicle's left/right turn signals. */
enum class SideCamOverlay {
    NONE,
    LEFT,
    RIGHT;

    fun toCameraViewAngleOrNull(): CameraViewAngle? = when (this) {
        LEFT -> CameraViewAngle.LEFT
        RIGHT -> CameraViewAngle.RIGHT
        NONE -> null
    }
}
