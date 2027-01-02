package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.BSD_WARN_EXIT_M
import com.magicpro97.za002launcher.domain.adas.BSD_WARN_M
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.SurroundSnapshot
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import kotlin.math.roundToInt

fun SurroundSide.toCameraViewAngle(): CameraViewAngle = when (this) {
    SurroundSide.FRONT -> CameraViewAngle.FRONT
    SurroundSide.LEFT -> CameraViewAngle.LEFT
    SurroundSide.RIGHT -> CameraViewAngle.RIGHT
    SurroundSide.REAR -> CameraViewAngle.REAR
}

internal fun CameraViewAngle.toSurroundSide(): SurroundSide = when (this) {
    CameraViewAngle.FRONT, CameraViewAngle.ALL_4 -> SurroundSide.FRONT
    CameraViewAngle.REAR -> SurroundSide.REAR
    CameraViewAngle.LEFT -> SurroundSide.LEFT
    CameraViewAngle.RIGHT -> SurroundSide.RIGHT
}

/** Speed threshold (km/h) above which highway priority allocates >= 66% of ticks to [SurroundSide.FRONT]. */
internal const val SURROUND_HIGHWAY_KMH = 70f

/**
 * Longest a side may go unseen while the camera is analysed; REAR twice that. Kept under SURROUND_HOLD_MS, so a
 * vehicle that stays beside the car is one track. A look takes 0.4 s, so both sides cost a sixth of the time each.
 */
internal const val SIDE_LIMIT_MS = 2_300L
internal const val IMMINENT_SIDE_LIMIT_MS = 4_000L

/** Critical blind-spot distance threshold for side cameras (`LEFT` / `RIGHT`). */
internal const val BSD_CRITICAL_M = 4f

/**
 * Priority time-sliced FRONT + REAR ADAS scheduler designed for thermal safety on UIS8581A (8–10 h/day):
 * runs strictly **1** camera inference per detect tick (never 4× per frame) with zero allocations.
 *
 * `LEFT` and `RIGHT` cameras are intentionally excluded from the object-detection pipeline to reduce
 * CPU/NPU load and avoid side-camera distortion false positives; only [SurroundSide.FRONT] and
 * [SurroundSide.REAR] are scheduled:
 * - Surround OFF or `SINGLE_FULL`: 100% `FRONT`.
 * - `FRONT` `RED` or `ORANGE` hazard: `FRONT`, except `REAR` still gets a look once it exceeds `2 * limit`.
 * - Highway speed (`>= 70 km/h`): 75% `FRONT`, 25% `REAR` (`F, F, F, R`).
 * - City / default: 66.7% `FRONT`, 33.3% `REAR` (`F, F, R`).
 */
internal class SurroundAdasScheduler {
    private var cityIndex = 0
    private var highwayIndex = 0
    private val lookedMs = LongArray(SurroundSide.entries.size)
    private var lastSide: SurroundSide? = null

    /** [pick], unless REAR has waited past its limit. FRONT still gets at least every second look. */
    fun nextSide(
        surroundEnabled: Boolean,
        feedMode: CameraFeedMode,
        frontLevel: WarnLevel,
        leftSignal: Boolean,
        rightSignal: Boolean,
        speedKmh: Float?,
        nowMs: Long,
        /** A collision is seconds away: REAR waits longer, but still gets its turn. */
        imminent: Boolean = false,
    ): SurroundSide {
        val surround = surroundEnabled && feedMode == CameraFeedMode.QUAD_2X2
        if (lastSide == null) lookedMs.fill(nowMs)
        val limit = if (imminent) IMMINENT_SIDE_LIMIT_MS else SIDE_LIMIT_MS
        val overdue = OTHER_SIDES.filter { nowMs - lookedMs[it.ordinal] >= 2 * limit }
            .minByOrNull { lookedMs[it.ordinal] }
        val side = if (surround && lastSide == SurroundSide.FRONT && overdue != null) {
            overdue
        } else {
            pick(surroundEnabled, feedMode, frontLevel, speedKmh)
                .takeIf { it == SurroundSide.FRONT || lastSide == null || lastSide == SurroundSide.FRONT } ?: SurroundSide.FRONT
        }
        lookedMs[side.ordinal] = nowMs
        lastSide = side
        return side
    }

