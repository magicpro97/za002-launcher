package com.magicpro97.za002launcher.domain

enum class DrivingState { PARKED, IDLING, MOVING }

/** Silence window (ms) after which USB CAN is considered stale so Settings/GPS fallbacks resume. */
internal const val USB_CAN_STALE_TIMEOUT_MS = 5_000L

// Provisional optional-audio freshness bound, not a measured cadence.
internal const val PARK_READY_MAX_AGE_MS = 500L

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
    val parkGeneration: Long = 0L,
    val parkReadyObserved: Boolean = false,
    val readyParkGeneration: Long = 0L,
    val quadSinceMs: Long = -1L,
    val quietParkSinceMs: Long = -1L,
)

internal fun DrivingSample?.drivingState(now: Long, reverse: Boolean, fallbackSpeed: Int? = null): DrivingState {
    val fresh = this?.takeIf { now - it.atMs in 0 until USB_CAN_STALE_TIMEOUT_MS }
    if ((fresh?.speedKmh ?: fallbackSpeed ?: 0) > 0) return DrivingState.MOVING
    return if (!reverse && fresh?.parkedConfirmed == true && fresh.gear == "P") DrivingState.PARKED
    else DrivingState.IDLING
}
