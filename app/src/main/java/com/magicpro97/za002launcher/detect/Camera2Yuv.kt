package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMapping
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.normalizeQuadRotation
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal fun turnCameraCrop(config: QuadCameraConfig, side: SurroundSide, trial: TurnCameraTrial? = null): CameraMapping {
    // DVR layout does not choose pixels. A trial previews a draft of the same map.
    val map = trial?.cameraMap ?: config.cameraMap
    return map.mappingFor(config.feedMode, side.toCameraViewAngle())
}

/** Shared by the turn overlay and its parked preview; both use the same map. */
internal fun renderTurnCameraYuv(
    crop: CameraMapping, y: ByteBuffer, u: ByteBuffer, v: ByteBuffer,
    yRowStride: Int, yPixelStride: Int, uvRowStride: Int, uvPixelStride: Int,
    srcW: Int, srcH: Int, dstW: Int, dstH: Int, argb: IntArray,
) {
    yuv420ToRgbAndLuma(
        yBuf = y, uBuf = u, vBuf = v,
        yRowStride = yRowStride, yPixelStride = yPixelStride,
        uvRowStride = uvRowStride, uvPixelStride = uvPixelStride,
        srcW = srcW, srcH = srcH,
        dstW = dstW, dstH = dstH,
        outArgb = argb, outLuma = null,
        mapping = crop,
    )
}

/** Target analysis frame dimensions for direct Camera2 ADAS (16:9 low-bandwidth road view). */
internal const val CAMERA_DETECT_W = 320
internal const val CAMERA_DETECT_H = 180

/** Safety cap for QUAD_2X2 capture size to avoid overheating on 8-hour/day head-unit operation. */
internal const val QUAD_CAPTURE_CAP_W = 1280
internal const val QUAD_CAPTURE_CAP_H = 720

/** Safety cap for SINGLE_FULL capture size. */
internal const val SINGLE_CAPTURE_CAP_W = 1920
internal const val SINGLE_CAPTURE_CAP_H = 1080

/** Aspect-ratio-preserving thermal cap (longest edge in px) for preview extraction buffers. */
internal const val QUAD_PREVIEW_HOME_MAX_DIM = 384
internal const val QUAD_PREVIEW_FULL360_MAX_DIM = 512
internal const val QUAD_PREVIEW_MAX_DIM = QUAD_PREVIEW_HOME_MAX_DIM
internal const val SIDE_CAM_MAX_DIM = 360
internal const val FULL_360_MAIN_MAX_DIM = 480
internal const val QUAD_PREVIEW_INTERVAL_MS = 100L

/**
 * Selects the optimal per-quadrant preview target longest edge (`384 px` for Home 4-Cam / Mini-Quad /
 * Settings Preview, `512 px` for Fullscreen 360 `ALL_4`), capped to the native quadrant resolution so
 * low-resolution HAL streams are never wastefully upscaled.
 */
internal fun quadPreviewTargetMaxDim(
    srcBufW: Int,
    srcBufH: Int,
    fullScreen360Open: Boolean,
    fullScreen360Angle: CameraViewAngle = CameraViewAngle.ALL_4,
): Int {
    val nativeQuadMax = maxOf(srcBufW / 2, srcBufH / 2).coerceAtLeast(2)
    val desired = if (fullScreen360Open && fullScreen360Angle == CameraViewAngle.ALL_4) {
        QUAD_PREVIEW_FULL360_MAX_DIM
    } else {
        QUAD_PREVIEW_HOME_MAX_DIM
    }
    return minOf(desired, nativeQuadMax)
}

/**
 * Computes aspect-ratio-preserving destination dimensions for YUV extraction after [mapping]
 * rotation, bounded so the longer edge is at most [targetMaxDim] and never upscaled above the
 * native quadrant size (even dimensions, >= 2).
 */
