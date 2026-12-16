package com.magicpro97.za002launcher.detect

import android.annotation.SuppressLint
import android.graphics.Matrix
import android.graphics.RectF
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.IntRect
import com.magicpro97.za002launcher.AppLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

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
 * Pure normalized Region of Interest `[left..right] × [top..bottom]` inside `[0..1] × [0..1]`.
 * Kept independent of `android.graphics.RectF` so JVM unit tests verify geometry without Android stubs.
 */
@Immutable
data class NormalizedRoi(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    /** Writes this ROI into an existing [RectF] without allocating. */
    fun writeTo(out: RectF): RectF {
        out.set(left, top, right, bottom)
        return out
    }

    companion object {
        val FULL = NormalizedRoi(0f, 0f, 1f, 1f)
        val QUAD_TOP_LEFT = NormalizedRoi(0f, 0f, 0.5f, 0.5f)
        val QUAD_TOP_RIGHT = NormalizedRoi(0.5f, 0f, 1f, 0.5f)
        val QUAD_BOTTOM_LEFT = NormalizedRoi(0f, 0.5f, 0.5f, 1f)
        val QUAD_BOTTOM_RIGHT = NormalizedRoi(0.5f, 0.5f, 1f, 1f)

        fun forQuadrant(q: CameraQuadrant): NormalizedRoi = when (q) {
            CameraQuadrant.TOP_LEFT -> QUAD_TOP_LEFT
            CameraQuadrant.TOP_RIGHT -> QUAD_TOP_RIGHT
            CameraQuadrant.BOTTOM_LEFT -> QUAD_BOTTOM_LEFT
            CameraQuadrant.BOTTOM_RIGHT -> QUAD_BOTTOM_RIGHT
        }
    }
}

/**
 * Maps normalized coordinates `[0..1] × [0..1]` inside the cropped ROI (or pixel coordinates inside
 * the cropped ADAS analysis frame) to pixel coordinates in the destination viewport.
 */
@Immutable
data class CropTransform(
    val scaleX: Float,
    val scaleY: Float,
    val offsetX: Float,
    val offsetY: Float,
) {
    fun mapNormX(u: Float): Float = offsetX + u * scaleX
    fun mapNormY(v: Float): Float = offsetY + v * scaleY

    fun mapFrameX(x: Float, frameW: Float): Float =
        if (frameW > 0f) mapNormX(x / frameW) else offsetX

    fun mapFrameY(y: Float, frameH: Float): Float =
        if (frameH > 0f) mapNormY(y / frameH) else offsetY
}

/**
 * Combined GPU `TextureView.setTransform(Matrix)` 2D affine parameters (supporting `0° / 90° / 180° / 270°`
 * clockwise rotation with zero CPU cost and zero per-frame allocations) and matching [CropTransform]
 * for pixel-accurate AR HUD projection over a cropped and rotated quad-camera region.
 */
@Immutable
data class QuadViewportTransform(
    val m00: Float,
    val m01: Float,
    val m02: Float,
    val m10: Float,
    val m11: Float,
    val m12: Float,
    val rotationDeg: Int,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
    private val preTranslateX: Float,
    private val preTranslateY: Float,
    private val preScaleX: Float,
    private val preScaleY: Float,
    private val fitScale: Float,
    private val postTranslateX: Float,
    private val postTranslateY: Float,
    val crop: CropTransform,
) {
    /** Applies the exact GPU affine transform (crop + rotate + flip + center-crop) with zero allocations. */
    fun applyTo(matrix: Matrix): Matrix {
        matrix.reset()
        matrix.postTranslate(preTranslateX, preTranslateY)
        matrix.postScale(preScaleX, preScaleY)
        if (rotationDeg != 0) {
            matrix.postRotate(rotationDeg.toFloat())
        }
        if (flipX || flipY) {
            matrix.postScale(if (flipX) -1f else 1f, if (flipY) -1f else 1f)
        }
        matrix.postScale(fitScale, fitScale)
        matrix.postTranslate(postTranslateX, postTranslateY)
        return matrix
    }

    /** Pure JVM 2D affine evaluation matching `TextureView.setTransform(applyTo(matrix))` 1:1. */
    fun mapTexturePoint(x: Float, y: Float): Pair<Float, Float> =
        (m00 * x + m01 * y + m02) to (m10 * x + m11 * y + m12)
}