    private fun pick(
        surroundEnabled: Boolean,
        feedMode: CameraFeedMode,
        frontLevel: WarnLevel,
        speedKmh: Float?,
    ): SurroundSide {
        if (!surroundEnabled || feedMode != CameraFeedMode.QUAD_2X2) {
            return SurroundSide.FRONT
        }
        // Forward RED or ORANGE hazard keeps priority on FRONT (REAR still served when overdue).
        if (frontLevel == WarnLevel.RED || frontLevel == WarnLevel.ORANGE) {
            return SurroundSide.FRONT
        }
        // Highway speed (>= 70 km/h): 75% FRONT, 25% REAR.
        if (speedKmh != null && speedKmh.isFinite() && speedKmh >= SURROUND_HIGHWAY_KMH) {
            val side = HIGHWAY_CYCLE[highwayIndex]
            highwayIndex = (highwayIndex + 1) % HIGHWAY_CYCLE.size
            return side
        }
        // Default / city cycle: 66.7% FRONT, 33.3% REAR.
        val side = CITY_CYCLE[cityIndex]
        cityIndex = (cityIndex + 1) % CITY_CYCLE.size
        return side
    }

    fun reset() {
        cityIndex = 0
        highwayIndex = 0
        lastSide = null
    }

    private companion object {
        val OTHER_SIDES = listOf(SurroundSide.REAR)
        val CITY_CYCLE = arrayOf(
            SurroundSide.FRONT,
            SurroundSide.FRONT,
            SurroundSide.REAR,
        )
        val HIGHWAY_CYCLE = arrayOf(
            SurroundSide.FRONT,
            SurroundSide.FRONT,
            SurroundSide.FRONT,
            SurroundSide.REAR,
        )
    }
}

/**
 * Only [SurroundSide.FRONT] runs the extra far-crop tile (`FAR_STEP = 2`); `LEFT`, `RIGHT`, and
 * `REAR` run 1-pass near-only to cut CPU/NPU thermal load in half on secondary views.
 */
internal fun shouldIncludeFarTile(
    side: SurroundSide,
    frontFrameCount: Long,
    pacer: DetectPacer,
): Boolean = side == SurroundSide.FRONT && pacer.includeFar(frontFrameCount)

/**
 * Pure thermal & hardware yield gate shared across all 4 surround directions.
 * - Gear `"R"`: Camera2 is released to the stock 360 app → must pause.
 * - `screenOff`: virtual display / Camera2 stops delivering frames → must pause.
 * - Gear `"P"` is intentionally NOT paused: front/rear collision warnings must
 *   run at all times so the system can alert the driver while parked (pedestrians,
 *   reversing neighbours, etc.). The scheduler still down-ticks to low frequency.
 */
internal fun shouldPauseSurroundInference(
    gear: String?,
    screenOff: Boolean,
): Boolean = screenOff || isReverseGear(gear)

/**
 * Evaluates one camera side's tracks into a pre-sorted [SideRiskSummary] (top 4 tracks max):
 * - [SurroundSide.LEFT] / [SurroundSide.RIGHT]: only vehicles within [BSD_WARN_M] real metres exist (see
 *   [sideMetres]; [BSD_WARN_EXIT_M] when [wasNear], the side warned until now). They show at once at
 *   [WarnLevel.ORANGE] and turn [WarnLevel.RED] when the matching turn signal is ON OR a vehicle that stays beside
 *   the car (see [stays]) is within [BSD_CRITICAL_M]. A parked or oncoming car passes in one look and never turns red.
 *   The summary carries real metres; [tracks] keep the box metres of the tracker.
 *   [tracks] must be in the detector's upright picture, not turned for the screen.
 * - [SurroundSide.FRONT] / [SurroundSide.REAR]: preserves full `NONE..RED` distance/TTC ladder.
 */
internal fun evaluateSideRisk(
    side: SurroundSide,
    tracks: List<Track>,
    updatedAtMs: Long,
    signalActive: Boolean = false,
    wasNear: Boolean = false,
): SideRiskSummary {
    if (tracks.isEmpty()) {
        return SideRiskSummary(side = side, updatedAtMs = updatedAtMs)
    }
    if (side == SurroundSide.LEFT || side == SurroundSide.RIGHT) {
        return blindSpotRisk(side, tracks, updatedAtMs, signalActive, if (wasNear) BSD_WARN_EXIT_M else BSD_WARN_M)
    }
    var rawMaxLevel = WarnLevel.NONE
    var closest = Float.POSITIVE_INFINITY
    for (t in tracks) {
        val w = t.warning
        if (w.level.ordinal > rawMaxLevel.ordinal) rawMaxLevel = w.level
        if (w.distanceM.isFinite() && w.distanceM > 0f && w.distanceM < closest) {
            closest = w.distanceM
        }
    }
    return SideRiskSummary(
        side = side,
        level = rawMaxLevel,
        closestDistanceM = closest,
        topTracks = tracks.sortedWith(compareByDescending<Track> { it.warning.level.ordinal }.thenBy { it.warning.distanceM }).take(4),
        updatedAtMs = updatedAtMs,
        objectCount = tracks.size,
    )
}

