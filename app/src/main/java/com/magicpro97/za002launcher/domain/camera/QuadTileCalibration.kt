package com.magicpro97.za002launcher.domain.camera

/**
 * Layer-2 framing calibration strictly for 4-cam layouts (Home 4-Cam, Fullscreen 4-Cam,
 * Mini-quad, and Settings 4-Cam preview). Applied exclusively to the bitmap content INSIDE a
 * fixed region — never scales/rotates region bounds or badge chrome, and never carries 90°
 * rotation or mirror flags (those live exclusively in [CameraMap]).
 */
data class QuadTileCalibration(
    val scale: Float = 1f,
    val rotDeg: Float = 0f,     // fine-tune tilt ±30°
    val dx: Float = 0f,
    val dy: Float = 0f,
) {
    companion object {
        val IDENTITY = QuadTileCalibration()
        internal val slots = CameraViewAngle.entries.filter { it != CameraViewAngle.ALL_4 }
        internal val defaults = slots.associateWith { IDENTITY }
    }
}

internal enum class QuadTileField(val suffix: String, val range: ClosedFloatingPointRange<Float>) {
    SCALE("scale", 1.0f..2.5f),
    ROTATION("rot", -30f..30f),
    X("dx", -0.25f..0.25f),
    Y("dy", -0.25f..0.25f);

    fun get(tile: QuadTileCalibration): Float = when (this) {
        SCALE -> tile.scale
        ROTATION -> tile.rotDeg
        X -> tile.dx
        Y -> tile.dy
    }

    fun clamp(value: Float): Float =
        if (value.isNaN()) get(QuadTileCalibration.IDENTITY) else value.coerceIn(range)
}
