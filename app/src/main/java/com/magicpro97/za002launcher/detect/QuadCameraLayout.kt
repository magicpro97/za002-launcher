package com.magicpro97.za002launcher.detect

import android.annotation.SuppressLint
import android.graphics.Matrix
import android.graphics.RectF
import androidx.compose.runtime.Immutable
import com.magicpro97.za002launcher.AppLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * How the head unit's primary Camera2 stream (ID `"0"`) packs its video feed:
 * - [QUAD_2X2]: ZA002 AHD 4-channel decoder mosaic packing Front/Rear/Left/Right into 2×2 quadrants
 *   verified on VF3 ZA002 hardware (`FRONT=TR(1), REAR=BR(3), LEFT=TL(0), RIGHT=BL(2)`).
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
    private val preTranslateX: Float,
    private val preTranslateY: Float,
    private val preScaleX: Float,
    private val preScaleY: Float,
    private val fitScale: Float,
    private val postTranslateX: Float,
    private val postTranslateY: Float,
    val crop: CropTransform,
) {
    /** Applies the exact 5-step GPU affine transform into a reusable Android [Matrix] with zero allocations. */
    fun applyTo(matrix: Matrix): Matrix {
        matrix.reset()
        matrix.postTranslate(preTranslateX, preTranslateY)
        matrix.postScale(preScaleX, preScaleY)
        if (rotationDeg != 0) {
            matrix.postRotate(rotationDeg.toFloat())
        }
        matrix.postScale(fitScale, fitScale)
        matrix.postTranslate(postTranslateX, postTranslateY)
        return matrix
    }

    /** Pure JVM 2D affine evaluation matching `TextureView.setTransform(applyTo(matrix))` 1:1. */
    fun mapTexturePoint(x: Float, y: Float): Pair<Float, Float> =
        (m00 * x + m01 * y + m02) to (m10 * x + m11 * y + m12)
}

/**
 * Hardware-verified VF3 ZA002 2×2 Camera2 mosaic quadrant mapping for `[FRONT, REAR, LEFT, RIGHT]`:
 * - `FRONT` (Trước) → `1` (`TOP_RIGHT`: `0.5..1.0, 0.0..0.5`)
 * - `REAR`  (Sau)   → `3` (`BOTTOM_RIGHT`: `0.5..1.0, 0.5..1.0`)
 * - `LEFT`  (Trái)  → `0` (`TOP_LEFT`: `0.0..0.5, 0.0..0.5`)
 * - `RIGHT` (Phải)  → `2` (`BOTTOM_LEFT`: `0.0..0.5, 0.5..1.0`)
 */
internal val DEFAULT_QUAD_ORDER: IntArray = intArrayOf(1, 3, 0, 2)
internal val DEFAULT_QUAD_ORDER_LIST: List<Int> = listOf(1, 3, 0, 2)

/**
 * Hardware-verified VF3 ZA002 per-camera clockwise rotation degrees for `[FRONT, REAR, LEFT, RIGHT]`:
 * - `FRONT` (Trước): `270°` CW (`90°` CCW)
 * - `REAR`  (Sau):   `90°` CW
 * - `LEFT`  (Trái):  `270°` (was 180°; +90° CW per owner calibration 2026-12-14)
 * - `RIGHT` (Phải):  `90°`  (was 0°;   +90° CW per owner calibration 2026-12-14)
 */
internal val DEFAULT_QUAD_ROTATIONS: IntArray = intArrayOf(270, 90, 270, 90)
internal val DEFAULT_QUAD_ROTATIONS_LIST: List<Int> = listOf(270, 90, 270, 90)

internal const val QUAD_SLOT_FRONT = 0
internal const val QUAD_SLOT_REAR = 1
internal const val QUAD_SLOT_LEFT = 2
internal const val QUAD_SLOT_RIGHT = 3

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

/** Returns user [customRotations] when valid, otherwise [DEFAULT_QUAD_ROTATIONS_LIST]. */
internal fun resolveEffectiveQuadRotations(customRotations: List<Int>? = null): List<Int> =
    if (isValidQuadRotations(customRotations)) customRotations!! else DEFAULT_QUAD_ROTATIONS_LIST

