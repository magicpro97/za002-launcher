package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.Warning
import kotlin.math.abs

/**
 * "Xe trước đã đi": standing in D or N behind a vehicle that then really drives off. It reads only boxes seen in
 * that very look, never held tracks, so a lost or blinking box cannot look like a departure. One reminder per
 * stop. It says nothing about whether the road is clear.
 * ponytail: sizes and times are chosen, not measured; no recorded clip shows a lead vehicle leaving.
 */
internal class LeadDeparture(private val log: (String) -> Unit) {
    private class Look(val atMs: Long, val height: Float, val centre: Float, val bottom: Float, val rawM: Float)

    private var standingSinceMs: Long? = null
    private var reminded = false
    private val still = ArrayDeque<Look>()
    private val away = ArrayList<Look>()
    private var baseline = 0f

    /** Standing behind a vehicle that has not been reported yet: worth more front looks. */
    val watching: Boolean get() = !reminded && (still.isNotEmpty() || away.isNotEmpty())

    /** The car moved, changed gear or lost its data. Called between looks too, so rolling off cancels at once. */
    fun refresh(nowMs: Long, driving: LaneDrivingSnapshot?, reversing: Boolean) {
        val why = when {
            driving == null || nowMs - driving.atMs !in 0L..FRESH_MS -> "stale"
            reversing || driving.gear != "D" && driving.gear != "N" -> "gear"
            driving.speedKmh > 0 -> "moved"
            else -> null
        }
        if (why == null) {
            if (standingSinceMs == null) standingSinceMs = nowMs
            return
        }
        cancel(why, nowMs)
        standingSinceMs = null
        if (why != "stale") reminded = false
    }

    /** One FRONT look. True when the driver should be told now. */
    fun look(nowMs: Long, boxes: List<Warning>, frameWidth: Float): Boolean {
        if (standingSinceMs == null || reminded) return false
        val last = away.lastOrNull() ?: still.lastOrNull()
        if (last != null && nowMs - last.atMs > LOST_MS) {
            cancel("lost", nowMs)
            return false
        }
        val lead = if (last == null) {
            boxes.filter { it.fourWheels && abs(it.centre(frameWidth)) <= START_CENTRE && it.rawDistanceM <= START_RAW_M }
                .minByOrNull { it.rawDistanceM }
        } else {
            boxes.filter { it.fourWheels && abs(it.centre(frameWidth) - last.centre) <= STEP_CENTRE &&
                (it.bottom - it.top) / last.height in 0.35f..1.45f }
                .minByOrNull { abs(it.centre(frameWidth) - last.centre) }
        } ?: return false
        val now = Look(nowMs, lead.bottom - lead.top, lead.centre(frameWidth), lead.bottom, lead.rawDistanceM)
        if (abs(now.centre) > KEEP_CENTRE) {
            cancel("aside", nowMs)
            return false
        }
        val armed = still.size >= 3 && (away.isNotEmpty() || still.last().atMs - still.first().atMs >= STILL_MS)
        if (!armed || now.height > AWAY * baseline) {
            if (away.isNotEmpty()) cancel("stayed", nowMs)
            // A vehicle still rolling up is not standing yet: start again from its present size.
            if (still.isNotEmpty() && now.height / still.first().height !in 0.75f..1.33f) still.clear()
            still += now
            while (still.size > 3 && nowMs - still.first().atMs > 2 * STILL_MS) still.removeFirst()
            baseline = still.map { it.height }.sorted()[still.size / 2]
            return false
        }
        // Growing again is a vehicle coming back, or two vehicles taken for one.
        if (away.isNotEmpty() && now.height > away.last().height * 1.12f) {
            cancel("back", nowMs)
            return false
        }
        away += now
        val gone = away.size >= 3 && now.height <= GONE * baseline && now.height < away.first().height
        if (!gone || nowMs - away.first().atMs < WAIT_MS) return false
        if (nowMs - away.first().atMs > LATE_MS) {
            cancel("late", nowMs)
            return false
        }
        val blocker = boxes.firstOrNull {
            it !== lead && abs(it.centre(frameWidth)) <= KEEP_CENTRE && it.bottom > now.bottom + 2f
        }
        if (blocker != null) {
            if (!blockedLogged) log("lead hold why=blocked by=${blocker.objectClass} rawM=${"%.1f".format(blocker.rawDistanceM)}")
            blockedLogged = true
            return false
        }
        log("lead reminded waitMs=${nowMs - away.first().atMs} looks=${away.size} " +
            "rawM=${"%.1f".format(still.last().rawM)}->${"%.1f".format(now.rawM)} stoodMs=${nowMs - (standingSinceMs ?: nowMs)}")
        reminded = true
        clear()
        return true
    }

    fun reset() {
        clear()
        standingSinceMs = null
        reminded = false
    }

    private var blockedLogged = false

    /** Logged only once there was a standing vehicle to watch, so passing traffic does not fill the log. */
    private fun cancel(why: String, nowMs: Long) {
        if (away.isNotEmpty() || still.size >= 3) {
            log("lead cancel why=$why leaving=${away.size} rawM=${"%.1f".format((away.lastOrNull() ?: still.last()).rawM)} " +
                "stoodMs=${standingSinceMs?.let { nowMs - it }}")
        }
        clear()
    }

    private fun clear() {
        still.clear()
        away.clear()
        baseline = 0f
        blockedLogged = false
    }

    private val Warning.fourWheels get() = objectClass == ObjectClass.CAR || objectClass == ObjectClass.TRUCK
    private fun Warning.centre(width: Float) = (left + right) / (2f * width) - 0.5f

    private companion object {
        const val FRESH_MS = 1_500L
        const val STILL_MS = 3_000L
        const val WAIT_MS = 2_000L
        const val LATE_MS = 7_000L
        const val LOST_MS = 3_000L
        /** Box height against the standing one: leaving under [AWAY], really gone under [GONE] (half again as far). */
        const val AWAY = 0.85f
        const val GONE = 0.65f
        const val START_CENTRE = 0.12f
        const val STEP_CENTRE = 0.08f
        const val KEEP_CENTRE = 0.17f
        /** Box-fit metres; the owner's tape puts 17 at 5-6 real metres. */
        const val START_RAW_M = 18f
    }
}
