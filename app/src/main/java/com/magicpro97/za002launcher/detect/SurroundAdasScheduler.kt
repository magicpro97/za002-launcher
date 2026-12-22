package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.Track
import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

/** One of the 4 physical camera directions in a 2×2 quad-mosaic automotive feed. */
enum class SurroundSide {
    FRONT,
    LEFT,
    RIGHT,
    REAR;

    fun toCameraViewAngle(): CameraViewAngle = when (this) {
        FRONT -> CameraViewAngle.FRONT
        LEFT -> CameraViewAngle.LEFT
        RIGHT -> CameraViewAngle.RIGHT
        REAR -> CameraViewAngle.REAR
    }
}

internal fun CameraViewAngle.toSurroundSide(): SurroundSide = when (this) {
    CameraViewAngle.FRONT, CameraViewAngle.ALL_4 -> SurroundSide.FRONT
    CameraViewAngle.REAR -> SurroundSide.REAR
    CameraViewAngle.LEFT -> SurroundSide.LEFT
    CameraViewAngle.RIGHT -> SurroundSide.RIGHT
}

/** Speed threshold (km/h) above which highway priority allocates >= 66% of ticks to [SurroundSide.FRONT]. */
internal const val SURROUND_HIGHWAY_KMH = 70f

/** Blind-spot distance thresholds for side cameras (`LEFT` / `RIGHT`). */
internal const val BSD_WARN_M = 12f
internal const val BSD_CRITICAL_M = 4f

/**
 * Pre-computed, immutable risk summary for one camera side, produced on the `detect` HandlerThread
 * so Compose UI reads it with zero sorting and zero heap allocations per draw frame.
 */
@Immutable
data class SideRiskSummary(
    val side: SurroundSide,
    val level: WarnLevel = WarnLevel.NONE,
    val closestDistanceM: Float = Float.POSITIVE_INFINITY,
    val topTracks: List<Track> = emptyList(),
    val updatedAtMs: Long = 0L,
    val objectCount: Int = topTracks.size,
) {
    val closestRoundedM: Int?
        get() = closestDistanceM.takeIf { it.isFinite() && it > 0f }?.roundToInt()
}

/**
 * Immutable 4-way Surround ADAS snapshot embedded inside [Frame] and published via [DetectionBus].
 */
@Immutable
data class SurroundSnapshot(
    val front: SideRiskSummary = SideRiskSummary(SurroundSide.FRONT),
    val left: SideRiskSummary = SideRiskSummary(SurroundSide.LEFT),
    val right: SideRiskSummary = SideRiskSummary(SurroundSide.RIGHT),
    val rear: SideRiskSummary = SideRiskSummary(SurroundSide.REAR),
    val highestRiskSide: SurroundSide? = null,
    val highestRiskLevel: WarnLevel = WarnLevel.NONE,
    val leftSignalActive: Boolean = false,
    val rightSignalActive: Boolean = false,
) {
    fun summaryFor(side: SurroundSide): SideRiskSummary = when (side) {
        SurroundSide.FRONT -> front
        SurroundSide.LEFT -> left
        SurroundSide.RIGHT -> right
        SurroundSide.REAR -> rear
    }
}

/**
 * Priority time-sliced 4-way ADAS scheduler designed for thermal safety on UIS8581A (8–10 h/day):
 * runs strictly **1** camera inference per detect tick (never 4× per frame) with zero allocations:
 *
 * - Surround OFF or `SINGLE_FULL`: 100% `FRONT`.
 * - `FRONT` `RED` hazard (or `ORANGE` when no turn signal is active): locks 100% to `FRONT`.
 * - Active turn signal (`LEFT` or `RIGHT`, while `FRONT` is not `RED`): boosts that blind-spot
 *   direction to 50% of ticks (`LEFT -> FRONT -> LEFT -> ...` or `RIGHT -> FRONT -> RIGHT -> ...`).
 * - Highway speed (`>= 70 km/h`, no single-side signal): boosts `FRONT` to 6/9 = 66.7%
 *   (`F, F, L, F, F, R, F, F, B`).
 * - City / default: 3/6 = 50% `FRONT` (`F, L, F, R, F, B`).
 */
internal class SurroundAdasScheduler {
    private var cityIndex = 0
    private var highwayIndex = 0
    private var signalToggle = false

