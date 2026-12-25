package com.magicpro97.za002launcher.domain.speed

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

/** How long both speed tiles keep the last reading after both sources go quiet. */
internal const val SPEED_HOLD_MS = 10_000L

/**
 * The one speed both tiles read: CAN wins, GPS is only the fallback, and the last number stays for
 * [holdMs] after it was last heard, then the tiles draw nothing - never a fabricated 0.
 *
 * Pure: the caller passes the clock, so the hold rule is unit-tested without an Android runtime.
 */
internal class SpeedHold(private val holdMs: Long = SPEED_HOLD_MS) {
    private var last: Int? = null
    private var lastAtMs = 0L

    val expiresAtMs: Long get() = lastAtMs + holdMs

    /**
     * Feed the newest CAN/GPS pair at [nowMs]; returns the number to render now. A steady number is not fed again,
     * so [heardAtMs] says when the number shown, or the last one once both are gone, was really received.
     */
    fun sample(can: Int?, gps: Int?, nowMs: Long, heardAtMs: Long? = null): Int? {
        val live = can ?: gps
        if (live != null) last = live
        lastAtMs = if (live != null) heardAtMs ?: nowMs else maxOf(lastAtMs, heardAtMs ?: 0L)
        return display(nowMs)
    }

    /** The number to render at [nowMs]; null once the held value is older than the hold window. */
    fun display(nowMs: Long): Int? = last?.takeIf { nowMs - lastAtMs <= holdMs }
}

/** Speed for ADAS ranges and scheduling: USB, then the mirror. Never GPS and never a held number. */
internal inline fun adasSpeed(usb: Int?, mirror: () -> Int?): Int? = usb ?: mirror()
