package com.magicpro97.za002launcher.detect

// ponytail: 4-DOF affine per tile + 90° snap rotation + H/V flip;
//           upgrade to full homography only if sliders cannot reach a matching seam.
data class QuadTileCalibration(
    val scale: Float = 1f,
    val rotDeg: Float = 0f,     // fine-tune ±30°, stacks on top of baseRotDeg
    val dx: Float = 0f,
    val dy: Float = 0f,
    val baseRotDeg: Int = 0,    // 90° snap rotation: 0 / 90 / 180 / 270
    val flipX: Boolean = false, // horizontal mirror (left ↔ right)
    val flipY: Boolean = false, // vertical mirror   (top  ↔ bottom)
) {
    companion object {
        val IDENTITY = QuadTileCalibration()
        internal val slots = CameraViewAngle.entries.filter { it != CameraViewAngle.ALL_4 }
        internal val defaults = slots.associateWith { IDENTITY }
    }
}

internal enum class QuadTileField(val suffix: String, val range: ClosedFloatingPointRange<Float>) {
    SCALE("scale", 0.5f..2f),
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

internal data class CalibratedQuadTile(
    val angle: CameraViewAngle?,
    val rect: RegionRect,
    val warp: QuadTileCalibration,
)

// Front, left, car, right, rear in layout order; camera paint order is back to front.
internal val quadPaintOrder = listOf(4, 1, 3, 0, 2)

internal fun calibratedQuadLayout(
    width: Float,
    height: Float,
    calibrations: Map<CameraViewAngle, QuadTileCalibration>,
): List<CalibratedQuadTile> = with(computeCarCenteredQuadRegions(width, height, gap = 0f)) {
    fun tile(angle: CameraViewAngle?, rect: RegionRect) =
        CalibratedQuadTile(angle, rect, calibrations[angle] ?: QuadTileCalibration.IDENTITY)
    listOf(
        tile(CameraViewAngle.FRONT, front),
        tile(CameraViewAngle.LEFT, left),
        tile(null, centerCar),
        tile(CameraViewAngle.RIGHT, right),
        tile(CameraViewAngle.REAR, rear),
    )
}

internal fun QuadTileCalibration.adjust(panX: Float, panY: Float, zoom: Float, rotation: Float) =
    QuadTileCalibration(
        scale = QuadTileField.SCALE.clamp(scale * zoom),
        rotDeg = QuadTileField.ROTATION.clamp(rotDeg + rotation),
        dx = QuadTileField.X.clamp(dx + panX),
        dy = QuadTileField.Y.clamp(dy + panY),
        baseRotDeg = baseRotDeg,
        flipX = flipX,
        flipY = flipY,
    )

/** Returns a copy with [baseRotDeg] rotated by [deltaDeg] (must be a multiple of 90). */
internal fun QuadTileCalibration.withBaseRotStep(deltaDeg: Int): QuadTileCalibration =
    copy(baseRotDeg = ((baseRotDeg + deltaDeg) % 360 + 360) % 360)

/** Returns a copy with [flipX] toggled. */
internal fun QuadTileCalibration.withFlipXToggled(): QuadTileCalibration = copy(flipX = !flipX)

/** Returns a copy with [flipY] toggled. */
internal fun QuadTileCalibration.withFlipYToggled(): QuadTileCalibration = copy(flipY = !flipY)
