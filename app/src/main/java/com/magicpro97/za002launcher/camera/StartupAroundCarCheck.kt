package com.magicpro97.za002launcher.camera

/**
 * State machine for **Startup Around-Car Check** (PR 2).
 *
 * When the launcher starts or the display wakes up while the VF3 is parked (`P`)
 * or moving slowly (`<= 10 km/h`), automatically opens the 360° / 3D surround view
 * so the driver can inspect obstacles around the car (with `<50cm` ultra-close
 * warning emphasis).
 *
 * Safety & Handover Guarantees:
 * - Strictly yields **immediately** to Reverse gear (`R`) or OEM 360 handover
 *   (`Stock360Handover.blocked()`).
 * - Auto-dismisses when vehicle speed exceeds `15 km/h`, when the user taps close,
 *   or when the configurable check window expires (held open while an active `<50cm`
 *   obstacle alert persists at low speed).
 */
internal enum class StartupCheckDismissReason {
    NONE,
    REVERSE_OR_OEM_HANDOVER,
    SPEED_EXCEEDED,
    USER_DISMISSED,
    TIMEOUT,
}

internal data class StartupCheckState(
    val active: Boolean = false,
    val startedAtMs: Long = 0L,
    val ultraCloseAlertActive: Boolean = false,
    val lastDismissReason: StartupCheckDismissReason = StartupCheckDismissReason.NONE,
)

internal class StartupAroundCarCheck(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    var state: StartupCheckState = StartupCheckState()
        private set

    /**
     * Called on launcher cold boot or screen-on wake event.
     * Activates only if in Park (`P`) or `speedKmh <= 10f`, and NOT in Reverse (`R`)
     * and NOT blocked by OEM 360 handover.
     */
    fun onLauncherStartOrScreenOn(
        gear: String,
        speedKmh: Float,
        nowMs: Long,
        handoverBlocked: Boolean = false,
    ): StartupCheckState {
        if (isReverse(gear) || handoverBlocked) {
            return dismiss(StartupCheckDismissReason.REVERSE_OR_OEM_HANDOVER)
        }
        val eligible = isPark(gear) || speedKmh <= TRIGGER_MAX_SPEED_KMH
        if (!eligible) return state
        state = StartupCheckState(
            active = true,
            startedAtMs = nowMs,
            ultraCloseAlertActive = false,
            lastDismissReason = StartupCheckDismissReason.NONE,
        )
        return state
    }

    /**
     * Periodic vehicle telemetry & obstacle tick.
     */
    fun onTick(
        gear: String,
        speedKmh: Float,
        nowMs: Long,
        handoverBlocked: Boolean = false,
        ultraCloseAlertActive: Boolean = false,
    ): StartupCheckState {
        if (!state.active) return state

        // 1. Absolute priority: yield immediately to Reverse gear or OEM 360 handover.
        if (isReverse(gear) || handoverBlocked) {
            return dismiss(StartupCheckDismissReason.REVERSE_OR_OEM_HANDOVER)
        }

        // 2. Auto-dismiss once driving above 15 km/h.
        if (speedKmh > DISMISS_SPEED_KMH) {
            return dismiss(StartupCheckDismissReason.SPEED_EXCEEDED)
        }

        // 3. Auto-dismiss on timeout unless an active <50cm obstacle alert is firing.
        val elapsed = nowMs - state.startedAtMs
        if (elapsed >= windowMs && !ultraCloseAlertActive) {
            return dismiss(StartupCheckDismissReason.TIMEOUT)
        }

        state = state.copy(ultraCloseAlertActive = ultraCloseAlertActive)
        return state
    }

    /** User explicitly tapped Close / Back. */
    fun onUserDismiss(): StartupCheckState {
        if (!state.active) return state
        return dismiss(StartupCheckDismissReason.USER_DISMISSED)
    }

    /** Immediate yield signal from reverse gear or Stock360Handover. */
    fun onReverseOrHandover(): StartupCheckState {
        if (!state.active) return state
        return dismiss(StartupCheckDismissReason.REVERSE_OR_OEM_HANDOVER)
    }

    private fun dismiss(reason: StartupCheckDismissReason): StartupCheckState {
        state = StartupCheckState(
            active = false,
            startedAtMs = 0L,
            ultraCloseAlertActive = false,
            lastDismissReason = reason,
        )
        return state
    }

    companion object {
        const val TRIGGER_MAX_SPEED_KMH = 10f
        const val DISMISS_SPEED_KMH = 15f
        const val DEFAULT_WINDOW_MS = 12_000L

        private fun isPark(gear: String): Boolean = gear.equals("P", ignoreCase = true)
        private fun isReverse(gear: String): Boolean = gear.equals("R", ignoreCase = true)
    }
}
