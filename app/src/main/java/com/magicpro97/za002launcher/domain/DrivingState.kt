package com.magicpro97.za002launcher.domain

enum class DrivingState { PARKED, IDLING, MOVING }

/** Silence window (ms) after which USB CAN is considered stale so Settings/GPS fallbacks resume. */
internal const val USB_CAN_STALE_TIMEOUT_MS = 5_000L

/** Returns true when no USB CAN frame has arrived within [staleMs] of [nowMs]. */
internal fun isUsbCanFrameStale(
    lastFrameAtMs: Long,
    nowMs: Long,
    staleMs: Long = USB_CAN_STALE_TIMEOUT_MS,
): Boolean = lastFrameAtMs > 0L && nowMs - lastFrameAtMs >= staleMs

internal data class DrivingSample(
    val gear: String?,
    val speedKmh: Int,
    val parkedConfirmed: Boolean,
    val atMs: Long,
)

internal fun DrivingSample?.drivingState(now: Long, reverse: Boolean, fallbackSpeed: Int? = null): DrivingState {
    val fresh = this?.takeIf { now - it.atMs in 0 until USB_CAN_STALE_TIMEOUT_MS }
    if ((fresh?.speedKmh ?: fallbackSpeed ?: 0) > 0) return DrivingState.MOVING
    return if (!reverse && fresh?.parkedConfirmed == true && fresh.gear == "P") DrivingState.PARKED
    else DrivingState.IDLING
}

/** How long both speed tiles keep the last reading after both sources go quiet. */
internal const val SPEED_HOLD_MS = 10_000L

/**
 * The one speed both tiles read: CAN wins, GPS is only the fallback, and the last number stays for
 * [holdMs] after both sources go quiet, then the tiles draw nothing - never a fabricated 0.
 *
 * Pure: the caller passes the clock, so the hold rule is unit-tested without an Android runtime.
 */
internal class SpeedHold(private val holdMs: Long = SPEED_HOLD_MS) {
    private var last: Int? = null
    private var lastAtMs = 0L

    /** Feed the newest CAN/GPS pair at [nowMs]; returns the number to render now. */
    fun sample(can: Int?, gps: Int?, nowMs: Long): Int? {
        (can ?: gps)?.let {
            last = it
            lastAtMs = nowMs
        }
        return display(nowMs)
    }

    /** The number to render at [nowMs]; null once the held value is older than the hold window. */
    fun display(nowMs: Long): Int? = last?.takeIf { nowMs - lastAtMs <= holdMs }
}
