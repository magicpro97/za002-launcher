package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LaneDeparture
import com.magicpro97.za002launcher.domain.adas.LaneDepartureSide
import com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot
import kotlin.math.abs

internal class LaneDepartureTracker {
    private var side: LaneDepartureSide? = null
    private var count = 0
    private var firstMs = 0L
    private var lastSampleMs = Long.MIN_VALUE
    private var lastEpisodeMs: Long? = null
    private var leftUntil = Long.MIN_VALUE
    private var rightUntil = Long.MIN_VALUE
    private var hazardUntil = Long.MIN_VALUE
    val stats = LaneStats()
    var active: LaneDeparture? = null
        private set

    fun reset() {
        side = null
        count = 0
        active = null
    }

    fun refresh(now: Long, driving: LaneDrivingSnapshot?, enabled: Boolean) {
        if (driving != null) {
            if (driving.left) leftUntil = driving.atMs + SIGNAL_HOLD_MS
            if (driving.right) rightUntil = driving.atMs + SIGNAL_HOLD_MS
            if (driving.hazard || (driving.left && driving.right)) hazardUntil = driving.atMs + SIGNAL_HOLD_MS
        }
        val current = side ?: return
        if (!allowed(now, driving, enabled, current) || now - lastSampleMs > WINDOW_MS ||
            (active == null && now - firstMs > WINDOW_MS)
        ) reset()
    }

    fun sample(
        now: Long,
        frameAtMs: Long,
        offset: Float?,
        driving: LaneDrivingSnapshot?,
        enabled: Boolean,
    ): LaneDeparture? {
        refresh(now, driving, enabled)
        if (frameAtMs <= lastSampleMs) return null
        lastSampleMs = frameAtMs
        if (offset == null || !offset.isFinite() || now - frameAtMs > WINDOW_MS) {
            stats.note(if (offset == null || !offset.isFinite()) "noLane" else "late")
            // Three samples in WINDOW_MS, not three in a row: on the car a lane is read in one look of five, and
            // a single miss threw away two good samples. A lane that is really lost ends in refresh().
            if (active != null) reset()
            return null
        }
        stats.offset(offset)
        val direction = if (offset > 0f) LaneDepartureSide.LEFT else LaneDepartureSide.RIGHT
        if (direction != side) reset()
        val blocked = blockedBy(now, driving, enabled, direction)
        if (blocked != null || abs(offset) <= if (active == null) 0.40f else 0.30f) {
            stats.note(blocked ?: "inLane")
            reset()
            return null
        }
        if (active != null) return null
        if (count == 0) firstMs = frameAtMs
        side = direction
        count = (count + 1).coerceAtMost(3)
        if (count < 3 || lastEpisodeMs?.let { now - it < COOLDOWN_MS } == true) {
            stats.note(if (count < 3) "few" else "cooldown")
            return null
        }
        stats.note("warned")
        return LaneDeparture(direction, now).also {
            active = it
            lastEpisodeMs = now
        }
    }

    private fun allowed(now: Long, driving: LaneDrivingSnapshot?, enabled: Boolean, direction: LaneDepartureSide): Boolean =
        blockedBy(now, driving, enabled, direction) == null

    private fun blockedBy(now: Long, driving: LaneDrivingSnapshot?, enabled: Boolean, direction: LaneDepartureSide): String? {
        val signalUntil = when (direction) {
            LaneDepartureSide.LEFT -> leftUntil
            LaneDepartureSide.RIGHT -> rightUntil
        }
        return when {
            !enabled -> "off"
            driving == null || now - driving.atMs !in 0 until 5_000L -> "staleUsb"
            driving.gear != "D" -> "gear"
            driving.speedKmh < (if (active == null) 30 else 27) -> "slow"
            now <= hazardUntil || now <= signalUntil -> "signal"
            else -> null
        }
    }

    private companion object {
        const val SIGNAL_HOLD_MS = 1_000L
        const val WINDOW_MS = 2_500L
        const val COOLDOWN_MS = 5_000L
    }
}

/** Why no lane warning was given, one count per front look, for one log line in ten seconds. */
internal class LaneStats {
    private val why = LinkedHashMap<String, Int>()
    private var largest = 0f

    fun note(reason: String) {
        why.merge(reason, 1, Int::plus)
    }

    fun offset(value: Float) {
        if (abs(value) > abs(largest)) largest = value
    }

    fun drain(): String = (why.entries.joinToString(" ") { "${it.key}=${it.value}" }.ifEmpty { "none" } +
        " maxOff=${"%.2f".format(largest)}").also {
        why.clear()
        largest = 0f
    }
}