internal val DEFAULT_QUAD_ORDER_LIST get() = CameraMap.DEFAULT.order()
internal val DEFAULT_QUAD_ROTATIONS_LIST get() = CameraMap.DEFAULT.rotations()
internal val DEFAULT_QUAD_ORDER get() = DEFAULT_QUAD_ORDER_LIST.toIntArray()
internal val DEFAULT_QUAD_ROTATIONS get() = DEFAULT_QUAD_ROTATIONS_LIST.toIntArray()

/** Normalizes any angle in degrees to `{0, 90, 180, 270}` clockwise. */
internal fun normalizeQuadRotation(deg: Int): Int {
    val mod = ((deg % 360) + 360) % 360
    return when (mod) {
        0, 90, 180, 270 -> mod
        else -> (((mod + 45) / 90) * 90) % 360
    }
}

/** 1-tap clockwise rotation cycle: `0° → 90° → 180° → 270° → 0°`. */
internal fun cycleQuadRotation(deg: Int): Int = when (normalizeQuadRotation(deg)) {
    0 -> 90
    90 -> 180
    180 -> 270
    else -> 0
}

/** Returns `true` iff [rotations] has 4 elements each strictly in `{0, 90, 180, 270}`. */
internal fun isValidQuadRotations(rotations: List<Int>?): Boolean {
    if (rotations == null || rotations.size != 4) return false
    for (r in rotations) {
        if (r != 0 && r != 90 && r != 180 && r != 270) return false
    }
    return true
}

/** Encodes a 4-angle `[FRONT, REAR, LEFT, RIGHT]` rotation list as `"r0:r1:r2:r3"`. */
internal fun encodeQuadRotations(rotations: List<Int>): String {
    val clean = if (isValidQuadRotations(rotations)) rotations else DEFAULT_QUAD_ROTATIONS_LIST
    return "${clean[0]}:${clean[1]}:${clean[2]}:${clean[3]}"
}

/** Decodes a persisted `"r0:r1:r2:r3"` rotation string, or returns `null` when absent or malformed. */
internal fun parseQuadRotationsOrNull(raw: String?): List<Int>? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split(':')
    if (parts.size != 4) return null
    val parsed = ArrayList<Int>(4)
    for (p in parts) {
        val v = p.trim().toIntOrNull() ?: return null
        parsed.add(v)
    }
    return if (isValidQuadRotations(parsed)) parsed else null
}

/**
 * Pure pixel/dp rectangle for one cell in [CarCenteredQuadRegions] so JVM tests verify non-overlap,
 * centering, and automotive `>= 48 dp` touch targets without Android stubs.
 */
@Immutable
internal data class RegionRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

/** 5-region car-centered `4 Cam` layout: Front (top), Left / Center VF3 / Right (middle), Rear (bottom). */
@Immutable
internal data class CarCenteredQuadRegions(
    val front: RegionRect,
    val left: RegionRect,
    val centerCar: RegionRect,
    val right: RegionRect,
    val rear: RegionRect,
)

internal const val CAR_QUAD_TOP_WEIGHT = 0.31f
internal const val CAR_QUAD_MID_WEIGHT = 0.38f
internal const val CAR_QUAD_BOT_WEIGHT = 0.31f
internal const val CAR_QUAD_LEFT_WEIGHT = 0.33f
internal const val CAR_QUAD_CENTER_WEIGHT = 0.34f
internal const val CAR_QUAD_RIGHT_WEIGHT = 0.33f

