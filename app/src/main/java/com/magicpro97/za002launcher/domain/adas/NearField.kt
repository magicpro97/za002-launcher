package com.magicpro97.za002launcher.domain.adas

/**
 * Near-field channel from the VF3 USB CAN type-3 frame's radar bytes, separate from SSD [Warning]s:
 * no box, no distance, no track, no [warnLevel]. See docs/adas-near-field-plan.md (option B).
 *
 * ponytail: UNVERIFIED on the car. The layout is copied from the vendor `XZM_VF3_Decoder.readRadarInfo`
 * (payload b4 -> FrontRadarWindow, b5 -> CanRadarVedioWindow, 4 sensors x 2 bits); every frame logged
 * so far reads 0. Re-check bits and banks against a raw log with an obstacle before trusting it.
 */
const val NEAR_FIELD_MAX_KMH = 10f
const val NEAR_FIELD_CONFIRM_FRAMES = 3
const val NEAR_FIELD_RELEASE_MS = 1_000L

/** Sensors reporting an obstacle, one bit each: bit 0 left, 1 mid-left, 2 mid-right, 3 right. */
data class NearField(val front: Int = 0, val rear: Int = 0) {
    val frontNear: Boolean get() = front != 0
    val rearNear: Boolean get() = rear != 0

    companion object {
        val NONE = NearField()
    }
}

/** One radar byte -> 4-bit sensor mask. Each 2-bit field (bits 0-1 .. 6-7) is "obstacle" when non-zero. */
fun radarSensorMask(radarByte: Int): Int {
    var mask = 0
    for (sensor in 0 until 4) {
        if ((radarByte ushr (2 * sensor)) and 0x3 != 0) mask = mask or (1 shl sensor)
    }
    return mask
}

/** R or P at any speed, otherwise (D, N, unknown) only at or below [NEAR_FIELD_MAX_KMH]. */
fun nearFieldActive(gear: String?, speedKmh: Int): Boolean =
    gear == "R" || gear == "P" || speedKmh <= NEAR_FIELD_MAX_KMH

/**
 * Per-bank debounce at the ~11 Hz CAN rate: on after [NEAR_FIELD_CONFIRM_FRAMES] consecutive non-zero
 * frames, off once no sensor has fired for [NEAR_FIELD_RELEASE_MS], and off at once outside [nearFieldActive].
 */
class NearFieldGate {
    private class Bank {
        var streak = 0
        var lastSeenMs = 0L
        var shown = 0

        fun update(mask: Int, nowMs: Long): Int {
            if (mask != 0) {
                streak++
                lastSeenMs = nowMs
                if (streak >= NEAR_FIELD_CONFIRM_FRAMES) shown = mask
            } else {
                streak = 0
                if (shown != 0 && nowMs - lastSeenMs >= NEAR_FIELD_RELEASE_MS) shown = 0
            }
            return shown
        }

        fun reset() {
            streak = 0
            shown = 0
        }
    }

    private val front = Bank()
    private val rear = Bank()

    fun update(b4: Int, b5: Int, gear: String?, speedKmh: Int, nowMs: Long): NearField {
        if (!nearFieldActive(gear, speedKmh)) {
            reset()
            return NearField.NONE
        }
        return NearField(front.update(radarSensorMask(b4), nowMs), rear.update(radarSensorMask(b5), nowMs))
    }

    fun reset() {
        front.reset()
        rear.reset()
    }
}
