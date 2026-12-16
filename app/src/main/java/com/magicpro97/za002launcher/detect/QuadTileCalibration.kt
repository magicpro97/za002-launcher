package com.magicpro97.za002launcher.detect

import androidx.compose.runtime.Immutable
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Layer-2 framing calibration strictly for 4-cam layouts (Home 4-Cam, Fullscreen 4-Cam,
 * Mini-quad, and Settings 4-Cam preview). Applied exclusively to the bitmap content INSIDE a
 * hard-clipped fixed cell — never scales/rotates the cell bounds or badge chrome, and never
 * carries 90° rotation or mirror flags (those live exclusively in [CameraMap]).
 */
@Immutable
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

internal data class CalibratedQuadTile(
    val angle: CameraViewAngle?,
    val rect: RegionRect,
    val warp: QuadTileCalibration,
)

/**
 * Pure JVM specification of how a canonical upright camera bitmap (`bmpW × bmpH`) is drawn
 * INSIDE a fixed cell (`cellW × cellH`) under [QuadTileInset] + [QuadTileCalibration].
 * Shared 1:1 by both Android Canvas (`FullScreen360OverlayView`) and Compose (`QuadCameraTile`).
 * Callers MUST clip strictly to `[0..cellW, 0..cellH]` before drawing the bitmap.
 */
@Immutable
internal data class TileImageTransform(
    val cellW: Float,
    val cellH: Float,
    val srcLeft: Int,
    val srcTop: Int,
    val srcWidth: Int,
    val srcHeight: Int,
    val baseDstLeft: Float,
    val baseDstTop: Float,
    val baseDstRight: Float,
    val baseDstBottom: Float,
    val warpScale: Float,
    val rotDeg: Float,
    val translateX: Float,
    val translateY: Float,
) {
    val pivotX: Float get() = cellW * 0.5f
    val pivotY: Float get() = cellH * 0.5f

    /**
     * Maps a normalized point `(u, v) ∈ [0..1]²` inside the inset-trimmed source image
     * to cell-local coordinates (before hard-clipping to `[0..cellW, 0..cellH]`).
     */
    fun mapNormalizedSourcePoint(u: Float, v: Float): Pair<Float, Float> {
        val bx = baseDstLeft + u * (baseDstRight - baseDstLeft)
        val by = baseDstTop + v * (baseDstBottom - baseDstTop)
        val sx = (bx - pivotX) * warpScale
        val sy = (by - pivotY) * warpScale
        val rad = Math.toRadians(rotDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val rx = sx * c - sy * s + pivotX + translateX
        val ry = sx * s + sy * c + pivotY + translateY
        return rx to ry
    }
}

/**
 * Computes the exact 2D affine framing placing a canonical upright camera bitmap (`bmpW × bmpH`)
 * inside a fixed cell (`cellW × cellH`) with edge inset trim, car-edge anchor alignment,
 * content zoom (`scale ∈ [1.0..2.5]`), fine tilt (`±30°`), and content pan (`±25%`).
 */
internal fun computeQuadTileImageTransform(
    bmpW: Float,
    bmpH: Float,
    cellW: Float,
    cellH: Float,
    angle: CameraViewAngle,
    inset: QuadTileInset,
    warp: QuadTileCalibration,
): TileImageTransform {
    val safeCellW = cellW.coerceAtLeast(1f)
    val safeCellH = cellH.coerceAtLeast(1f)
    if (bmpW <= 0f || bmpH <= 0f) {
        return TileImageTransform(
            cellW = safeCellW,
            cellH = safeCellH,
            srcLeft = 0,
            srcTop = 0,
            srcWidth = 1,
            srcHeight = 1,
            baseDstLeft = 0f,
            baseDstTop = 0f,
            baseDstRight = safeCellW,
            baseDstBottom = safeCellH,
            warpScale = 1f,
            rotDeg = 0f,
            translateX = 0f,
            translateY = 0f,
        )
    }
    val bmpWi = bmpW.roundToInt().coerceAtLeast(1)
    val bmpHi = bmpH.roundToInt().coerceAtLeast(1)
    val roi = inset.crop(NormalizedRoi.FULL)
    val srcLeft = (roi.left * bmpW).roundToInt().coerceIn(0, bmpWi - 1)
    val srcTop = (roi.top * bmpH).roundToInt().coerceIn(0, bmpHi - 1)
    val srcWidth = ((roi.right * bmpW).roundToInt() - srcLeft).coerceIn(1, bmpWi - srcLeft)
    val srcHeight = ((roi.bottom * bmpH).roundToInt() - srcTop).coerceIn(1, bmpHi - srcTop)

    val baseScale = maxOf(safeCellW / srcWidth.toFloat(), safeCellH / srcHeight.toFloat())
    val renderedW = srcWidth * baseScale
    val renderedH = srcHeight * baseScale
    val baseDstLeft = when (angle) {
        CameraViewAngle.LEFT -> safeCellW - renderedW
        CameraViewAngle.RIGHT -> 0f
        else -> (safeCellW - renderedW) * 0.5f
    }
    val baseDstTop = when (angle) {
        CameraViewAngle.FRONT -> safeCellH - renderedH
        CameraViewAngle.REAR -> 0f
        else -> (safeCellH - renderedH) * 0.5f
    }

    val safeScale = QuadTileField.SCALE.clamp(warp.scale)
    val safeRot = QuadTileField.ROTATION.clamp(warp.rotDeg)
    val safeDx = QuadTileField.X.clamp(warp.dx)
    val safeDy = QuadTileField.Y.clamp(warp.dy)
    return TileImageTransform(
        cellW = safeCellW,
        cellH = safeCellH,
        srcLeft = srcLeft,
        srcTop = srcTop,
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        baseDstLeft = baseDstLeft,
        baseDstTop = baseDstTop,
        baseDstRight = baseDstLeft + renderedW,
        baseDstBottom = baseDstTop + renderedH,
        warpScale = safeScale,
        rotDeg = safeRot,
        translateX = safeDx * safeCellW,
        translateY = safeDy * safeCellH,
    )
}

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
    )
