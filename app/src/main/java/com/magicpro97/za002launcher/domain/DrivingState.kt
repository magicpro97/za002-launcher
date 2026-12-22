package com.magicpro97.za002launcher.domain

import com.magicpro97.za002launcher.USB_CAN_STALE_TIMEOUT_MS

enum class DrivingState { PARKED, IDLING, MOVING }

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
