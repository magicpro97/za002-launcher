package com.magicpro97.za002launcher.data.network

/** Integer dp measurements, rounded conservatively by caller. */
internal data class NetworkHeaderLayout(
    val clockStart: Int,
    val clockWidth: Int,
    val wifiStart: Int,
    val mobileStart: Int,
    val airplaneStart: Int,
    val bellStart: Int,
    val bellWidth: Int,
)

/**
 * v5 fixed slots: group admission only when freshly parked; when capability is revoked
 * during unconfirmed park, reserve the same group even if there are no visible controls.
 * Null means the unchanged legacy row. This is layout policy, not write authorization.
 */
internal fun networkHeaderLayout(
    stripWidth: Int,
    measuredBellWidth: Int,
    measuredClockWidth: Int,
    wifiAvailable: Boolean,
    mobileAvailable: Boolean,
    freshlyParked: Boolean,
    previouslyReserved: Boolean,
): NetworkHeaderLayout? {
    val anyAvailable = wifiAvailable || mobileAvailable
    val reserve = if (freshlyParked) anyAvailable else previouslyReserved
    if (!reserve || measuredBellWidth < 64 || measuredClockWidth < 0) return null
    val clockWidth = stripWidth - 16 - 3 * 64 - 4 * 8 - measuredBellWidth
    if (clockWidth < measuredClockWidth) return null
    val wifiStart = 8 + clockWidth + 8
    return NetworkHeaderLayout(8, clockWidth, wifiStart, wifiStart + 72,
        wifiStart + 144, wifiStart + 216, measuredBellWidth)
}
