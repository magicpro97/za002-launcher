package com.magicpro97.za002launcher.detect

import androidx.compose.runtime.Immutable
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi

/**
 * Layer-2 framing calibration strictly for 4-cam layouts (Home 4-Cam, Fullscreen 4-Cam,
 * Mini-quad, and Settings 4-Cam preview). Applied exclusively to the bitmap content INSIDE a
 * fixed region — never scales/rotates region bounds or badge chrome, and never carries 90°
 * rotation or mirror flags (those live exclusively in [CameraMap]).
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

/** Rear-biased focus fraction (~68% toward the rear of the VF3) verified on `17-08-05_004.png`. */
internal const val SIDE_CAM_REAR_FOCUS_PORTRAIT_V = 0.68f
internal const val SIDE_CAM_LEFT_REAR_FOCUS_LANDSCAPE_U = 0.34f
internal const val SIDE_CAM_RIGHT_REAR_FOCUS_LANDSCAPE_U = 0.66f

/**
 * Returns the canonical normalized source focus `(focusU, focusV) ∈ [0..1]²` for [angle] given
 * the post-[CameraMap] bitmap dimensions `(bmpW × bmpH)`.
 *
 * Verified directly on real VinFast VF3 4-camera frame `17-08-05_004.png`:
 * - When `LEFT` / `RIGHT` is **portrait** (`bmpH > bmpW`, top = front of car, bottom = rear of car),
 *   shifting `focusV = 0.68` prioritizes `~68%` rear-side coverage (black SUV / rear lane / light
 *   pole) and trims redundant front-fender overlap along the top `FRONT` seam.
 * - When `LEFT` / `RIGHT` is **landscape** (`bmpW >= bmpH`, upright `0°` sky-up space):
 *   - On `LEFT`, `u = 0` points toward the REAR (black SUV) and `u = 1` toward FRONT (scooters) -> `focusU = 0.34`.
 *   - On `RIGHT`, `u = 0` points toward FRONT (palm tree) and `u = 1` toward REAR (light pole) -> `focusU = 0.66`.
 * - Shared by the GLES preview and HUD projection.
 */
internal fun defaultQuadSourceFocus(
    angle: CameraViewAngle,
    bmpW: Float,
    bmpH: Float,
): Pair<Float, Float> {
    val portrait = bmpH > bmpW
    return when (angle) {
        CameraViewAngle.LEFT -> if (portrait) {
            0.50f to SIDE_CAM_REAR_FOCUS_PORTRAIT_V
        } else {
            SIDE_CAM_LEFT_REAR_FOCUS_LANDSCAPE_U to 0.50f
        }
        CameraViewAngle.RIGHT -> if (portrait) {
            0.50f to SIDE_CAM_REAR_FOCUS_PORTRAIT_V
        } else {
            SIDE_CAM_RIGHT_REAR_FOCUS_LANDSCAPE_U to 0.50f
        }
        CameraViewAngle.FRONT, CameraViewAngle.REAR -> 0.50f to 0.52f
        CameraViewAngle.ALL_4 -> 0.50f to 0.50f
    }
}

/**
 * Pure JVM specification of how a canonical camera bitmap (`bmpW × bmpH`) is drawn INSIDE a
 * region (`cellW × cellH`) under [QuadTileInset] + rear-biased focus + [QuadTileCalibration].
 * Shared 1:1 by Android Canvas (`FullScreen360OverlayView`) and Compose (`CarCenteredQuadViewport`).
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
    val pivotX: Float = cellW * 0.5f,
    val pivotY: Float = cellH * 0.5f,
) {
    /**
     * Maps a normalized point `(u, v) ∈ [0..1]²` inside the inset-trimmed source image
     * to region-local coordinates (before clipping to the region polygon / feather mask).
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
 * Computes the exact 2D affine framing placing a camera bitmap (`bmpW × bmpH`) inside a region's
 * draw rect (`cellW × cellH`) with edge inset trim, rear-biased source focus `(sourceFocusU,
 * sourceFocusV)` aligned to visible anchor `(anchorX, anchorY)`, strict edge clamping (zero black
 * borders across the entire feather band at every `scale ∈ [1.0..2.5]`), fine tilt (`±30°`), and
 * user pan (`±25%`).
 */
internal fun computeQuadTileImageTransform(
    bmpW: Float,
    bmpH: Float,
    cellW: Float,
    cellH: Float,
    angle: CameraViewAngle,
    inset: QuadTileInset,
    warp: QuadTileCalibration,
    anchorX: Float = cellW * 0.5f,
    anchorY: Float = cellH * 0.5f,
    sourceFocusU: Float? = null,
    sourceFocusV: Float? = null,
): TileImageTransform {
    val safeCellW = cellW.coerceAtLeast(1f)
    val safeCellH = cellH.coerceAtLeast(1f)
    val safeAnchorX = anchorX.coerceIn(0f, safeCellW)
    val safeAnchorY = anchorY.coerceIn(0f, safeCellH)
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
            pivotX = safeAnchorX,
            pivotY = safeAnchorY,
        )
    }
    val bmpWi = bmpW.roundToInt().coerceAtLeast(1)
    val bmpHi = bmpH.roundToInt().coerceAtLeast(1)
    val roi = inset.crop(NormalizedRoi.FULL)
    val srcLeft = (roi.left * bmpW).roundToInt().coerceIn(0, bmpWi - 1)
    val srcTop = (roi.top * bmpH).roundToInt().coerceIn(0, bmpHi - 1)
    val srcWidth = ((roi.right * bmpW).roundToInt() - srcLeft).coerceIn(1, bmpWi - srcLeft)
    val srcHeight = ((roi.bottom * bmpH).roundToInt() - srcTop).coerceIn(1, bmpHi - srcTop)

    val (defaultU, defaultV) = defaultQuadSourceFocus(angle, srcWidth.toFloat(), srcHeight.toFloat())
    val focusU = (sourceFocusU ?: defaultU).coerceIn(0f, 1f)
    val focusV = (sourceFocusV ?: defaultV).coerceIn(0f, 1f)

    // Cover-scale guarantees renderedW >= safeCellW and renderedH >= safeCellH (zero black gaps).
    val baseScale = maxOf(safeCellW / srcWidth.toFloat(), safeCellH / srcHeight.toFloat())
    val renderedW = srcWidth * baseScale
    val renderedH = srcHeight * baseScale
    val baseDstLeft = (safeAnchorX - renderedW * focusU).coerceIn((safeCellW - renderedW).coerceAtMost(0f), 0f)
    val baseDstTop = (safeAnchorY - renderedH * focusV).coerceIn((safeCellH - renderedH).coerceAtMost(0f), 0f)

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
        pivotX = safeAnchorX,
        pivotY = safeAnchorY,
    )
}

internal fun QuadTileCalibration.adjust(panX: Float, panY: Float, zoom: Float, rotation: Float) =
    QuadTileCalibration(
        scale = QuadTileField.SCALE.clamp(scale * zoom),
        rotDeg = QuadTileField.ROTATION.clamp(rotDeg + rotation),
        dx = QuadTileField.X.clamp(dx + panX),
        dy = QuadTileField.Y.clamp(dy + panY),
    )