    fun nextSide(
        surroundEnabled: Boolean,
        feedMode: CameraFeedMode,
        frontLevel: WarnLevel,
        leftSignal: Boolean,
        rightSignal: Boolean,
        speedKmh: Float?,
    ): SurroundSide {
        if (!surroundEnabled || feedMode != CameraFeedMode.QUAD_2X2) {
            return SurroundSide.FRONT
        }
        // Hard safety lock: active RED forward collision ALWAYS gets 100% of inference budget.
        if (frontLevel == WarnLevel.RED) {
            return SurroundSide.FRONT
        }
        // Turn-signal blind-spot boost: 50% active signal side, 50% FRONT (unless FRONT is RED).
        val singleLeft = leftSignal && !rightSignal
        val singleRight = rightSignal && !leftSignal
        if (singleLeft || singleRight) {
            signalToggle = !signalToggle
            return if (signalToggle) {
                if (singleLeft) SurroundSide.LEFT else SurroundSide.RIGHT
            } else {
                SurroundSide.FRONT
            }
        }
        // Forward ORANGE hazard without an active lane-change signal locks 100% to FRONT.
        if (frontLevel == WarnLevel.ORANGE) {
            return SurroundSide.FRONT
        }
        // Highway speed (>= 70 km/h): 66.7% FRONT, 33.3% split equally across LEFT / RIGHT / REAR.
        if (speedKmh != null && speedKmh.isFinite() && speedKmh >= SURROUND_HIGHWAY_KMH) {
            val side = HIGHWAY_CYCLE[highwayIndex]
            highwayIndex = (highwayIndex + 1) % HIGHWAY_CYCLE.size
            return side
        }
        // Default / city cycle: 50% FRONT, 50% split equally across LEFT / RIGHT / REAR.
        val side = CITY_CYCLE[cityIndex]
        cityIndex = (cityIndex + 1) % CITY_CYCLE.size
        return side
    }

    fun reset() {
        cityIndex = 0
        highwayIndex = 0
        signalToggle = false
    }

    private companion object {
        val CITY_CYCLE = arrayOf(
            SurroundSide.FRONT,
            SurroundSide.LEFT,
            SurroundSide.FRONT,
            SurroundSide.RIGHT,
            SurroundSide.FRONT,
            SurroundSide.REAR,
        )
        val HIGHWAY_CYCLE = arrayOf(
            SurroundSide.FRONT,
            SurroundSide.FRONT,
            SurroundSide.LEFT,
            SurroundSide.FRONT,
            SurroundSide.FRONT,
            SurroundSide.RIGHT,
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
 * - [SurroundSide.LEFT] / [SurroundSide.RIGHT]: any vehicle within [BSD_WARN_M] (12 m) or at
 *   `ORANGE+` displays immediately at [WarnLevel.ORANGE]; escalates to [WarnLevel.RED] whenever
 *   the matching turn signal is ON OR the object is critically close (`<= [BSD_CRITICAL_M]` = 4 m).
 * - [SurroundSide.FRONT] / [SurroundSide.REAR]: preserves full `NONE..RED` distance/TTC ladder.
 */
internal fun evaluateSideRisk(
    side: SurroundSide,
    tracks: List<Track>,
    updatedAtMs: Long,
    signalActive: Boolean = false,
): SideRiskSummary {
    if (tracks.isEmpty()) {
        return SideRiskSummary(side = side, updatedAtMs = updatedAtMs)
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
    val isSide = side == SurroundSide.LEFT || side == SurroundSide.RIGHT
    val bsdWarningZone = isSide && (rawMaxLevel >= WarnLevel.ORANGE || closest <= BSD_WARN_M)
    val bsdCritical = isSide && (
        (bsdWarningZone && signalActive) ||
            (closest.isFinite() && closest <= BSD_CRITICAL_M)
        )
    val effectiveLevel = when {
        isSide && bsdCritical -> WarnLevel.RED
        isSide && bsdWarningZone -> WarnLevel.ORANGE
        else -> rawMaxLevel
    }
    val sorted = tracks
        .sortedWith(compareByDescending<Track> { it.warning.level.ordinal }.thenBy { it.warning.distanceM })
        .take(4)
        .map { t ->
            if (isSide) {
                val d = t.warning.distanceM
                val trackInBsd = t.warning.level >= WarnLevel.ORANGE || (d.isFinite() && d <= BSD_WARN_M)
                if (trackInBsd) {
                    val trackLevel = if (signalActive || (d.isFinite() && d <= BSD_CRITICAL_M)) {
                        WarnLevel.RED
                    } else {
                        WarnLevel.ORANGE
                    }
                    if (t.warning.level == trackLevel) t else t.copy(warning = t.warning.copy(level = trackLevel))
                } else {
                    t
                }
            } else {
                t
            }
        }
    return SideRiskSummary(
        side = side,
        level = effectiveLevel,
        closestDistanceM = closest,
        topTracks = sorted,
        updatedAtMs = updatedAtMs,
        objectCount = tracks.size,
    )
}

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
internal const val REVERSE_FRESH_MS = 3 * REVERSE_INTERVAL_MS

internal fun SideRiskSummary.isRearDanger() = side == SurroundSide.REAR && level >= WarnLevel.ORANGE

internal fun reverseAnalysisEnabled(
    reversing: Boolean, open: Boolean, angle: CameraViewAngle, mode: CameraFeedMode,
) = reversing && open && angle == CameraViewAngle.REAR && mode == CameraFeedMode.QUAD_2X2
