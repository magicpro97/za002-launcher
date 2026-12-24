package com.magicpro97.za002launcher.domain

import java.util.Locale

/**
 * Pure gate for `Settings.System["car_speed_value"]`: on ZA002 + VF3, `AutoCan` seeds
 * `car_speed_value=0` with `car_speed_show=0` and never updates it, which used to lock the
 * speedometer to 0 and prevent GPS fallback from ever running. Treat a static `0` with
 * `speedShow == 0` as absent (`null`), while any positive CAN speed always wins.
 */
internal fun resolveCanSpeed(rawSpeed: Int?, speedShow: Int?): Int? {
    if (rawSpeed == null || rawSpeed < 0) return null
    if (rawSpeed == 0 && speedShow == 0) return null
    return rawSpeed
}

/**
 * AutoCan's gear code as the vendor's own `Util.setGear` prints it: -1 is its "invaluable" (no
 * reading), 0 N, 100 D, 101 P, 102 R, 103 S, 104 L, and 1..10 the manual gear number itself.
 */
internal fun gearText(raw: Int): String? = when (raw) {
    -1 -> null
    0 -> "N"
    100 -> "D"
    101 -> "P"
    102 -> "R"
    103 -> "S"
    104 -> "L"
    else -> raw.toString()
}

internal fun tempText(num: String?, value: Float): String? =
    num?.trim()?.takeIf { it.isNotEmpty() } ?: value.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f", it) }

/** Null lets the receiver continue looking through the remaining broadcast extras. */
internal fun mcuFlag(value: Any?): Boolean? = when (value) {
    is Boolean -> value
    is Int -> value != 0
    is String -> when (value.trim().lowercase()) {
        "1", "true", "on" -> true
        "0", "false", "off" -> false
        else -> null
    }
    else -> null
}

/** Battery percent: the vendor's settings mirror wins, then the MCU, then the scraped screen. */
internal fun batteryReading(settings: Int?, mcu: Int?, accessibility: Int?): Int? = settings ?: mcu ?: accessibility

/** Delay to the next mirror read; live USB frames carry the same telemetry, so the poll slows down. */
internal fun mirrorPollMs(usbLive: Boolean): Long = if (usbLive) 2_000L else 1_000L