private fun blindSpotRisk(
    side: SurroundSide,
    tracks: List<Track>,
    updatedAtMs: Long,
    signalActive: Boolean,
    limitM: Float,
): SideRiskSummary {
    val (near, far) = tracks.map { it to it.warning.sideMetres() }.partition { it.second <= limitM }
    val shown = near.map { (t, metres) ->
        val red = signalActive || t.stays(side) && t.warning.distanceM <= BSD_CRITICAL_M
        t.copy(warning = t.warning.copy(distanceM = metres, level = if (red) WarnLevel.RED else WarnLevel.ORANGE))
    }.sortedWith(compareByDescending<Track> { it.warning.level.ordinal }.thenBy { it.warning.distanceM })
    return SideRiskSummary(
        side = side,
        level = shown.firstOrNull()?.warning?.level ?: WarnLevel.NONE,
        closestDistanceM = shown.minOfOrNull { it.warning.distanceM } ?: Float.POSITIVE_INFINITY,
        topTracks = shown.take(4),
        updatedAtMs = updatedAtMs,
        objectCount = tracks.size,
        staying = near.any { it.first.stays(side) },
        farRawM = far.minOfOrNull { it.first.warning.distanceM },
    )
}

/** Image speed, in analysis px/s towards the rear, above which a vehicle is being passed or is oncoming. */
private const val FALLING_BACK_PX_S = 25f

/** In the upright side pictures the car's rear is at the left edge of LEFT and at the right edge of RIGHT. */
private fun Track.stays(side: SurroundSide): Boolean =
    trail.isNotEmpty() && (if (side == SurroundSide.LEFT) -vxPxPerS else vxPxPerS) <= FALLING_BACK_PX_S

/**
 * Combines the 4 independent side summaries into one [SurroundSnapshot] with deterministic
 * highest-risk side selection (`FRONT` > `LEFT` > `RIGHT` > `REAR` at equal severity).
 */
internal fun buildSurroundSnapshot(
    front: SideRiskSummary,
    left: SideRiskSummary,
    right: SideRiskSummary,
    rear: SideRiskSummary,
    leftSignalActive: Boolean = false,
    rightSignalActive: Boolean = false,
): SurroundSnapshot {
    var bestSide: SurroundSide? = null
    var bestLevel = WarnLevel.NONE
    var bestDist = Float.POSITIVE_INFINITY

    fun consider(s: SideRiskSummary) {
        if (s.level == WarnLevel.NONE) return
        val better = when {
            s.level.ordinal > bestLevel.ordinal -> true
            s.level.ordinal < bestLevel.ordinal -> false
            bestSide == SurroundSide.FRONT -> false // FRONT keeps tie-break priority
            s.side == SurroundSide.FRONT -> true
            else -> s.closestDistanceM < bestDist
        }
        if (better) {
            bestSide = s.side
            bestLevel = s.level
            bestDist = s.closestDistanceM
        }
    }

    consider(front)
    consider(left)
    consider(right)
    consider(rear)

    return SurroundSnapshot(
        front = front,
        left = left,
        right = right,
        rear = rear,
        highestRiskSide = bestSide,
        highestRiskLevel = bestLevel,
        leftSignalActive = leftSignalActive,
        rightSignalActive = rightSignalActive,
    )
}

internal const val REVERSE_INTERVAL_MS = 400L

/**
 * Must outlast the slowest gap between two results or the warning blinks off: REDUCED thermal waits
 * 800 ms, which the 400 ms camera sampling rounds up to 1200, plus the 982 ms worst inference logged on the car.
 */
internal const val REVERSE_FRESH_MS = 2_400L

internal fun SideRiskSummary.isRearDanger() = side == SurroundSide.REAR && level >= WarnLevel.ORANGE

internal fun reverseAnalysisEnabled(
    reversing: Boolean, open: Boolean, angle: CameraViewAngle, mode: CameraFeedMode, rearWatch: Boolean = false,
) = reversing && (rearWatch || open && angle == CameraViewAngle.REAR) && mode == CameraFeedMode.QUAD_2X2