/**
 * Computes the 5 non-overlapping regions for the car-centered `4 Cam` (`ALL_4`) viewport:
 * - Top row (`31%` height, full width): `FRONT`
 * - Middle row (`38%` height): `LEFT` (`33%`), center VF3 car (`34%`), `RIGHT` (`33%`)
 * - Bottom row (`31%` height, full width): `REAR`
 */
internal fun computeCarCenteredQuadRegions(
    width: Float,
    height: Float,
    gap: Float = 2f,
): CarCenteredQuadRegions {
    val safeW = width.coerceAtLeast(1f)
    val safeH = height.coerceAtLeast(1f)
    val safeGap = gap.coerceIn(0f, minOf(safeW, safeH) * 0.1f)

    val availH = (safeH - safeGap * 2f).coerceAtLeast(1f)
    val topH = availH * CAR_QUAD_TOP_WEIGHT
    val midH = availH * CAR_QUAD_MID_WEIGHT
    val botH = availH - topH - midH

    val midTop = topH + safeGap
    val midBot = midTop + midH
    val botTop = midBot + safeGap

    val availW = (safeW - safeGap * 2f).coerceAtLeast(1f)
    val leftW = availW * CAR_QUAD_LEFT_WEIGHT
    val centerW = availW * CAR_QUAD_CENTER_WEIGHT
    val rightW = availW - leftW - centerW

    val centerLeft = leftW + safeGap
    val centerRight = centerLeft + centerW
    val rightLeft = centerRight + safeGap

    return CarCenteredQuadRegions(
        front = RegionRect(0f, 0f, safeW, topH),
        left = RegionRect(0f, midTop, leftW, midBot),
        centerCar = RegionRect(centerLeft, midTop, centerRight, midBot),
        right = RegionRect(rightLeft, midTop, safeW, midBot),
        rear = RegionRect(0f, botTop, safeW, botTop + botH),
    )
}

/** Pixel placement matching Home's original shared-edge rounding. */
internal fun RegionRect.toPixelRect(width: Int, height: Int): IntRect = IntRect(
    left.roundToInt().coerceIn(0, width),
    top.roundToInt().coerceIn(0, height),
    right.roundToInt().coerceIn(0, width),
    bottom.roundToInt().coerceIn(0, height),
)

internal fun computeQuadCrossTiles(width: Int, height: Int): List<IntRect> =
    calibratedQuadLayout(width.toFloat(), height.toFloat(), emptyMap()).map { it.rect.toPixelRect(width, height) }

/**
 * Pure guard deciding whether `ScreenCaptureService` should extract the 4 rotated preview tiles
 * for the car-centered `4 Cam` view (~10 fps). Runs even when parked (`gear == "P"`) or stationary
 * (`0 km/h`) so the driver can inspect/park with 4-way surround cameras, while pausing on
 * `SINGLE_FULL`, single-cam angles, Simulation tab (`arModeActive = false`), `screenOff`, or `R`.
 */
internal fun shouldExtractCarCenteredQuadPreview(
    feedMode: CameraFeedMode,
    viewAngle: CameraViewAngle,
    arModeActive: Boolean,
    gear: String?,
    screenOff: Boolean,
    fullScreen360Open: Boolean = false,
): Boolean {
    if (feedMode != CameraFeedMode.QUAD_2X2 || screenOff) return false
    if (fullScreen360Open) return true
    if (isReverseGear(gear)) return false
    return viewAngle == CameraViewAngle.ALL_4 && arModeActive
}

/**
 * Maps a normalized bounding box `[left..right] × [top..bottom]` detected on a canonical upright
 * image (rotated CW by [rotationDeg], then flipped by [flipX]/[flipY]) back into the raw source
 * quadrant's normalized `[0..1] × [0..1]` space.
 */
