package com.magicpro97.za002launcher.detect

import android.util.Log
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.RED_M
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.sameVehicle
import com.magicpro97.za002launcher.domain.camera.CameraSlot

// ponytail: temporary ceiling from the owner's <2 m incident until a measured REAR CSV exists.
internal const val REAR_MAX_REPORT_M = 2f

/**
 * Red and the beep start here, in box-fit metres. REAR reads about twice the real distance: by its width in the
 * picture the parked car of 2026-12-27 (raw 7.8-9.3, red and silent for 46 s) stood about 4 m behind, and the
 * car at the bumper in DVR 07-50-30 (raw 3.0) about 1.3 m. Beyond this a vehicle is shown amber and stays silent.
 */
internal const val REAR_ALERT_RAW_M = 10f

internal fun Warning.rearReport(): Warning {
    if (fisheyeEstimate != null) return this
    val near = rawDistanceM <= REAR_ALERT_RAW_M || (ttcS ?: 9f) <= 1f
    return copy(distanceM = distanceM.coerceAtMost(REAR_MAX_REPORT_M), level = if (near) WarnLevel.RED else WarnLevel.ORANGE)
}

/**
 * The ceiling applies only while [reversing]. Driving forward, a far follower must keep its own level.
 * An unknown or expired gear counts as not reversing: capping on a lost signal would hold RED on the road.
 */
internal fun List<Track>.rearReports(reversing: Boolean): List<Track> =
    if (reversing) map { it.copy(warning = it.warning.rearReport()) } else this

/** A vehicle this wide, near the middle, is at the bumper: DVR 07-50-30 reads 0.32..0.35 frame widths. */
internal const val REAR_FILL_WIDTH = 0.30f
internal const val REAR_NEAR_HOLD_MS = 10_000L

/**
 * SSD300 loses a car that fills the picture, and the tracker drops it seconds later while it is still at
 * the bumper. While reversing, the last such vehicle stays on the report until it is seen again (a car
 * that drives off is seen getting smaller first), reverse ends, or [REAR_NEAR_HOLD_MS] passes.
 * It cannot help with a car the model never saw.
 * ponytail: width and time picked from one clip; retune with taped 0.5/1/2 m rear clips.
 */
internal class RearNearHold {
    private var last: Track? = null
    private var seenAtMs = 0L
    private var smaller = 0

    /** True when the last [update] reported a vehicle the tracker no longer has. */
    var holding = false
        private set

    fun update(tracks: List<Track>, nowMs: Long, frameWidth: Float): List<Track> {
        holding = false
        val seen = tracks.filter {
            it.consecutiveMisses == 0 &&
                (it.warning.objectClass == ObjectClass.CAR || it.warning.objectClass == ObjectClass.TRUCK)
        }
        val near = seen.filter { it.warning.fillsRear(frameWidth) }.maxByOrNull { it.warning.right - it.warning.left }
        if (near != null) {
            last = near
            seenAtMs = nowMs
            smaller = 0
            return tracks
        }
        val held = last ?: return tracks
        // One small box may be a fragment of the near car; three in a row mean it is moving away.
        if (seen.any { (it.warning.left + it.warning.right) / 2f in held.warning.left..held.warning.right }) smaller++
        if (smaller >= 3 || nowMs - seenAtMs > REAR_NEAR_HOLD_MS) {
            last = null
            return tracks
        }
        if (tracks.any { it.id == held.id || it.warning.sameVehicle(held.warning) }) return tracks
        holding = true
        return tracks + held.copy(consecutiveMisses = 1)
    }

    fun reset() {
        last = null
        smaller = 0
        holding = false
    }

    private fun Warning.fillsRear(frameWidth: Float) =
        right - left >= REAR_FILL_WIDTH * frameWidth && (left + right) / 2f in 0.25f * frameWidth..0.75f * frameWidth
}

/** Red behind the car while reversing is always heard; [rearReport] decides what is red. */
internal fun SideRiskSummary.rearBeep(): Boolean = level == WarnLevel.RED

/** Faster within about 2.4 real metres, so the driver hears the car come closer. */
internal fun SideRiskSummary.rearBeepGapMs(): Long =
    if (topTracks.any { it.warning.level == WarnLevel.RED && it.warning.rawDistanceM <= RED_M }) 800L else 1_800L

/**
 * Horizontal span of an analysis box on screen. The reverse picture is mirrored but the detector reads
 * the unmirrored camera, so the box has to be mirrored with the picture.
 */
internal fun Warning.screenSpan(imageLeft: Float, imageWidth: Float, frameWidth: Float, mirrored: Boolean): Pair<Float, Float> {
    val scale = imageWidth / frameWidth
    val from = if (mirrored) frameWidth - right else left
    return imageLeft + from * scale to imageLeft + (from + right - left) * scale
}

/**
 * Probe lines for one reverse. The normal heartbeat is off in PreviewOnly, so without these the car log
 * cannot tell "never analysed" from "analysed, saw nothing" from "saw it, box rejected".
 */
internal class ReverseAnalysisLog(private val log: (String) -> Unit) {
    private var startedAtMs = 0L
    private var lastMs = 0L
    private var active = false
    private var frames = 0
    private var held = 0
    private var worst = WarnLevel.NONE
    private val dropped = sortedMapOf<String, Int>()

    fun begin(nowMs: Long) {
        if (active) return
        active = true
        startedAtMs = nowMs
        lastMs = nowMs
        frames = 0
        held = 0
        worst = WarnLevel.NONE
        dropped.clear()
    }

    /** [stats] drains the detector counters, so it runs only when a line is written. */
    fun frame(nowMs: Long, detectMs: Long, risk: SideRiskSummary, holding: Boolean, stats: () -> String) {
        begin(nowMs)
        frames++
        if (holding) held++
        worst = maxOf(worst, risk.level)
        if (nowMs - lastMs < 2_000L) return
        lastMs = nowMs
        log("rear R frames=$frames ms=$detectMs level=${risk.level} objs=${risk.objectCount} hold=$holding lost=$dropped ssd=${stats()}")
    }

    fun drop(why: String) {
        dropped[why] = (dropped[why] ?: 0) + 1
    }

    fun end(nowMs: Long, context: String) {
        if (!active) return
        active = false
        log("rear R end ms=${nowMs - startedAtMs} frames=$frames worst=$worst held=$held lost=$dropped $context")
    }
}

internal object RearRange {
    @Volatile
    var latest = emptyList<String>()
        private set

    fun record(atMs: Long, slot: CameraSlot?, width: Int, height: Int, hits: List<Warning>) {
        val lines = buildList {
            add("rearRangeMs=$atMs frameW=$width frameH=$height slot=$slot hits=${hits.size}")
            hits.forEachIndexed { index, w ->
                val source = if (w.fisheyeEstimate == null) "pinhole" else "csv"
                add("rear[$index]=${w.objectClass} boxHpx=${w.boxHeightPx} bottomFrac=${w.bottom / height} " +
                    "centreFrac=${(w.left + w.right) / (2f * width)} pinholeM=${w.rawDistanceM} " +
                    "fitM=${w.distanceM} source=$source")
            }
        }
        latest = lines
        lines.forEach { Log.d("RearRange", it) }
    }
}
