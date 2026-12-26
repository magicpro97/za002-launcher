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

/** After R the front camera stays this long, for the next move forward. */
internal const val AFTER_REVERSE_MS = 5_000L

/** A full screen the driver opened closes when nobody has touched it for this long. */
internal const val DRIVER_IDLE_MS = 15_000L

/** Which camera surface is up, and whether the car or the driver opened it. */
internal data class CameraScreen(
    val side: SideCamOverlay = SideCamOverlay.NONE,
    val full360: Boolean = false,
    val angle: CameraViewAngle = CameraViewAngle.FRONT,
    /** True when the full screen was opened by a vehicle signal (hazard / reverse). */
    val auto: Boolean = false,
    /** When the full screen closes by itself. Null while a signal keeps it open. */
    val closesAtMs: Long? = null,
    /** The signal view the driver closed; it stays closed until that signal ends. */
    val dismissed: CameraViewAngle? = null,
) {
    /** A driver's choice outranks the side views and is not closed when a signal ends. */
    fun openedByDriver(angle: CameraViewAngle, nowMs: Long) =
        CameraScreen(full360 = true, angle = angle, closesAtMs = nowMs + DRIVER_IDLE_MS)

    /** Touching a screen that would close by itself makes it the driver's. A signal's view stays the signal's. */
    fun touched(nowMs: Long) =
        if (full360 && closesAtMs != null) copy(auto = false, closesAtMs = nowMs + DRIVER_IDLE_MS) else this

    fun closed() = copy(full360 = false, auto = false, closesAtMs = null)

    fun closedByDriver() = closed().copy(dismissed = if (auto && closesAtMs == null) angle else dismissed)

    /** In R a closed screen only hides the picture: the detector and the beep go on. */
    val rearWatch get() = !full360 && dismissed == CameraViewAngle.REAR

    /** Asking for the 360 in R brings back the rear view the driver closed; any other request in R is ignored. */
    fun reopenedInReverse(): CameraScreen? =
        if (rearWatch) CameraScreen(full360 = true, angle = CameraViewAngle.REAR, auto = true) else null

    /** The front camera after R, as long as the driver has not touched it. It gives way to a turn signal. */
    val afterReverse get() = full360 && auto && closesAtMs != null

    /** A turn signal's [side] ends the front camera after R; it never closes what the driver chose. */
    fun showingSide(side: SideCamOverlay) =
        (if (side != SideCamOverlay.NONE && afterReverse) closed() else this).copy(side = side)

    /** The closed screen once its time is up, else null. */
    fun expired(nowMs: Long): CameraScreen? = if (closesAtMs != null && nowMs >= closesAtMs) closed() else null

    /**
     * What a vehicle signal asks of the full screen: [requested] opens it over anything but the same automatic
     * view. No request ends what a signal opened: reverse turns to the front camera for a moment, the rest
     * closes. Null when the screen stays as it is.
     */
    fun follow(requested: CameraViewAngle?, nowMs: Long): CameraScreen? = when {
        requested == null && dismissed != null -> copy(dismissed = null)
        requested != null && requested == dismissed -> null
        requested != null && (!full360 || !auto || angle != requested) ->
            CameraScreen(full360 = true, angle = requested, auto = true)
        requested == null && auto && full360 && closesAtMs == null ->
            if (angle == CameraViewAngle.REAR) {
                copy(angle = CameraViewAngle.FRONT, closesAtMs = nowMs + AFTER_REVERSE_MS)
            } else closed()
        else -> null
    }
}