internal fun unrotateNormalizedRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    rotationDeg: Int,
    flipX: Boolean = false,
    flipY: Boolean = false,
): NormalizedRoi {
    val cl0 = left.coerceIn(0f, 1f)
    val ct0 = top.coerceIn(0f, 1f)
    val cl1 = right.coerceIn(cl0, 1f)
    val ct1 = bottom.coerceIn(ct0, 1f)
    val u0 = if (flipX) 1f - cl1 else cl0
    val u1 = if (flipX) 1f - cl0 else cl1
    val v0 = if (flipY) 1f - ct1 else ct0
    val v1 = if (flipY) 1f - ct0 else ct1
    return when (normalizeQuadRotation(rotationDeg)) {
        90 -> NormalizedRoi(left = v0, top = 1f - u1, right = v1, bottom = 1f - u0)
        180 -> NormalizedRoi(left = 1f - u1, top = 1f - v1, right = 1f - u0, bottom = 1f - v0)
        270 -> NormalizedRoi(left = 1f - v1, top = u0, right = 1f - v0, bottom = u1)
        else -> NormalizedRoi(left = u0, top = v0, right = u1, bottom = v1)
    }
}

/**
 * Composes a normalized box [subNormalized] (defined in the canonical upright image with
 * [rotationDeg], [flipX], [flipY]) inside [parentRoi] of the full raw Camera2 buffer.
 */
internal fun subRoiInSource(
    parentRoi: NormalizedRoi,
    subNormalized: NormalizedRoi,
    rotationDeg: Int,
    flipX: Boolean = false,
    flipY: Boolean = false,
): NormalizedRoi {
    val unrot = unrotateNormalizedRect(
        left = subNormalized.left,
        top = subNormalized.top,
        right = subNormalized.right,
        bottom = subNormalized.bottom,
        rotationDeg = rotationDeg,
        flipX = flipX,
        flipY = flipY,
    )
    return NormalizedRoi(
        left = (parentRoi.left + unrot.left * parentRoi.width).coerceIn(parentRoi.left, parentRoi.right),
        top = (parentRoi.top + unrot.top * parentRoi.height).coerceIn(parentRoi.top, parentRoi.bottom),
        right = (parentRoi.left + unrot.right * parentRoi.width).coerceIn(parentRoi.left, parentRoi.right),
        bottom = (parentRoi.top + unrot.bottom * parentRoi.height).coerceIn(parentRoi.top, parentRoi.bottom),
    )
}

private const val AVM_CHIP_PROP = "ro.hw.avm.chip"
private val IVI_CAMERA_MAP_PATHS = arrayOf(
    "/apd/ivi_camera_map.txt",
    "/system/etc/ivi_camera_map.txt",
)

/** Result of reading `ivi_camera_map.txt` on `Dispatchers.IO`. */
internal class IviCameraMapResult(
    val chip: String,
    val source: String,
    val order: IntArray,
    val pathStatuses: List<String> = emptyList(),
)

/** Returns `true` iff [order] is a valid 4-element permutation of quadrant indices `0..3`. */
internal fun isValidQuadOrder(order: List<Int>?): Boolean {
    if (order == null || order.size != 4) return false
    val q0 = order[0]
    val q1 = order[1]
    val q2 = order[2]
    val q3 = order[3]
    if (q0 !in 0..3 || q1 !in 0..3 || q2 !in 0..3 || q3 !in 0..3) return false
    return ((1 shl q0) or (1 shl q1) or (1 shl q2) or (1 shl q3)) == 0b1111
}

/** Encodes a 4-angle `[FRONT, REAR, LEFT, RIGHT]` quadrant mapping as `"q0:q1:q2:q3"`. */
internal fun encodeQuadOrder(order: List<Int>): String {
    val clean = if (isValidQuadOrder(order)) order else DEFAULT_QUAD_ORDER_LIST
    return "${clean[0]}:${clean[1]}:${clean[2]}:${clean[3]}"
}

/** Decodes a persisted `"q0:q1:q2:q3"` mapping, or returns `null` when absent or malformed. */
internal fun parseQuadOrderOrNull(raw: String?): List<Int>? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split(':')
    if (parts.size != 4) return null
    val parsed = ArrayList<Int>(4)
    for (p in parts) {
        val v = p.trim().toIntOrNull() ?: return null
        parsed.add(v)
    }
    return if (isValidQuadOrder(parsed)) parsed else null
}

