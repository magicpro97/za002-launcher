package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.TRUCK_WIDTH_M
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.byWidth
import com.magicpro97.za002launcher.domain.adas.fitNearTruck
import com.magicpro97.za002launcher.domain.adas.metresText
import com.magicpro97.za002launcher.domain.adas.sameVehicle
import com.magicpro97.za002launcher.domain.adas.warnLevel
import kotlin.math.abs
import kotlin.math.hypot

/** How the metres on screen were worked out; the car log names it next to every number the driver saw. */
internal enum class RangeBy { HEIGHT, WIDTH, PERSON, FISHEYE, HOLD }

private const val CAR_WIDTH_M = 1.7f

/** A box this wide for its height is a slice of a car, not all of it, so its height says nothing. */
private const val SLICE_ASPECT = 2f

private val Warning.slice get() = right - left >= SLICE_ASPECT * (bottom - top)
private val Warning.fourWheels get() = objectClass == ObjectClass.CAR || objectClass == ObjectClass.TRUCK

/**
 * Metres to show in FRONT. The warning levels and TTC keep [Warning.distanceM].
 * People and motorcycles have no taped point: the line follows the lens model, where a person 1 m ahead is cut
 * by the top of the tile and reads raw 2.8.
 */
internal fun Warning.frontMetres(): Pair<Float, RangeBy> = when {
    fisheyeEstimate != null -> distanceM to RangeBy.FISHEYE
    objectClass == ObjectClass.TRUCK -> distanceM to if (rawDistanceM > byWidth(TRUCK_WIDTH_M)) RangeBy.WIDTH else RangeBy.HEIGHT
    objectClass == ObjectClass.CAR -> {
        val wide = if (slice) byWidth(CAR_WIDTH_M) else Float.POSITIVE_INFINITY
        if (wide < distanceM) wide to RangeBy.WIDTH else distanceM to RangeBy.HEIGHT
    }
    else -> minOf(0.65f * distanceM, 0.8f * (distanceM - 1.4f)).coerceAtLeast(1f) to RangeBy.PERSON
}

/**
 * Side box metres -> real metres, from vehicles whose distance the wheels give (DVR 13-44-34, 17-08-05, 11-06-48):
 * read 3.2-4 at 2.5 m, 5.2 at 3 m, 4.5-5.6 at 4 m, 7.4-8.9 at 5 m. Good to about 20 %.
 */
private const val SIDE_CAR_SCALE = 0.65f

/** Mirror camera pose fitted on the same clips: both wheels on the ground, 2.7 m apart. */
private val sideLens by lazy { Vf3Fisheye(pitchDeg = 50.0, heightM = 1.05) }

/**
 * Real metres from the car's side. A truck's roof is above the picture and a rider's box leaves out the motorcycle,
 * so for all but cars it is where the box meets the ground.
 */
internal fun Warning.sideMetres(): Float {
    val ground = if (objectClass == ObjectClass.CAR) null else sideLens.groundPoint(
        (left + right) / (2.0 * CAMERA_DETECT_W), bottom.toDouble() / CAMERA_DETECT_H,
    )
    // The car itself reaches about 1.5 m to either side of its mirrors.
    return if (ground == null) SIDE_CAR_SCALE * distanceM
    else hypot((abs(ground.x) - 1.5).coerceAtLeast(0.0), ground.y).toFloat()
}

/**
 * SSD loses a car nearer than about 2 m in FRONT, a van already at 3 m, or finds only a slice of it. While the car that came near is still
 * there, "<2m" stays on the screen instead of the last number or the slice's. It ends when that car is seen getting
 * smaller in three looks, when the own car drives off, or after [HOLD_MS]; then nothing is shown.
 * It cannot help with a car the model never saw coming.
 */
internal class FrontNearHold {
    private var last: Track? = null
    private var seenAtMs = 0L
    private var smaller = 0
    private var stood = false

