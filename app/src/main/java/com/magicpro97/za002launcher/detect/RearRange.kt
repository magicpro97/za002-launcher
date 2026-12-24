package com.magicpro97.za002launcher.detect

import android.util.Log
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.warnLevel
import com.magicpro97.za002launcher.domain.camera.CameraSlot

// ponytail: temporary ceiling from the owner's <2 m incident until a measured REAR CSV exists.
internal const val REAR_MAX_REPORT_M = 2f

internal fun Warning.rearReport(): Warning {
    if (fisheyeEstimate != null || distanceM <= REAR_MAX_REPORT_M) return this
    return copy(distanceM = REAR_MAX_REPORT_M, level = warnLevel(REAR_MAX_REPORT_M, ttcS))
}

/**
 * The ceiling applies only while [reversing]. Driving forward, a far follower must keep its own level.
 * An unknown or expired gear counts as not reversing: capping on a lost signal would hold RED on the road.
 */
internal fun List<Track>.rearReports(reversing: Boolean): List<Track> =
    if (reversing) map { it.copy(warning = it.warning.rearReport()) } else this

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