/**
 * Safely parses `ivi_camera_map.txt` mirroring `ivicar.apk`'s `HCNUtils.getDetailsInfo`:
 * - finds a non-comment line matching [chipProp] (preferring an exact delimited token match,
 *   falling back to substring match just like `HCNUtils`),
 * - extracts the `[tag]:<q0>:<q1>:<q2>:<q3>` field (default `tag = "view"`),
 * - validates 4 distinct integers in `0..3`.
 * Never throws on missing, malformed, or out-of-range input; returns `null` if invalid.
 */
internal fun parseIviCameraMap(
    content: String,
    chipProp: String,
    tag: String = "view",
): IntArray? {
    val chip = chipProp.trim()
    val cleanTag = tag.trim()
    if (content.isBlank() || chip.isEmpty() || cleanTag.isEmpty()) return null

    var fallbackMatch: IntArray? = null
    val prefix = "$cleanTag:"
    for (rawLine in content.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue
        if (!line.contains(chip)) continue

        val parsed = extractQuadOrderFromLine(line, prefix) ?: continue
        val tokens = line.split(TOKEN_SPLIT_REGEX)
        val exactChip = tokens.any { tok ->
            tok == chip || tok.substringAfter('=', "") == chip || tok.substringAfter(':', "") == chip
        }
        if (exactChip) return parsed
        if (fallbackMatch == null) fallbackMatch = parsed
    }
    return fallbackMatch
}

private val TOKEN_SPLIT_REGEX = Regex("[\\s,;|]+")

private fun extractQuadOrderFromLine(line: String, prefix: String): IntArray? {
    val tokens = line.split(TOKEN_SPLIT_REGEX)
    for (token in tokens) {
        val idx = token.indexOf(prefix)
        if (idx < 0) continue
        // Ensure `prefix` sits at the start of the token or after a key separator (avoid matching `preview:`).
        if (idx > 0 && token[idx - 1] != '=' && token[idx - 1] != ';') continue
        val valuesPart = token.substring(idx + prefix.length)
        val parts = valuesPart.split(':')
        if (parts.size != 4) continue
        val out = IntArray(4)
        var seenMask = 0
        var valid = true
        for (i in 0 until 4) {
            val v = parts[i].trim().toIntOrNull()
            if (v == null || v !in 0..3 || (seenMask and (1 shl v)) != 0) {
                valid = false
                break
            }
            seenMask = seenMask or (1 shl v)
            out[i] = v
        }
        if (valid) return out
    }
    return null
}

/**
 * Computes both the `TextureView` 2D affine GPU `Matrix` (center-crop + `0° / 90° / 180° / 270°`
 * clockwise rotation) and the exact matching [CropTransform] for a normalized [roi] inside a
 * `(bufW × bufH)` hardware buffer rendered into a `(viewW × viewH)` viewport with zero aspect-ratio
 * distortion.
 *
 * 5-step affine composition (matching `Matrix.post*` in screen Y-down coordinates):
 * 1. Translate ROI center to origin: `(-roi.centerX * viewW, -roi.centerY * viewH)`
 * 2. Convert to physical quadrant buffer pixels: `(bufW / viewW, bufH / viewH)`
 * 3. Rotate clockwise by [rotationDeg] (`0 / 90 / 180 / 270`)
 * 4. Center-crop uniform scale to fill viewport: `fitScale = max(viewW / effW, viewH / effH)`
 * 5. Translate back to viewport center: `(viewW / 2, viewH / 2)`
 */
internal fun quadrantCenterCropTransform(
    viewW: Float,
    viewH: Float,
    bufW: Float,
    bufH: Float,
    mapping: CameraMapping,
): QuadViewportTransform = quadrantCenterCropTransform(
    viewW = viewW,
    viewH = viewH,
    bufW = bufW,
    bufH = bufH,
    roi = mapping.roi,
    rotationDeg = mapping.rotation,
    flipX = mapping.flipX,
    flipY = mapping.flipY,
)

