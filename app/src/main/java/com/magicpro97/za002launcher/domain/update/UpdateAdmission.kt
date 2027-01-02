package com.magicpro97.za002launcher.domain.update

internal const val UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000

internal data class UpdateEligibility(
    val consented: Boolean, val durableGuardClear: Boolean, val trustedSource: Boolean,
    val parked: Boolean, val internet: Boolean, val stableResources: Boolean,
    val diskRunway: Boolean, val essentialWorkClear: Boolean, val laneIdle: Boolean,
) {
    /** Listing probe still needs every non-trust gate, plus independently checked exact read grant. */
    val probePermitted: Boolean get() = consented && durableGuardClear && parked &&
        internet && stableResources && diskRunway && essentialWorkClear && laneIdle
    val permitted: Boolean get() = probePermitted && trustedSource
}

/** Elapsed time in process; reset/unknown last timestamp may not create catch-up work. */
internal fun updateCheckDue(nowMs: Long, lastMs: Long?): Boolean =
    nowMs >= 0 && (lastMs == null || lastMs >= 0 && nowMs >= lastMs && nowMs - lastMs >= UPDATE_CHECK_INTERVAL_MS)

/** Approved fixed HOME slot; measured existing controls must leave an 8dp buffer. */
internal fun updateHeaderFits(headerWidthDp: Int, leftEdgeDp: Int?, rightEdgeDp: Int?, overlay: Boolean): Boolean =
    headerWidthDp == 464 && leftEdgeDp != null && rightEdgeDp != null &&
        leftEdgeDp in 1048..1282 && rightEdgeDp in 1362..1496 && !overlay
