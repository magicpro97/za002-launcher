package com.magicpro97.za002launcher.domain.adas

import kotlin.math.pow
import kotlin.math.roundToInt

/** Baseline pinhole ratio for raw box depth, crop geometry and lateral projection. */
const val FOCAL_RATIO = 0.42f

/** Ladder thresholds, metres: yellow 20, orange 10, red 5, ultra-close 0.5 (50 cm). */
const val YELLOW_M = 20f
const val ORANGE_M = 10f
const val RED_M = 5f
const val ULTRA_CLOSE_M = 0.5f

/** True when a valid metric reading is strictly closer than 50 cm (0.5 m). */
fun isUltraClose(distanceM: Float): Boolean =
    distanceM.isFinite() && distanceM > 0f && distanceM < ULTRA_CLOSE_M

/** TTC ladder per ISO 15623 / HMI research: yellow 2.5 s, orange 1.5 s, red 1.0 s. */
const val YELLOW_S = 2.5f
const val ORANGE_S = 1.5f
const val RED_S = 1f

/**
 * Maximum fraction of frame area a valid detection may occupy.
 * Full-frame artifacts from SSD when input is corrupted or threshold is too low will exceed this.
 */
internal const val MAX_BOX_AREA_FRAC = 0.55f

/**
 * LARGE_UP: maximum fraction of ONE upright LEFT/RIGHT side tile (180x108 of the 320x180 frame)
 * a box may cover. 0.55 rejected a car flank beside the car from ~1.9 m (docs/adas-near-range.md).
 * On six DVR clips 1,345 of 1,350 LARGE_UP boxes (kerb, grass, road, ego body; median 117% of the
 * tile, spilling into the letterbox) still exceed 0.90, and the 5 that pass are real cars ~2 m away.
 * The frame-level [MAX_BOX_AREA_FRAC] still applies on top (0.90 tile is ~30% of the frame).
 * ponytail: 0.90 fixed from that replay; retune once taped 0.5/1/1.5 m side clips exist.
 */
internal const val SIDE_TILE_LARGE_UP_MAX = 0.90f

/**
 * A side-tile box over the old 0.55-tile limit that covers at least this share of a smaller
 * same-class box is the same vehicle seen twice (17-08-05 LEFT SUV: IoU ~0.40 < NMS 0.5, cover
 * 0.98-1.0), so the oversized copy is dropped and the normal box keeps the track.
 * ponytail: 0.60 chosen with margin under the 0.87-1.0 replay covers; retune with real side clips.
 */
internal const val SIDE_DUPLICATE_CONTAIN = 0.60f

/**
 * Edge tolerance: a box hugging 3+ frame edges within this fraction is a full-frame artifact.
 * SSD anchors never produce legitimate objects touching all four walls simultaneously.
 */
internal const val BOX_EDGE_FRAC = 0.02f

/**
 * Geometric guard rejecting oversized sidewalk/curb false positives in the lower periphery of the
 * downward-tilted `REAR` fisheye camera when `REAR_NEAR_Y0 = 0.00f`.
 * Real cars directly behind stay near the lane center (`0.38..0.62`), while real passing vehicles
 * at the corner stay compact (`< 15%` frame area) and higher above the bumper line.
 */
internal const val REAR_CURB_FP_MIN_AREA_FRAC = 0.15f
internal const val REAR_CURB_FP_MIN_BOTTOM_FRAC = 0.70f
internal const val REAR_CURB_FP_SIDE_CX_MARGIN = 0.38f

internal enum class BoxReject { SMALL, LARGE, EDGE, CURB, BODY }

/**
 * Returns true when this Warning is a geometrically plausible detection.
 * Rejects:
 * 1. Box smaller than [MIN_OBJECT_PX] in either dimension of the SSD input,
 * 2. Box area > [MAX_BOX_AREA_FRAC] of frame,
 * 3. Box hugging 3+ edges within [BOX_EDGE_FRAC],
 * 4. On [SurroundSide.REAR]: oversized lower-corner sidewalk/curb artifact (`area >= 15%`,
 *    `bottom >= 70%` of frame height, and box center off-axis outside `[0.38..0.62] * frameW`).
 *
 * Apply after NMS and before the tracker to prevent ghost RED tracks from full-frame/curb artifacts.
 */
internal fun Warning.isValidBox(
    frameW: Float,
    frameH: Float,
    side: SurroundSide = SurroundSide.FRONT,
): Boolean = boxReject(frameW, frameH, side) == null

