package com.magicpro97.za002launcher.domain.adas

import kotlin.math.roundToInt

/**
 * The four classes the warning layer draws, with the real height the depth formula uses (metres,
 * Vietnamese traffic). COCO's 90 labels fold into these; every other class is dropped, because the
 * panel only ever needs to say "người đi bộ / xe máy / ô tô con / ô tô tải".
 *
 * ponytail: fixed heights, not a per-model table - a truck that is really 4 m reads 25% too far.
 * Move [realHeightM] into Settings once the owner can tape-measure the trucks he sees daily.
 */
enum class ObjectClass(val displayName: String, val realHeightM: Float) {
    PEDESTRIAN("Người đi bộ", 1.7f),
    MOTORCYCLE("Xe máy", 1.5f),
    CAR("Ô tô con", 1.45f),
    TRUCK("Ô tô tải", 3.2f);

    companion object {
        /**
         * 0-based COCO 90-class indices emitted by `ssd-mobilenet-v1-300-int8.tflite`
         * (`TFLite_Detection_PostProcess`):
         * - 0: person -> [PEDESTRIAN]
         * - 1: bicycle -> [MOTORCYCLE] (cyclists / e-bikes on Vietnamese roads)
         * - 2: car -> [CAR]
         * - 3: motorcycle -> [MOTORCYCLE]
         * - 5: bus -> [TRUCK] (buses / minibuses / coaches)
         * - 7: truck -> [TRUCK]
         */
        internal val COCO_INDEX = mapOf(
            0 to PEDESTRIAN,
            1 to MOTORCYCLE,
            2 to CAR,
            3 to MOTORCYCLE,
            5 to TRUCK,
            7 to TRUCK,
        )
    }
}

enum class WarnLevel { NONE, YELLOW, ORANGE, RED }

/** Colour ladder of the lane overlay, independent of the warning ladder. */
enum class LaneLevel { GREEN, YELLOW, ORANGE }

/** SSD300's smallest default box is 0.07 of the input: ~21 px (Liu et al., ECCV 2016, §3.4). */
const val MIN_OBJECT_PX = 21f

/** Near-field estimate from the VF3 DVR study. Sigma is an engineering uncertainty, in metres. */
data class FisheyeEstimate(val metres: Float, val sigmaM: Float, val source: Source) {
    enum class Source { HYBRID, GROUND, ANGULAR, CSV }
}

internal enum class LaneDepartureSide { LEFT, RIGHT }

internal data class LaneDeparture(val side: LaneDepartureSide, val episodeAtMs: Long)

/** One of the 4 physical camera directions in a 2×2 quad-mosaic automotive feed. */
enum class SurroundSide {
    FRONT,
    LEFT,
    RIGHT,
    REAR,
}

/**
 * Pre-computed, immutable risk summary for one camera side, produced on the `detect` HandlerThread
 * so Compose UI reads it with zero sorting and zero heap allocations per draw frame.
 */
data class SideRiskSummary(
    val side: SurroundSide,
    val level: WarnLevel = WarnLevel.NONE,
    val closestDistanceM: Float = Float.POSITIVE_INFINITY,
    val topTracks: List<Track> = emptyList(),
    val updatedAtMs: Long = 0L,
    val objectCount: Int = topTracks.size,
    /** LEFT / RIGHT: a vehicle seen in two looks or more that is not falling back past the car. */
    val staying: Boolean = false,
    /** LEFT / RIGHT: box metres of the nearest vehicle left out as too far; null with none. */
    val farRawM: Float? = null,
) {
    val closestRoundedM: Int?
        get() = if (topTracks.any { it.warning.unmeasuredOn(side) }) {
            null // An uncalibrated rear estimate is not a measured distance.
        } else closestDistanceM.takeIf { it.isFinite() && it > 0f }?.let(::roundMetres)

    /** What the HUD prints: metres, `?` for an uncalibrated rear estimate, null with nothing to show. */
    val closestText: String?
        get() = closestRoundedM?.let(::metresText) ?: "?".takeIf { topTracks.any { it.warning.unmeasuredOn(side) } }
}

/**
 * Immutable 4-way Surround ADAS snapshot embedded inside `Frame` and published via `DetectionBus`.
 */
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

/** What [formatAdasDiagnosticLine] and [selectEmergencyAlert] read from one analysed frame. */
interface AdasFrame {
    val tracks: List<Track>
    val detectMs: Long
    val rawBoxCount: Int
    val filteredBoxCount: Int
    val maxBoxAreaFrac: Float
    val topScore: Float
    val surround: SurroundSnapshot

    /** Lane colour level; null when no lane was fitted. */
    val laneLevel: LaneLevel?

    /** Whether both lane edges were observed; null when no lane was fitted. */
    val laneHasPair: Boolean?
}
