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
 * This build warns on DISTANCE only: the frame source (MediaProjection) gives no ego speed and a
 * monocular closing speed at 320 px is noise. [ttcSeconds] exists so a CAN speed feed can switch the
 * ladder later without touching callers.
 */
fun warnLevel(distanceM: Float, ttcSeconds: Float? = null): WarnLevel =
    if (ttcSeconds != null) warnByTtc(ttcSeconds) else warnByDistance(distanceM)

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
) {
    val label: String
        get() = if (distanceM.isFinite()) {
            "${objectClass.displayName} ${distanceM.roundToInt()} m"
        } else {
            objectClass.displayName
        }
}
