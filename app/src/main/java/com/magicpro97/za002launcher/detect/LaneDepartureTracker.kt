package com.magicpro97.za002launcher.detect

import kotlin.math.abs

internal data class LaneDrivingSnapshot(
    val gear: String?,
    val speedKmh: Int,
    val left: Boolean,
    val right: Boolean,
    val hazard: Boolean,
    val atMs: Long,
)

internal enum class LaneDepartureSide { LEFT, RIGHT }

internal data class LaneDeparture(val side: LaneDepartureSide, val episodeAtMs: Long)

internal class LaneDepartureTracker {
    private var side: LaneDepartureSide? = null
    private var count = 0
    private var firstMs = 0L
    private var lastSampleMs = Long.MIN_VALUE
    private var lastEpisodeMs: Long? = null
    private var leftUntil = Long.MIN_VALUE
    private var rightUntil = Long.MIN_VALUE
    private var hazardUntil = Long.MIN_VALUE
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
            reset()
            return null
        }
        val direction = if (offset > 0f) LaneDepartureSide.LEFT else LaneDepartureSide.RIGHT
        if (direction != side) reset()
        if (!allowed(now, driving, enabled, direction) ||
            abs(offset) <= if (active == null) 0.40f else 0.30f
        ) {
            reset()
            return null
        }
        if (active != null) return null
        if (count == 0) firstMs = frameAtMs
        side = direction
        count = (count + 1).coerceAtMost(3)
        if (count < 3 || lastEpisodeMs?.let { now - it < COOLDOWN_MS } == true) return null
        return LaneDeparture(direction, now).also {
            active = it
            lastEpisodeMs = now
        }
    }

    private fun allowed(now: Long, driving: LaneDrivingSnapshot?, enabled: Boolean, direction: LaneDepartureSide): Boolean {
        if (!enabled || driving?.gear != "D" || now - driving.atMs !in 0 until 5_000L) return false
        if (driving.speedKmh < if (active == null) 30 else 27) return false
        return now > hazardUntil && now > when (direction) {
            LaneDepartureSide.LEFT -> leftUntil
            LaneDepartureSide.RIGHT -> rightUntil
        }
    }

    private companion object {
        const val SIGNAL_HOLD_MS = 1_000L
        const val WINDOW_MS = 2_500L
        const val COOLDOWN_MS = 5_000L
    }
}
