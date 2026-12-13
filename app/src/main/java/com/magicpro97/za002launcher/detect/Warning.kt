package com.magicpro97.za002launcher.detect

import kotlin.math.roundToInt

/**
 * Focal length as a fraction of frame width, so the same constant works for the 320x144 mirror and
 * for the 1280-px evidence photos. ponytail: never calibrated on the car — a 360 stitch is not a
 * pinhole camera, so treat every distance as an order of magnitude. Calibrate once by parking an
 * object at a tape-measured 10 m and solving `ratio = d * h_px / (H * width)`.
 */
const val FOCAL_RATIO = 0.42f

/** Ladder thresholds, metres: yellow 20, orange 10, red 5. */
const val YELLOW_M = 20f
const val ORANGE_M = 10f
const val RED_M = 5f

/** TTC ladder per ISO 15623 / HMI research: yellow 2.5 s, orange 1.5 s, red 1.0 s. */
const val YELLOW_S = 2.5f
const val ORANGE_S = 1.5f
const val RED_S = 1f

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
) {
    val label: String
        get() = if (distanceM.isFinite()) {
            "${objectClass.displayName} ${distanceM.roundToInt()} m"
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
