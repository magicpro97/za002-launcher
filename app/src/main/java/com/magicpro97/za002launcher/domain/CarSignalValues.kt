package com.magicpro97.za002launcher.domain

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

/** Delay to the next mirror read; live USB frames carry the same telemetry, so the poll slows down. */
internal fun mirrorPollMs(usbLive: Boolean): Long = if (usbLive) 2_000L else 1_000L