internal fun quadrantCenterCropTransform(
    viewW: Float,
    viewH: Float,
    bufW: Float,
    bufH: Float,
    roi: NormalizedRoi,
    rotationDeg: Int = 0,
    flipX: Boolean = false,
    flipY: Boolean = false,
): QuadViewportTransform {
    val rot = normalizeQuadRotation(rotationDeg)
    if (viewW <= 0f || viewH <= 0f || bufW <= 0f || bufH <= 0f || roi.width <= 0f || roi.height <= 0f) {
        return QuadViewportTransform(
            m00 = 1f,
            m01 = 0f,
            m02 = 0f,
            m10 = 0f,
            m11 = 1f,
            m12 = 0f,
            rotationDeg = 0,
            flipX = false,
            flipY = false,
            preTranslateX = 0f,
            preTranslateY = 0f,
            preScaleX = 1f,
            preScaleY = 1f,
            fitScale = 1f,
            postTranslateX = 0f,
            postTranslateY = 0f,
            crop = CropTransform(scaleX = viewW.coerceAtLeast(1f), scaleY = viewH.coerceAtLeast(1f), offsetX = 0f, offsetY = 0f),
        )
    }
    val quadW = roi.width * bufW
    val quadH = roi.height * bufH
    val swapped = rot == 90 || rot == 270
    val effW = if (swapped) quadH else quadW
    val effH = if (swapped) quadW else quadH
    val fitScale = maxOf(viewW / effW, viewH / effH)

    val cx = roi.centerX * viewW
    val cy = roi.centerY * viewH
    val preScaleX = bufW / viewW
    val preScaleY = bufH / viewH
    val postTx = viewW * 0.5f
    val postTy = viewH * 0.5f

    val ax = fitScale * preScaleX
    val ay = fitScale * preScaleY
    val sxSign = if (flipX) -1f else 1f
    val sySign = if (flipY) -1f else 1f
    val axX = sxSign * ax
    val ayX = sxSign * ay
    val axY = sySign * ax
    val ayY = sySign * ay
    val m00: Float
    val m01: Float
    val m02: Float
    val m10: Float
    val m11: Float
    val m12: Float
    when (rot) {
        90 -> {
            m00 = 0f
            m01 = -ayX
            m02 = postTx + ayX * cy
            m10 = axY
            m11 = 0f
            m12 = postTy - axY * cx
        }
        180 -> {
            m00 = -axX
            m01 = 0f
            m02 = postTx + axX * cx
            m10 = 0f
            m11 = -ayY
            m12 = postTy + ayY * cy
        }
        270 -> {
            m00 = 0f
            m01 = ayX
            m02 = postTx - ayX * cy
            m10 = -axY
            m11 = 0f
            m12 = postTy + axY * cx
        }
        else -> {
            m00 = axX
            m01 = 0f
            m02 = postTx - axX * cx
            m10 = 0f
            m11 = ayY
            m12 = postTy - ayY * cy
        }
    }

    val renderedW = effW * fitScale
    val renderedH = effH * fitScale
    val cropOffsetX = (viewW - renderedW) * 0.5f
    val cropOffsetY = (viewH - renderedH) * 0.5f
    return QuadViewportTransform(
        m00 = m00,
        m01 = m01,
        m02 = m02,
        m10 = m10,
        m11 = m11,
        m12 = m12,
        rotationDeg = rot,
        flipX = flipX,
        flipY = flipY,
        preTranslateX = -cx,
        preTranslateY = -cy,
        preScaleX = preScaleX,
        preScaleY = preScaleY,
        fitScale = fitScale,
        postTranslateX = postTx,
        postTranslateY = postTy,
        crop = CropTransform(
            scaleX = renderedW,
            scaleY = renderedH,
            offsetX = cropOffsetX,
            offsetY = cropOffsetY,
        ),
    )
}