internal fun Warning.boxReject(frameW: Float, frameH: Float, side: SurroundSide): BoxReject? {
    if ((right - left) * modelScale < MIN_OBJECT_PX || (bottom - top) * modelScale < MIN_OBJECT_PX) return BoxReject.SMALL
    val frac = ((right - left) * (bottom - top)) / (frameW * frameH)
    if (frac > MAX_BOX_AREA_FRAC) return BoxReject.LARGE
    val ex = frameW * BOX_EDGE_FRAC
    val ey = frameH * BOX_EDGE_FRAC
    var edgeHits = 0
    if (left < ex) edgeHits++
    if (top < ey) edgeHits++
    if (right > frameW - ex) edgeHits++
    if (bottom > frameH - ey) edgeHits++
    if (edgeHits >= 3) return BoxReject.EDGE
    if (side == SurroundSide.REAR && frac >= REAR_CURB_FP_MIN_AREA_FRAC && bottom >= frameH * REAR_CURB_FP_MIN_BOTTOM_FRAC) {
        val cxFrac = ((left + right) * 0.5f) / frameW
        if (cxFrac < REAR_CURB_FP_SIDE_CX_MARGIN || cxFrac > 1f - REAR_CURB_FP_SIDE_CX_MARGIN) {
            return BoxReject.CURB
        }
    }
    return null
}

/** REAR has no measured calibration yet, so only a fisheye/CSV reading may be shown as metres. */
fun Warning.unmeasuredOn(side: SurroundSide): Boolean = side == SurroundSide.REAR && fisheyeEstimate == null

/** Pinhole depth: `distance = f * real_height / box_height_px`. Infinity when the box is empty. */
fun distanceMeters(
    boxHeightPx: Float,
    realHeightM: Float,
    frameWidthPx: Float,
    focalRatio: Float = FOCAL_RATIO,
): Float = if (boxHeightPx <= 0f) {
    Float.POSITIVE_INFINITY
} else {
    frameWidthPx * focalRatio * realHeightM / boxHeightPx
}

/**
 * VF3 FRONT car observations (old box display -> tape, m) 4 -> 2, 8 -> 3–4, 17 -> 5–6.
 * The falling tape/display ratio suggests a range-dependent box height bias.
 * SSD often calls a pickup, a van or the VF3 a TRUCK, and 3.2 m of height then reads 11 m at 2.5 m; its width does not.
 * Only FRONT cars are rescaled here: the warning scale and TTC stay on box metres for every other view and class;
 * ShownRange.kt turns those into metres to show.
 * A validated near-field or CSV reading is already metric and bypasses the box fit.
 */
internal fun Warning.calibrated(
    side: SurroundSide,
    estimate: FisheyeEstimate? = null,
): Warning {
    val metres = estimate?.metres ?: when {
        side != SurroundSide.FRONT -> distanceM
        objectClass == ObjectClass.CAR -> 0.78f * distanceM.pow(0.70f)
        else -> distanceM
    }
    val minM = if (estimate != null) 0.2f else 1.2f
    val bounded = if (metres.isNaN()) 150f else metres.coerceIn(minM, 150f)
    return copy(distanceM = bounded, level = warnLevel(bounded), fisheyeEstimate = estimate, rawDistanceM = distanceM)
}

/**
 * A truck the tracker has already followed for one sighting is close if its box reaches the near road and is wide
 * enough to be a vehicle. Its height may belong to a van or the VF3, so its width is the better distance then.
 * One-frame far truck boxes never get here: their height is right and their width reads a fifth of the truth.
 */
internal fun Warning.fitNearTruck(frameWidth: Float = 320f, frameHeight: Float = 180f): Warning {
    if (objectClass != ObjectClass.TRUCK || fisheyeEstimate != null) return this
    val fw = if (frameWidth > 0f) frameWidth else 320f
    val fh = if (frameWidth > 0f) frameHeight else 180f
    if (bottom < TRUCK_NEAR_BOTTOM_FRAC * fh || right - left < TRUCK_NEAR_WIDTH_FRAC * fw) return this
    val fitted = byWidth(TRUCK_WIDTH_M).coerceAtLeast(1.2f)
    if (fitted >= distanceM) return this
    return copy(distanceM = fitted, level = warnLevel(fitted))
}

/** Between a van (1.97) and a real truck (2.5): the first reads right, the second a fifth nearer, never farther. */
internal const val TRUCK_WIDTH_M = 2f

/**
 * A FRONT truck box must reach near the horizon before its width is trusted. Far boxes end above it and keep the
 * height scale; a box can also end just above it when the lens model is slightly off, so the line sits above it.
 */
internal const val TRUCK_NEAR_BOTTOM_FRAC = 0.30f

/**
 * A close vehicle is at least this wide: 0.08 of 320 px is 26 px, about the width a 2 m truck keeps at 7 m.
 * The 2026-12-26 clip's far truck boxes are 17–18 px wide; their height is already the right scale.
 */
internal const val TRUCK_NEAR_WIDTH_FRAC = 0.08f

/** A truck box whose height already says 12 m or less may use its width on the first sighting. */
internal const val TRUCK_FIT_RAW_M = 12f

/** The lens really has 0.284 frame widths a radian; [FOCAL_RATIO] stays because the taped points were read with it. */
private const val LENS_RATIO = 0.284f