internal fun computePreviewBufferSize(
    srcBufW: Int,
    srcBufH: Int,
    mapping: CameraMapping,
    targetMaxDim: Int,
): Pair<Int, Int> {
    if (srcBufW <= 0 || srcBufH <= 0 || targetMaxDim <= 0) {
        val fallback = (targetMaxDim and 1.inv()).coerceAtLeast(2)
        return fallback to fallback
    }
    val quadW = (srcBufW * mapping.roi.width).coerceAtLeast(1f)
    val quadH = (srcBufH * mapping.roi.height).coerceAtLeast(1f)
    val swapped = mapping.rotation == 90 || mapping.rotation == 270
    val effW = if (swapped) quadH else quadW
    val effH = if (swapped) quadW else quadH
    val scale = minOf(1f, targetMaxDim.toFloat() / maxOf(effW, effH))
    val w = ((effW * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
    val h = ((effH * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
    return w to h
}

/** Matches `CameraDevice.StateCallback.ERROR_*` constants for pure JVM unit testing. */
internal const val CAMERA_DEV_ERROR_IN_USE = 1
internal const val CAMERA_DEV_ERROR_MAX_CAMERAS_IN_USE = 2
internal const val CAMERA_DEV_ERROR_DISABLED = 3
internal const val CAMERA_DEV_ERROR_DEVICE = 4
internal const val CAMERA_DEV_ERROR_SERVICE = 5

/** Matches `CameraAccessException.*` reason constants for pure JVM unit testing. */
internal const val CAMERA_ACCESS_DISABLED = 1
internal const val CAMERA_ACCESS_DISCONNECTED = 2
internal const val CAMERA_ACCESS_ERROR = 3
internal const val CAMERA_ACCESS_IN_USE = 4
internal const val CAMERA_ACCESS_MAX_IN_USE = 5

/** One step in the Camera2 surface + resolution fallback negotiation chain. */
internal data class CameraSessionAttempt(
    val width: Int,
    val height: Int,
    val dualSurface: Boolean,
)

/**
 * Strict reverse-gear predicate: returns `true` ONLY when CAN explicitly reports `"R"`.
 * Unknown, null, blank, `"?"`, `"-1"`, `"P"`, `"N"`, `"D"` NEVER trigger a reverse-camera yield.
 */
internal fun isReverseGear(gear: String?): Boolean =
    gear?.trim()?.equals("R", ignoreCase = true) == true

/**
 * Maps a `CameraDevice.StateCallback.onError(errorCode)` code to the exact [AdasSource] state:
 * ONLY `ERROR_CAMERA_IN_USE` (1) and `ERROR_MAX_CAMERAS_IN_USE` (2) represent yielding to Cam 360;
 * every other HAL/device/service error maps to [AdasSource.CAMERA_ERROR].
 */
internal fun classifyCameraDeviceError(errorCode: Int): Pair<AdasSource, String> = when (errorCode) {
    CAMERA_DEV_ERROR_IN_USE -> AdasSource.CAMERA_YIELDED to "in-use(1)"
    CAMERA_DEV_ERROR_MAX_CAMERAS_IN_USE -> AdasSource.CAMERA_YIELDED to "max-in-use(2)"
    CAMERA_DEV_ERROR_DISABLED -> AdasSource.CAMERA_ERROR to "disabled(3)"
    CAMERA_DEV_ERROR_DEVICE -> AdasSource.CAMERA_ERROR to "device(4)"
    CAMERA_DEV_ERROR_SERVICE -> AdasSource.CAMERA_ERROR to "service(5)"
    else -> AdasSource.CAMERA_ERROR to "err($errorCode)"
}

/**
 * Maps a `CameraAccessException.reason` code to the exact [AdasSource] state:
 * ONLY `CAMERA_IN_USE` (4) and `MAX_CAMERAS_IN_USE` (5) represent yielding to Cam 360.
 */
internal fun classifyCameraAccessError(reasonCode: Int): Pair<AdasSource, String> = when (reasonCode) {
    CAMERA_ACCESS_IN_USE -> AdasSource.CAMERA_YIELDED to "access-in-use(4)"
    CAMERA_ACCESS_MAX_IN_USE -> AdasSource.CAMERA_YIELDED to "access-max-in-use(5)"
    CAMERA_ACCESS_DISABLED -> AdasSource.CAMERA_ERROR to "disabled(1)"
    CAMERA_ACCESS_DISCONNECTED -> AdasSource.CAMERA_ERROR to "disconnected(2)"
    CAMERA_ACCESS_ERROR -> AdasSource.CAMERA_ERROR to "hal-err(3)"
    else -> AdasSource.CAMERA_ERROR to "access($reasonCode)"
}

/** Minimal descriptor for one Camera2 device so selection logic is unit-testable on JVM. */
internal data class CameraCandidate(
    val id: String,
    val facing: Int,
)

/** Matches `CameraCharacteristics.LENS_FACING_*` without depending on Android stubs in JVM tests. */
internal const val FACING_FRONT = 0
internal const val FACING_BACK = 1
internal const val FACING_EXTERNAL = 2

/**
 * Picks the best front-road camera on an automotive head unit:
 * prefers `BACK` or `EXTERNAL` (AHD/USB front road cam, id `"0"` first), then any available ID.
 */
internal fun selectAdasCameraId(candidates: List<CameraCandidate>): String? {
    if (candidates.isEmpty()) return null
    val road = candidates.filter { it.facing == FACING_BACK || it.facing == FACING_EXTERNAL }
    return road.firstOrNull { it.id == "0" }?.id
        ?: road.firstOrNull()?.id
        ?: candidates.first().id
}

/**
 * Picks the smallest supported `YUV_420_888` size at least [minW]×[minH] to minimize memory
 * bandwidth and thermal load over 8–10 h/day head-unit operation.
 */
internal fun pickCameraCaptureSize(
    sizes: List<Pair<Int, Int>>,
    minW: Int = CAMERA_DETECT_W,
    minH: Int = CAMERA_DETECT_H,
): Pair<Int, Int>? {
    if (sizes.isEmpty()) return null
    val adequate = sizes.filter { (w, h) -> w >= minW && h >= minH }
    if (adequate.isNotEmpty()) {
        return adequate.minByOrNull { (w, h) -> w.toLong() * h.toLong() }
    }
    return sizes.maxByOrNull { (w, h) -> w.toLong() * h.toLong() }
}

/**
 * Mode-aware capture size selector:
 * - In [CameraFeedMode.QUAD_2X2], picks the smallest HAL size where a single quadrant is at least
 *   [CAMERA_DETECT_W]×[CAMERA_DETECT_H] (`>= 640×360` total, e.g. `640×360` or `1280×720`) to
 *   avoid decoding full `2560×1440` frames on the CPU when a smaller adequate size exists.
 * - In [CameraFeedMode.SINGLE_FULL], requires `>= 320×180`.
 */
internal fun pickCameraCaptureSizeForMode(
    sizes: List<Pair<Int, Int>>,
    feedMode: CameraFeedMode,
): Pair<Int, Int>? {
    val scale = if (feedMode == CameraFeedMode.QUAD_2X2) 2 else 1
    return pickCameraCaptureSize(
        sizes = sizes,
        minW = CAMERA_DETECT_W * scale,
        minH = CAMERA_DETECT_H * scale,
    )
}

/**
 * Display-pixel–aware capture size selector: targets the actual rendered tile size on screen so
 * the frame does not need to be magnified more than 1× at the display, subject to thermal caps.
 *
 * When [displayW]/[displayH] are zero (default) falls back to the ADAS-threshold variant.
 *
 * Returns the tile dimensions used for the [minTileW]×[minTileH] calculation as a convenience
 * for log lines (second element of the returned pair is `Pair<Int,Int>?` = chosen size).
 * Callers that only need the size use the top-level [pickCameraCaptureSizeForMode] overload.
 */
internal fun pickCameraCaptureSizeForDisplayMode(
    sizes: List<Pair<Int, Int>>,
    feedMode: CameraFeedMode,
    displayW: Int,
    displayH: Int,
): Triple<Pair<Int, Int>?, Int, Int> {
    if (displayW <= 0 || displayH <= 0) {
        val chosen = pickCameraCaptureSizeForMode(sizes, feedMode)
        return Triple(chosen, CAMERA_DETECT_W, CAMERA_DETECT_H)
    }
    val (minW, minH, tileW, tileH) = when (feedMode) {
        CameraFeedMode.QUAD_2X2 -> {
            // One tile covers half the frame in each direction; to avoid magnification
            // the frame must be (tileDisplayW × 2) × (tileDisplayH × 2). Use the 2-piece front
            // strip (full display width × QUAD_TWO_PIECE_FRONT_SPLIT_FRAC height) as the worst case.
            val frontBounds = quadTwoPieceLayout(displayW.toFloat(), displayH.toFloat()).front.bounds
            val tW = frontBounds.width.toInt().coerceAtLeast(1)
            val tH = frontBounds.height.toInt().coerceAtLeast(1)
            val minW = (tW * 2).coerceAtMost(QUAD_CAPTURE_CAP_W)
            val minH = (tH * 2).coerceAtMost(QUAD_CAPTURE_CAP_H)
            intArrayOf(minW, minH, tW, tH)
        }
        CameraFeedMode.SINGLE_FULL -> {
            val minW = displayW.coerceAtMost(SINGLE_CAPTURE_CAP_W)
            val minH = displayH.coerceAtMost(SINGLE_CAPTURE_CAP_H)
            intArrayOf(minW, minH, displayW, displayH)
        }
    }
    val chosen = pickCameraCaptureSize(sizes, minW, minH)
    return Triple(chosen, tileW, tileH)
}

/**
 * Builds an ordered list of HAL capture sizes to try when a strict Spreadtrum/UIS8581A Camera2 HAL
 * rejects the preferred size:
 * 1. Preferred size from [pickCameraCaptureSizeForMode] first,
 * 2. Smaller valid HAL sizes (descending area, e.g. stepping down from `1280×720` → `640×480` → `320×240`/`320×180`),
 * 3. Any larger valid HAL sizes (ascending area) in case the HAL only supports native mosaic resolution (e.g. `1280×720`/`2560×1440`).
 */
internal fun buildCameraCaptureSizeFallbackOrder(
    sizes: List<Pair<Int, Int>>,
    feedMode: CameraFeedMode,
    displayW: Int = 0,
    displayH: Int = 0,
): List<Pair<Int, Int>> {
    val valid = sizes.filter { (w, h) -> w > 0 && h > 0 }.distinct()
    if (valid.isEmpty()) {
        return if (feedMode == CameraFeedMode.QUAD_2X2) {
            listOf((CAMERA_DETECT_W * 2) to (CAMERA_DETECT_H * 2), CAMERA_DETECT_W to CAMERA_DETECT_H)
        } else {
            listOf(CAMERA_DETECT_W to CAMERA_DETECT_H)
        }
    }
    val preferred = (if (displayW > 0 && displayH > 0)
        pickCameraCaptureSizeForDisplayMode(valid, feedMode, displayW, displayH).first
    else
        pickCameraCaptureSizeForMode(valid, feedMode)) ?: valid.first()
    val preferredArea = preferred.first.toLong() * preferred.second.toLong()
    val smaller = valid
        .filter { it != preferred && it.first.toLong() * it.second.toLong() <= preferredArea }
        .sortedByDescending { (w, h) -> w.toLong() * h.toLong() }
    val larger = valid
        .filter { it != preferred && it.first.toLong() * it.second.toLong() > preferredArea }
        .sortedBy { (w, h) -> w.toLong() * h.toLong() }
    return buildList(valid.size) {
        add(preferred)
        addAll(smaller)
        addAll(larger)
    }
}

/**
 * Builds the full Camera2 session negotiation plan:
 * 1. When [hasPreviewSurface] is true, tries dual-surface (`TextureView` + `YUV ImageReader`) from
 *    preferred size down through smaller (and then larger) HAL-reported sizes.
 * 2. Always appends single-surface (`YUV ImageReader`-only) across the same ordered sizes so a HAL
 *    that refuses dual-surface preview still streams cropped fallback video + ADAS without reporting
 *    a false "Yielded to Cam 360" state.
 */
internal fun buildCameraNegotiationPlan(
    sizes: List<Pair<Int, Int>>,
    feedMode: CameraFeedMode,
    hasPreviewSurface: Boolean,
    displayW: Int = 0,
    displayH: Int = 0,
): List<CameraSessionAttempt> {
    val orderedSizes = buildCameraCaptureSizeFallbackOrder(sizes, feedMode, displayW, displayH)
    return buildList(orderedSizes.size * if (hasPreviewSurface) 2 else 1) {
        if (hasPreviewSurface) {
            for ((w, h) in orderedSizes) {
                add(CameraSessionAttempt(width = w, height = h, dualSurface = true))
            }
        }
        for ((w, h) in orderedSizes) {
            add(CameraSessionAttempt(width = w, height = h, dualSurface = false))
        }
    }
}

/** Convenience overload taking a unified [CameraMapping] (ROI + rotation + H/V flips). */
internal fun yuv420ToRgbAndLuma(
    yBuf: ByteBuffer,
    uBuf: ByteBuffer,
    vBuf: ByteBuffer,
    yRowStride: Int,
    yPixelStride: Int,
    uvRowStride: Int,
    uvPixelStride: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    outArgb: IntArray,
    outLuma: IntArray? = null,
    mapping: CameraMapping,
) {
    yuv420ToRgbAndLuma(
        yBuf = yBuf,
        uBuf = uBuf,
        vBuf = vBuf,
        yRowStride = yRowStride,
        yPixelStride = yPixelStride,
        uvRowStride = uvRowStride,
        uvPixelStride = uvPixelStride,
        srcW = srcW,
        srcH = srcH,
        dstW = dstW,
        dstH = dstH,
        outArgb = outArgb,
        outLuma = outLuma,
        roiLeft = mapping.roi.left,
        roiTop = mapping.roi.top,
        roiRight = mapping.roi.right,
        roiBottom = mapping.roi.bottom,
        rotationDeg = mapping.rotation,
        flipX = mapping.flipX,
        flipY = mapping.flipY,
    )
}

/**
 * Single-pass, zero-allocation nearest-neighbor converter from `ImageFormat.YUV_420_888` planes
 * inside the normalized ROI `[roiLeft..roiRight] × [roiTop..roiBottom]` with clockwise rotation
 * [rotationDeg] (`0 / 90 / 180 / 270`) followed by post-rotation mirrors [flipX]/[flipY] into
 * pre-allocated [outArgb] and [outLuma].
 */
internal fun yuv420ToRgbAndLuma(
    yBuf: ByteBuffer,
    uBuf: ByteBuffer,
    vBuf: ByteBuffer,
    yRowStride: Int,
    yPixelStride: Int,
    uvRowStride: Int,
    uvPixelStride: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    outArgb: IntArray,
    outLuma: IntArray? = null,
    roiLeft: Float = 0f,
    roiTop: Float = 0f,
    roiRight: Float = 1f,
    roiBottom: Float = 1f,
    rotationDeg: Int = 0,
    flipX: Boolean = false,
    flipY: Boolean = false,
) {
    if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) return
    if (AdasNativeBridge.tryYuv420ToRgbAndLuma(
            yBuf = yBuf, uBuf = uBuf, vBuf = vBuf,
            yRowStride = yRowStride, yPixelStride = yPixelStride,
            uvRowStride = uvRowStride, uvPixelStride = uvPixelStride,
            srcW = srcW, srcH = srcH,
            dstW = dstW, dstH = dstH,
            outArgb = outArgb, outLuma = outLuma,
            roiLeft = roiLeft, roiTop = roiTop, roiRight = roiRight, roiBottom = roiBottom,
            rotationDeg = rotationDeg, flipX = flipX, flipY = flipY,
        )
    ) return
    yuv420ToRgbAndLumaKotlin(
        yBuf = yBuf, uBuf = uBuf, vBuf = vBuf,
        yRowStride = yRowStride, yPixelStride = yPixelStride,
        uvRowStride = uvRowStride, uvPixelStride = uvPixelStride,
        srcW = srcW, srcH = srcH,
        dstW = dstW, dstH = dstH,
        outArgb = outArgb, outLuma = outLuma,
        roiLeft = roiLeft, roiTop = roiTop, roiRight = roiRight, roiBottom = roiBottom,
        rotationDeg = rotationDeg, flipX = flipX, flipY = flipY,
    )
}

internal fun yuv420ToRgbAndLumaKotlin(
    yBuf: ByteBuffer,
    uBuf: ByteBuffer,
    vBuf: ByteBuffer,
    yRowStride: Int,
    yPixelStride: Int,
    uvRowStride: Int,
    uvPixelStride: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    outArgb: IntArray,
    outLuma: IntArray? = null,
    roiLeft: Float = 0f,
    roiTop: Float = 0f,
    roiRight: Float = 1f,
    roiBottom: Float = 1f,
    rotationDeg: Int = 0,
    flipX: Boolean = false,
    flipY: Boolean = false,
) {
    if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) return
    val rLeft = roiLeft.coerceIn(0f, 1f)
    val rTop = roiTop.coerceIn(0f, 1f)
    val rRight = roiRight.coerceIn(0f, 1f)
    val rBottom = roiBottom.coerceIn(0f, 1f)
    val cropX = (rLeft * srcW).toInt().coerceIn(0, srcW - 1)
    val cropY = (rTop * srcH).toInt().coerceIn(0, srcH - 1)
    val cropEndX = (rRight * srcW).toInt().coerceIn(cropX + 1, srcW)
    val cropEndY = (rBottom * srcH).toInt().coerceIn(cropY + 1, srcH)
    val maxSx = cropEndX - 1
    val maxSy = cropEndY - 1
    val cropW = cropEndX - cropX
    val cropH = cropEndY - cropY

    val yLimit = yBuf.limit()
    val uLimit = uBuf.limit()
    val vLimit = vBuf.limit()

    val rot = normalizeQuadRotation(rotationDeg)
    var dstIdx = 0
    when (rot) {
        90 -> {
            // 90° CW inverse sampling after post-rotation flip: su = vf, sv = 1 - uf
            for (dy in 0 until dstH) {
                val fy = if (flipY) dstH - 1 - dy else dy
                val sx = (cropX + fy * cropW / dstH).coerceIn(cropX, maxSx)
                val yColOff = sx * yPixelStride
                val uvColOff = (sx shr 1) * uvPixelStride
                for (dx in 0 until dstW) {
                    val fx = if (flipX) dstW - 1 - dx else dx
                    val sy = (cropY + (dstW - 1 - fx) * cropH / dstW).coerceIn(cropY, maxSy)
                    val yOff = sy * yRowStride + yColOff
                    val uvOff = (sy shr 1) * uvRowStride + uvColOff

                    val yVal = if (yOff in 0 until yLimit) (yBuf.get(yOff).toInt() and 0xFF) else 0
                    val uVal = (if (uvOff in 0 until uLimit) (uBuf.get(uvOff).toInt() and 0xFF) else 128) - 128
                    val vVal = (if (uvOff in 0 until vLimit) (vBuf.get(uvOff).toInt() and 0xFF) else 128) - 128

                    val r = (yVal + ((1436 * vVal) shr 10)).coerceIn(0, 255)
                    val g = (yVal - ((352 * uVal + 731 * vVal) shr 10)).coerceIn(0, 255)
                    val b = (yVal + ((1815 * uVal) shr 10)).coerceIn(0, 255)

                    outArgb[dstIdx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    if (outLuma != null) outLuma[dstIdx] = yVal
                    dstIdx++
                }
            }
        }
        180 -> {
            // 180° inverse sampling after post-rotation flip: su = 1 - uf, sv = 1 - vf
            for (dy in 0 until dstH) {
                val fy = if (flipY) dstH - 1 - dy else dy
                val sy = (cropY + (dstH - 1 - fy) * cropH / dstH).coerceIn(cropY, maxSy)
                val yRowOff = sy * yRowStride
                val uvRowOff = (sy shr 1) * uvRowStride
                for (dx in 0 until dstW) {
                    val fx = if (flipX) dstW - 1 - dx else dx
                    val sx = (cropX + (dstW - 1 - fx) * cropW / dstW).coerceIn(cropX, maxSx)
                    val yOff = yRowOff + sx * yPixelStride
                    val uvOff = uvRowOff + (sx shr 1) * uvPixelStride

                    val yVal = if (yOff in 0 until yLimit) (yBuf.get(yOff).toInt() and 0xFF) else 0
                    val uVal = (if (uvOff in 0 until uLimit) (uBuf.get(uvOff).toInt() and 0xFF) else 128) - 128
                    val vVal = (if (uvOff in 0 until vLimit) (vBuf.get(uvOff).toInt() and 0xFF) else 128) - 128

                    val r = (yVal + ((1436 * vVal) shr 10)).coerceIn(0, 255)
                    val g = (yVal - ((352 * uVal + 731 * vVal) shr 10)).coerceIn(0, 255)
                    val b = (yVal + ((1815 * uVal) shr 10)).coerceIn(0, 255)

                    outArgb[dstIdx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    if (outLuma != null) outLuma[dstIdx] = yVal
                    dstIdx++
                }
            }
        }
        270 -> {
            // 270° CW (90° CCW) inverse sampling after post-rotation flip: su = 1 - vf, sv = uf
            for (dy in 0 until dstH) {
                val fy = if (flipY) dstH - 1 - dy else dy
                val sx = (cropX + (dstH - 1 - fy) * cropW / dstH).coerceIn(cropX, maxSx)
                val yColOff = sx * yPixelStride
                val uvColOff = (sx shr 1) * uvPixelStride
                for (dx in 0 until dstW) {
                    val fx = if (flipX) dstW - 1 - dx else dx
                    val sy = (cropY + fx * cropH / dstW).coerceIn(cropY, maxSy)
                    val yOff = sy * yRowStride + yColOff
                    val uvOff = (sy shr 1) * uvRowStride + uvColOff

                    val yVal = if (yOff in 0 until yLimit) (yBuf.get(yOff).toInt() and 0xFF) else 0
                    val uVal = (if (uvOff in 0 until uLimit) (uBuf.get(uvOff).toInt() and 0xFF) else 128) - 128
                    val vVal = (if (uvOff in 0 until vLimit) (vBuf.get(uvOff).toInt() and 0xFF) else 128) - 128

                    val r = (yVal + ((1436 * vVal) shr 10)).coerceIn(0, 255)
                    val g = (yVal - ((352 * uVal + 731 * vVal) shr 10)).coerceIn(0, 255)
                    val b = (yVal + ((1815 * uVal) shr 10)).coerceIn(0, 255)

                    outArgb[dstIdx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    if (outLuma != null) outLuma[dstIdx] = yVal
                    dstIdx++
                }
            }
        }
        else -> {
            // 0°: su = uf, sv = vf
            for (dy in 0 until dstH) {
                val fy = if (flipY) dstH - 1 - dy else dy
                val sy = (cropY + fy * cropH / dstH).coerceIn(cropY, maxSy)
                val yRowOff = sy * yRowStride
                val uvRowOff = (sy shr 1) * uvRowStride
                for (dx in 0 until dstW) {
                    val fx = if (flipX) dstW - 1 - dx else dx
                    val sx = (cropX + fx * cropW / dstW).coerceIn(cropX, maxSx)
                    val yOff = yRowOff + sx * yPixelStride
                    val uvOff = uvRowOff + (sx shr 1) * uvPixelStride

                    val yVal = if (yOff in 0 until yLimit) (yBuf.get(yOff).toInt() and 0xFF) else 0
                    val uVal = (if (uvOff in 0 until uLimit) (uBuf.get(uvOff).toInt() and 0xFF) else 128) - 128
                    val vVal = (if (uvOff in 0 until vLimit) (vBuf.get(uvOff).toInt() and 0xFF) else 128) - 128

                    // Integer BT.601 YUV -> RGB
                    val r = (yVal + ((1436 * vVal) shr 10)).coerceIn(0, 255)
                    val g = (yVal - ((352 * uVal + 731 * vVal) shr 10)).coerceIn(0, 255)
                    val b = (yVal + ((1815 * uVal) shr 10)).coerceIn(0, 255)

                    outArgb[dstIdx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    if (outLuma != null) outLuma[dstIdx] = yVal
                    dstIdx++
                }
            }
        }
    }
}

/**
 * Center-crop projection from source image dimensions ([srcW]×[srcH]) into destination viewport
 * ([dstW]×[dstH]). Shared by both the AR [android.view.TextureView] matrix and the AR HUD overlay
 * Canvas so bounding boxes and lane lines sit pixel-aligned on top of the live road video.
 */
internal data class ViewportTransform(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
) {
    fun mapX(x: Float): Float = x * scale + offsetX
    fun mapY(y: Float): Float = y * scale + offsetY
}

internal fun centerCropTransform(
    srcW: Float,
    srcH: Float,
    dstW: Float,
    dstH: Float,
): ViewportTransform = focusedCropTransform(srcW, srcH, dstW, dstH, focusU = 0.5f, focusV = 0.5f)

/**
 * Aspect-preserving cover crop placing normalized source focus `(focusU, focusV)` at viewport
 * center while clamping edges strictly to `[dst - rendered .. 0]` so zero black borders appear.
 * Used by `SideCamOverlayView` and `SideCamComposeFallback` to match the 4-Cam rear-side bias.
 */
internal fun focusedCropTransform(
    srcW: Float,
    srcH: Float,
    dstW: Float,
    dstH: Float,
    focusU: Float = 0.5f,
    focusV: Float = 0.5f,
): ViewportTransform {
    if (srcW <= 0f || srcH <= 0f || dstW <= 0f || dstH <= 0f) {
        return ViewportTransform(1f, 0f, 0f)
    }
    val scale = maxOf(dstW / srcW, dstH / srcH)
    val renderedW = srcW * scale
    val renderedH = srcH * scale
    val fu = focusU.coerceIn(0f, 1f)
    val fv = focusV.coerceIn(0f, 1f)
    val offsetX = (dstW * 0.5f - renderedW * fu).coerceIn((dstW - renderedW).coerceAtMost(0f), 0f)
    val offsetY = (dstH * 0.5f - renderedH * fv).coerceIn((dstH - renderedH).coerceAtMost(0f), 0f)
    return ViewportTransform(scale, offsetX, offsetY)
}