/** Reads `android.os.SystemProperties.get(key, "")` safely via reflection. */
@SuppressLint("PrivateApi")
internal fun readSystemPropertySafe(key: String): String = try {
    val clazz = Class.forName("android.os.SystemProperties")
    val method = clazz.getMethod("get", String::class.java, String::class.java)
    (method.invoke(null, key, "") as? String)?.trim().orEmpty()
} catch (_: Throwable) {
    ""
}

/**
 * Reads `/apd/ivi_camera_map.txt` (falling back to `/system/etc/ivi_camera_map.txt`) on
 * [ioDispatcher] — NEVER touches disk on the Main Thread.
 */
internal suspend fun readIviCameraMap(
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    chipProvider: () -> String = { readSystemPropertySafe(AVM_CHIP_PROP) },
    paths: Array<String> = IVI_CAMERA_MAP_PATHS,
): IviCameraMapResult = withContext(ioDispatcher) {
    val chip = chipProvider().trim()
    val pathStatuses = ArrayList<String>(paths.size)
    for (path in paths) {
        val f = File(path)
        val exists = try {
            f.isFile
        } catch (_: Throwable) {
            false
        }
        val readable = exists && try {
            f.canRead()
        } catch (_: Throwable) {
            false
        }
        if (!exists) {
            pathStatuses.add("$path:missing")
            continue
        }
        if (!readable) {
            pathStatuses.add("$path:unreadable")
            continue
        }
        val content = try {
            f.readText()
        } catch (_: Throwable) {
            null
        }
        if (content != null) {
            val parsed = parseIviCameraMap(content, chip)
            if (parsed != null) {
                pathStatuses.add("$path:matched")
                return@withContext IviCameraMapResult(
                    chip = chip,
                    source = path,
                    order = parsed,
                    pathStatuses = pathStatuses,
                )
            }
            pathStatuses.add("$path:no-chip-match")
        } else {
            pathStatuses.add("$path:read-err")
        }
    }
    IviCameraMapResult(
        chip = chip,
        source = "default",
        order = DEFAULT_QUAD_ORDER.copyOf(),
        pathStatuses = pathStatuses,
    )
}

private val camMapLoadedOnce = AtomicBoolean(false)

/**
 * Reads `ivi_camera_map.txt` at most once per process session on `Dispatchers.IO` strictly for
 * diagnostic logging to [AppLog].
 *
 * IMPORTANT: Never overrides [CameraPreviewBridge.quadConfig] from `ivi_camera_map.txt`. On ZA002,
 * `ivi_camera_map.txt` lists native AHD port numbers (`0:1:2:3`) for `libicaravm_jni.so`, which do
 * NOT match the Camera2 mosaic positions in [CameraMap.DEFAULT].
 */
internal suspend fun loadIviCameraMapOnce(
    appLog: AppLog,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    if (!camMapLoadedOnce.compareAndSet(false, true)) return
    logIviCameraMapDiagnostics(appLog, ioDispatcher)
}

/** Diagnostic-only `ivi_camera_map.txt` probe; never mutates [CameraPreviewBridge.quadConfig]. */
internal suspend fun logIviCameraMapDiagnostics(
    appLog: AppLog,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    chipProvider: () -> String = { readSystemPropertySafe(AVM_CHIP_PROP) },
    paths: Array<String> = IVI_CAMERA_MAP_PATHS,
): IviCameraMapResult {
    val result = readIviCameraMap(ioDispatcher, chipProvider, paths)
    val map = CameraPreviewBridge.quadConfig.cameraMap
    appLog.writeProbe(
        "cam map chip=${result.chip.ifEmpty { "none" }} source=${result.source} " +
            "paths=[${result.pathStatuses.joinToString(",")}] " +
            "hw_diag=${result.order.joinToString(":")} " +
            "applied=[${map.diagnosticOrder()}]",
    )
    return result
}