/** Updates [angle]'s rotation inside [currentRotations] without affecting the other 3 cameras. */
internal fun remapQuadRotationSlot(
    currentRotations: List<Int>,
    angle: CameraViewAngle,
    rotationDeg: Int,
): List<Int> {
    val base = resolveEffectiveQuadRotations(currentRotations)
    val slot = quadSlotForAngle(angle) ?: return base
    val norm = normalizeQuadRotation(rotationDeg)
    if (base[slot] == norm) return base
    return List(4) { i -> if (i == slot) norm else base[i] }
}

/**
 * Returns the clockwise rotation in degrees `{0, 90, 180, 270}` for [angle] under [feedMode].
 * Both [CameraFeedMode.SINGLE_FULL] and [CameraViewAngle.ALL_4] keep `0°` overall orientation.
 */
internal fun rotationForAngle(
    feedMode: CameraFeedMode,
    angle: CameraViewAngle,
    rotations: List<Int> = DEFAULT_QUAD_ROTATIONS_LIST,
): Int {
    if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) return 0
    val base = resolveEffectiveQuadRotations(rotations)
    val slot = quadSlotForAngle(angle) ?: return 0
    return base[slot]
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
    if (isReverseGear(gear)) return false
    if (fullScreen360Open) return true
    return viewAngle == CameraViewAngle.ALL_4 && arModeActive
}

/**
 * Maps a normalized bounding box `[left..right] × [top..bottom]` detected on a straightened image
 * (rotated clockwise by [rotationDeg]) back into the unrotated source quadrant's normalized
 * `[0..1] × [0..1]` space (used when drawing surround detections inside the unrotated `ALL_4` grid).
 */
internal fun unrotateNormalizedRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    rotationDeg: Int,
): NormalizedRoi {
    val u0 = left.coerceIn(0f, 1f)
    val v0 = top.coerceIn(0f, 1f)
    val u1 = right.coerceIn(u0, 1f)
    val v1 = bottom.coerceIn(v0, 1f)
    return when (normalizeQuadRotation(rotationDeg)) {
        90 -> NormalizedRoi(left = v0, top = 1f - u1, right = v1, bottom = 1f - u0)
        180 -> NormalizedRoi(left = 1f - u1, top = 1f - v1, right = 1f - u0, bottom = 1f - v0)
        270 -> NormalizedRoi(left = 1f - v1, top = u0, right = 1f - v0, bottom = u1)
        else -> NormalizedRoi(left = u0, top = v0, right = u1, bottom = v1)
    }
}

/**
 * Composes a normalized box [subNormalized] (defined in the straightened image rotated clockwise
 * by [rotationDeg]) inside [parentRoi] of the full raw Camera2 buffer. Used to extract crisp
 * native-resolution `farRoi` tiles directly from high-res YUV quadrants without downscaling twice.
 */