/** Depth from the width of the box, for one whose height does not belong to its class. */
internal fun Warning.byWidth(realWidthM: Float): Float =
    rawDistanceM * boxHeightPx / (right - left).coerceAtLeast(1f) * realWidthM / objectClass.realHeightM * LENS_RATIO / FOCAL_RATIO

/** Whole metres for the screen. Under 2 m a box cannot be trusted to the metre, so it is 1 and reads "<2m". */
internal fun roundMetres(metres: Float): Int = if (metres < 2f) 1 else metres.roundToInt()

internal fun metresText(metres: Int): String = if (metres < 2) "<2m" else "${metres}m"

internal fun metresText(metres: Float): String = when {
    isUltraClose(metres) -> "<50cm"
    else -> metresText(roundMetres(metres))
}

/** A closer object than [BLIND_M] far off the lane centre is in the mirror's dead zone. */
const val BLIND_M = 6f

/** Fraction of half the frame width past which a near object is beside the car, not ahead. */
/**
 * Half-widths past this are "beside you", not "in front": |dx| > 0.5 x half-frame, i.e. the object
 * centre is in the outer half of its side. 0.6 was unreachable — the near tile only analyses
 * 0.1875..0.8125 of the frame, so a target's box centre can never sit past 0.6 without being
 * outside the analysed area entirely.
 */
const val BLIND_LATERAL = 0.5f

/** Closing speed below this is tracker jitter, not a car coming up behind. */
const val CLOSING_MIN_MPS = 0.5f

/** Time to collision: distance over closing speed, only while actually closing. Null otherwise. */
// ponytail: TTC 2.5s la nguong tu chon; ISO 15623 chi dinh nghia TTC/ETTC.
fun ttcSeconds(distanceM: Float, closingMps: Float): Float? =
    if (!distanceM.isFinite() || closingMps < CLOSING_MIN_MPS || distanceM > 50f) {
        null
    } else {
        distanceM / closingMps
    }

/** True when a near object sits left/right of the lane centre: the 360's own blind corner. */
fun inBlindSpot(centreX: Float, frameWidth: Float): Boolean =
    kotlin.math.abs(centreX - frameWidth / 2f) > BLIND_LATERAL * frameWidth / 2f

fun warnByDistance(distanceM: Float): WarnLevel = when {
    distanceM <= RED_M -> WarnLevel.RED
    distanceM <= ORANGE_M -> WarnLevel.ORANGE
    distanceM <= YELLOW_M -> WarnLevel.YELLOW
    else -> WarnLevel.NONE
}

fun warnByTtc(ttcSeconds: Float): WarnLevel = when {
    ttcSeconds <= RED_S -> WarnLevel.RED
    ttcSeconds <= ORANGE_S -> WarnLevel.ORANGE
    ttcSeconds <= YELLOW_S -> WarnLevel.YELLOW
    else -> WarnLevel.NONE
}

/**
 * Takes the more severe of DISTANCE and TTC warnings: a slow-closing object right in front of the
 * bumper (e.g. 3 m, RED by distance) must never be downgraded to NONE because its TTC is > 2.5 s.
 */
fun warnLevel(distanceM: Float, ttcSeconds: Float? = null): WarnLevel {
    val byDist = warnByDistance(distanceM)
    val byTtc = ttcSeconds?.let(::warnByTtc) ?: WarnLevel.NONE
    return if (byTtc.ordinal > byDist.ordinal) byTtc else byDist
}

/** One detector hit, already folded into a warning class and a metric distance. */
data class Warning(
    val objectClass: ObjectClass,
    val confidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val distanceM: Float,
    val level: WarnLevel,
    /** Seconds to collision when the track is closing; null when not closing or beyond 50 m. */
    val ttcS: Float? = null,
    /** Near object outside the lane centre: in the 360's blind corner. */
    val blind: Boolean = false,
    val fisheyeEstimate: FisheyeEstimate? = null,
    /** SSD input pixels per analysis pixel for the tile that produced this hit. */
    val modelScale: Float = 1f,
    val farTile: Boolean = false,
    /** Unsmoothed box estimate for the last associated hit, for HIL diagnostics. */
    val rawDistanceM: Float = distanceM,
    /** Detector height before toFrame clips the box against image edges. */
    val boxHeightPx: Float = bottom - top,
) {
    val displayDistanceM: Float get() = distanceM
    val label: String
        get() = if (displayDistanceM.isFinite()) {
            val approximate = if (fisheyeEstimate != null) "≈" else ""
            "${objectClass.displayName} $approximate${metresText(displayDistanceM).replace("m", " m")}"
        } else {
            objectClass.displayName
        }

    /** The chip the renderer draws above the box: blind spot or collision first, distance last. */
    val badge: String?
        get() = when {
            blind -> "ĐIỂM MÙ"
            ttcS != null && ttcS <= ORANGE_S -> "VA CHẠM"
            else -> null
        }
}