    /** Tracks with [Warning.distanceM] in metres to show, and how each was worked out. */
    fun update(tracks: List<Track>, nowMs: Long, frameWidth: Float, speedKmh: Float?): List<Pair<Track, RangeBy>> {
        val shown = tracks.map { t -> t.warning.frontMetres().let { (m, by) -> t.copy(warning = t.warning.copy(distanceM = m)) to by } }
        val near = shown.map { it.first }.filter {
            val w = it.warning
            it.consecutiveMisses == 0 && w.fourWheels && !w.slice && w.right - w.left >= NEAR_WIDTH * frameWidth &&
                abs((w.left + w.right) / (2f * frameWidth) - 0.5f) <= 0.15f
        }.maxByOrNull { it.warning.right - it.warning.left }
        val held = last
        if (near != null && (held == null || near.height >= 0.85f * held.height)) {
            // A car that stands still or leaves is not one that will soon be too near to see.
            last = near.takeIf { it.closingMps > 0.3f || held != null }
            seenAtMs = nowMs
            smaller = 0
            stood = false
            return shown
        }
        if (held == null) return shown
        if (speedKmh != null && speedKmh < 1f) stood = true
        if (tracks.any { it.consecutiveMisses == 0 && !it.warning.slice && it.warning.sameVehicle(held.warning) }) smaller++
        if (smaller >= 3 || nowMs - seenAtMs > HOLD_MS || speedKmh != null && speedKmh > (if (stood) 3f else 20f)) {
            reset()
            return shown
        }
        val others = shown.filterNot { it.first.id != held.id && it.first.warning.sameVehicle(held.warning) }
        if (nowMs - seenAtMs < LOST_MS) return others
        val hold = held.copy(
            warning = held.warning.copy(distanceM = 1f, level = warnLevel(1f), ttcS = null, blind = false),
            closingMps = 0f, hold = 0.6f, consecutiveMisses = 1,
        )
        return others.filterNot { it.first.id == held.id } + (hold to RangeBy.HOLD)
    }

    fun reset() {
        last = null
        smaller = 0
        stood = false
    }

    private val Track.height get() = warning.bottom - warning.top

    private companion object {
        /** 50 of 320 px: a car at about 3 m, a van at 3.6 m. */
        const val NEAR_WIDTH = 0.155f
        const val LOST_MS = 700L
        const val HOLD_MS = 10_000L
    }
}

/** What the driver was shown in FRONT and which side vehicles were left out as too far, for one line in ten seconds. */
internal class ShownStats {
    private class Seen(var n: Int, var last: String)

    private val front = LinkedHashMap<String, Seen>()
    private val far = sortedMapOf<String, Pair<Int, Float>>()

    fun front(tracks: List<Pair<Track, RangeBy>>) {
        val (t, by) = tracks.minByOrNull { it.first.warning.distanceM } ?: return
        val w = t.warning
        val seen = front.getOrPut("${w.objectClass}/$by/${metresText(w.distanceM)}") { Seen(0, "") }
        seen.n++
        seen.last = "raw=${"%.1f".format(w.rawDistanceM)}@${w.left.toInt()},${w.top.toInt()}," +
            "${(w.right - w.left).toInt()}x${(w.bottom - w.top).toInt()}"
    }

    fun far(side: String, rawM: Float) {
        val old = far[side]
        far[side] = (old?.first ?: 0) + 1 to minOf(old?.second ?: rawM, rawM)
    }

    fun drain(): String {
        val f = front.entries.sortedByDescending { it.value.n }.take(6).joinToString(" ") { "${it.key}=${it.value.n}(${it.value.last})" }
        val s = far.entries.joinToString(" ") { "${it.key}=${it.value.first}/raw${"%.1f".format(it.value.second)}" }
        front.clear()
        far.clear()
        return "front ${f.ifEmpty { "-" }} sideFar ${s.ifEmpty { "-" }}"
    }
}