internal fun subRoiInSource(
    parentRoi: NormalizedRoi,
    subNormalized: NormalizedRoi,
    rotationDeg: Int,
): NormalizedRoi {
    val unrot = unrotateNormalizedRect(
        left = subNormalized.left,
        top = subNormalized.top,
        right = subNormalized.right,
        bottom = subNormalized.bottom,
        rotationDeg = rotationDeg,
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

/** Maps a physical camera direction to its `ivicar` slot index (`0=FRONT, 1=REAR, 2=LEFT, 3=RIGHT`). */
internal fun quadSlotForAngle(angle: CameraViewAngle): Int? = when (angle) {
    CameraViewAngle.FRONT -> QUAD_SLOT_FRONT
    CameraViewAngle.REAR -> QUAD_SLOT_REAR
    CameraViewAngle.LEFT -> QUAD_SLOT_LEFT
    CameraViewAngle.RIGHT -> QUAD_SLOT_RIGHT
    CameraViewAngle.ALL_4 -> null
}

/**
 * Resolves the active `[FRONT, REAR, LEFT, RIGHT]` quadrant permutation given:
 * 1. An explicit 4-angle user [customOrder] (takes full precedence when valid),
 * 2. Otherwise the hardware [hardwareOrder] (from `ivi_camera_map.txt` or [DEFAULT_QUAD_ORDER_LIST]),
 *    optionally swapping [frontQuadrantOverride] into the `FRONT` slot without duplicating any quadrant.
 */
internal fun resolveEffectiveQuadOrder(
    hardwareOrder: List<Int> = DEFAULT_QUAD_ORDER_LIST,
    customOrder: List<Int>? = null,
    frontQuadrantOverride: CameraQuadrant? = null,
): List<Int> {
    if (isValidQuadOrder(customOrder)) return customOrder!!
    val base = if (isValidQuadOrder(hardwareOrder)) hardwareOrder else DEFAULT_QUAD_ORDER_LIST
    val targetFront = frontQuadrantOverride?.index ?: return base
    val f0 = base[0]
    if (targetFront == f0) return base
    return listOf(
        targetFront,
        if (base[1] == targetFront) f0 else base[1],
        if (base[2] == targetFront) f0 else base[2],
        if (base[3] == targetFront) f0 else base[3],
    )
}

/**
 * Reassigns [angle] (`FRONT`/`REAR`/`LEFT`/`RIGHT`) to [quadrant] inside [currentOrder], swapping
 * whichever angle previously owned [quadrant] into [angle]'s previous quadrant so all 4 quadrants
 * always remain a valid bijection (`0..3`).
 */
internal fun remapQuadOrderSlot(
    currentOrder: List<Int>,
    angle: CameraViewAngle,
    quadrant: CameraQuadrant,
): List<Int> {
    val slot = quadSlotForAngle(angle) ?: return if (isValidQuadOrder(currentOrder)) currentOrder else DEFAULT_QUAD_ORDER_LIST
    val base = if (isValidQuadOrder(currentOrder)) currentOrder else DEFAULT_QUAD_ORDER_LIST
    val targetIdx = quadrant.index
    val prevIdx = base[slot]
    if (prevIdx == targetIdx) return base
    return List(4) { i ->
        when {
            i == slot -> targetIdx
            base[i] == targetIdx -> prevIdx
            else -> base[i]
        }
    }
}

/** Human-readable quadrant code for diagnostic logs (`0=TL, 1=TR, 2=BL, 3=BR`). */
internal fun quadrantShortCode(index: Int): String = when (index) {
    0 -> "TL"
    1 -> "TR"
    2 -> "BL"
    3 -> "BR"
    else -> "?"
}

/** Formats a `[FRONT, REAR, LEFT, RIGHT]` permutation for diagnostic logs. */
internal fun formatQuadMapping(order: IntArray): String {
    val clean = sanitizeQuadOrder(order)
    return "F=${quadrantShortCode(clean[0])} R=${quadrantShortCode(clean[1])} " +
        "L=${quadrantShortCode(clean[2])} Ri=${quadrantShortCode(clean[3])}"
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

/** Validates a 4-element permutation of `0..3`; falls back to [DEFAULT_QUAD_ORDER] if invalid. */
internal fun sanitizeQuadOrder(order: IntArray?): IntArray {
    if (order == null || order.size != 4) return DEFAULT_QUAD_ORDER
    var mask = 0
    for (v in order) {
        if (v !in 0..3 || (mask and (1 shl v)) != 0) return DEFAULT_QUAD_ORDER
        mask = mask or (1 shl v)
    }
    return order
}

/**
 * Resolves the normalized ROI for [angle] given [feedMode], optional owner [frontQuadrant]
 * override, and the hardware [quadOrder] (`[Front, Rear, Left, Right]` quadrant indices matching
 * `ivicar.apk`'s `AVM_PORT_FRONT=0, AVM_PORT_REAR=1, AVM_PORT_LEFT=2, AVM_PORT_RIGHT=3`).
 */
internal fun normalizedRoi(
    feedMode: CameraFeedMode,
    angle: CameraViewAngle,
    frontQuadrant: CameraQuadrant? = null,
    quadOrder: IntArray = DEFAULT_QUAD_ORDER,
): NormalizedRoi {
    if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) {
        return NormalizedRoi.FULL
    }
    val base = sanitizeQuadOrder(quadOrder)
    // Apply manual front-quadrant override by swapping it into slot 0 while keeping all 4 quadrants distinct.
    val f0 = base[0]
    val f1 = base[1]
    val f2 = base[2]
    val f3 = base[3]
    val targetFront = frontQuadrant?.index ?: f0
    val q0: Int
    val q1: Int
    val q2: Int
    val q3: Int
    if (targetFront == f0) {
        q0 = f0; q1 = f1; q2 = f2; q3 = f3
    } else {
        q0 = targetFront
        q1 = if (f1 == targetFront) f0 else f1
        q2 = if (f2 == targetFront) f0 else f2
        q3 = if (f3 == targetFront) f0 else f3
    }
    val quadrantIndex = when (angle) {
        CameraViewAngle.FRONT -> q0
        CameraViewAngle.REAR -> q1
        CameraViewAngle.LEFT -> q2
        CameraViewAngle.RIGHT -> q3
        CameraViewAngle.ALL_4 -> return NormalizedRoi.FULL
    }
    return NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(quadrantIndex))
}

/** Overload accepting an immutable `List<Int>` quad order without allocating an `IntArray`. */
internal fun normalizedRoi(
    feedMode: CameraFeedMode,
    angle: CameraViewAngle,
    frontQuadrant: CameraQuadrant?,
    quadOrder: List<Int>,
): NormalizedRoi {
    if (feedMode == CameraFeedMode.SINGLE_FULL || angle == CameraViewAngle.ALL_4) {
        return NormalizedRoi.FULL
    }
    val valid = isValidQuadOrder(quadOrder)
    val f0 = if (valid) quadOrder[0] else DEFAULT_QUAD_ORDER[0]
    val f1 = if (valid) quadOrder[1] else DEFAULT_QUAD_ORDER[1]
    val f2 = if (valid) quadOrder[2] else DEFAULT_QUAD_ORDER[2]
    val f3 = if (valid) quadOrder[3] else DEFAULT_QUAD_ORDER[3]
    val targetFront = frontQuadrant?.index ?: f0
    val q0: Int
    val q1: Int
    val q2: Int
    val q3: Int
    if (targetFront == f0) {
        q0 = f0; q1 = f1; q2 = f2; q3 = f3
    } else {
        q0 = targetFront
        q1 = if (f1 == targetFront) f0 else f1
        q2 = if (f2 == targetFront) f0 else f2
        q3 = if (f3 == targetFront) f0 else f3
    }
    val quadrantIndex = when (angle) {
        CameraViewAngle.FRONT -> q0
        CameraViewAngle.REAR -> q1
        CameraViewAngle.LEFT -> q2
        CameraViewAngle.RIGHT -> q3
        CameraViewAngle.ALL_4 -> return NormalizedRoi.FULL
    }
    return NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(quadrantIndex))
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
    roi: NormalizedRoi,
    rotationDeg: Int = 0,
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
    val m00: Float
    val m01: Float
    val m02: Float
    val m10: Float
    val m11: Float
    val m12: Float
    when (rot) {
        90 -> {
            m00 = 0f
            m01 = -ay
            m02 = postTx + ay * cy
            m10 = ax
            m11 = 0f
            m12 = postTy - ax * cx
        }
        180 -> {
            m00 = -ax
            m01 = 0f
            m02 = postTx + ax * cx
            m10 = 0f
            m11 = -ay
            m12 = postTy + ay * cy
        }
        270 -> {
            m00 = 0f
            m01 = ay
            m02 = postTx - ay * cy
            m10 = -ax
            m11 = 0f
            m12 = postTy + ax * cx
        }
        else -> {
            m00 = ax
            m01 = 0f
            m02 = postTx - ax * cx
            m10 = 0f
            m11 = ay
            m12 = postTy - ay * cy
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
 * NOT match the physical 2×2 Camera2 quadrant positions verified on hardware
 * (`DEFAULT_QUAD_ORDER = [1, 3, 0, 2]`: F=TR, R=BR, L=TL, Ri=BL).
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
    val effective = CameraPreviewBridge.quadConfig.effectiveQuadOrder()
    val effectiveArr = intArrayOf(effective[0], effective[1], effective[2], effective[3])
    appLog.writeProbe(
        "cam map chip=${result.chip.ifEmpty { "none" }} source=${result.source} " +
            "paths=[${result.pathStatuses.joinToString(",")}] " +
            "hw_diag=${result.order.joinToString(":")} " +
            "applied=[${formatQuadMapping(effectiveArr)}]",
    )
    return result
}
