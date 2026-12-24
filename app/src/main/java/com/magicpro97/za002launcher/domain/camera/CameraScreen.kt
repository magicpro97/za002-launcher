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

/** Which camera surface is up, and whether the car or the driver opened it. */
internal data class CameraScreen(
    val side: SideCamOverlay = SideCamOverlay.NONE,
    val full360: Boolean = false,
    val angle: CameraViewAngle = CameraViewAngle.FRONT,
    /** True when the full screen was opened by a vehicle signal (hazard / reverse). */
    val auto: Boolean = false,
) {
    /** A driver's choice outranks the side views and is not closed when a signal ends. */
    fun openedByDriver(angle: CameraViewAngle) = CameraScreen(full360 = true, angle = angle)

    fun closed() = copy(full360 = false, auto = false)

    /**
     * What a vehicle signal asks of the full screen: [requested] opens it over anything but the same automatic
     * view, and no request closes only what a signal opened. Null when the screen stays as it is.
     */
    fun follow(requested: CameraViewAngle?): CameraScreen? = when {
        requested != null && (!full360 || !auto || angle != requested) -> CameraScreen(full360 = true, angle = requested, auto = true)
        requested == null && auto && full360 -> closed()
        else -> null
    }
}
