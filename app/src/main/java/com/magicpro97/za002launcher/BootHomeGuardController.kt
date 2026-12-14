package com.magicpro97.za002launcher

/** Protection window after BOOT_COMPLETED / ACC ON / long screen-off wake (ms). */
internal const val BOOT_GUARD_WINDOW_MS = 35_000L

/** Settle delay after external Camera "0" (`ivicar` 360 boot sweep) becomes available again. */
internal const val BOOT_GUARD_CAMERA_SETTLE_MS = 350L

/** Fallback delay when no external camera sweep is seen but `startup_navigator=1` hijacks Home. */
internal const val BOOT_GUARD_FALLBACK_DELAY_MS = 4_000L

/** Maximum 1 follow-up retry delay if `CarStatusService.startNavi()` fires right after first pull. */
internal const val BOOT_GUARD_RETRY_DELAY_MS = 1_500L

/** Minimum continuous screen-off duration (ms) before `ACTION_SCREEN_ON` counts as an ACC wake. */
internal const val BOOT_GUARD_SCREEN_OFF_MIN_MS = 15_000L

/** Vendor MCU ACC broadcast verified from decompiled `ivicar.apk` (`DaemonService.mQuickBootListener`). */
internal const val ACTION_MCU_ACC = "android.mcu.device.action.ACC"
internal const val EXTRA_ACC_STATUS = "AccStatus"

/** Car head-unit vendor settings package where `startup_navigator` can be toggled off by owner. */
internal const val CAR_SETTINGS_PACKAGE = "com.hcn.autosetting"

/** Output action emitted by [BootHomeGuardController] for the Android runtime host to execute. */
internal sealed interface BootGuardAction {
    data object None : BootGuardAction
    data class Arm(val windowTimeoutMs: Long, val fallbackDelayMs: Long) : BootGuardAction
    data class ScheduleCameraReturn(val delayMs: Long) : BootGuardAction
    data class PullHomeNow(val reason: String, val scheduleRetryMs: Long?) : BootGuardAction
    data class Disarm(val reason: String) : BootGuardAction
}

/**
 * Pure, deterministic, zero-polling state machine ensuring ZA002 Launcher returns to foreground
 * after stock `ivicar` finishes its boot-time 360 sweep (`moveTaskToBack(true)` without
 * `CATEGORY_HOME`) or when `AutoSource` (`startup_navigator = 1`) auto-launches navigation:
 *
 * - Activates ONLY when `isDefaultHome == true` and `returnHomeAfterBootEnabled == true`.
 * - Tracks external Camera `"0"` usage inside [BOOT_GUARD_WINDOW_MS] (35 s): NEVER interrupts
 *   `ivicar` while camera `"0"` is busy; waits [BOOT_GUARD_CAMERA_SETTLE_MS] (350 ms) after
 *   camera `"0"` becomes available, then pulls `CATEGORY_HOME` once (+ at most 1 retry at +1500 ms).
 * - If no external camera sweep occurs (e.g. boot sweep disabled, or already finished before
 *   callback attached), pulls `CATEGORY_HOME` once at [BOOT_GUARD_FALLBACK_DELAY_MS] (4000 ms)
 *   if Launcher is not foreground (+ at most 1 retry at +1500 ms).
 * - Disarms immediately once Launcher resumes after the boot sweep/pull, when the user manually
 *   launches any app, or when the 35 s window expires — never hijacks user-opened apps.
 */
internal class BootHomeGuardController(
    private val windowMs: Long = BOOT_GUARD_WINDOW_MS,
    private val cameraSettleMs: Long = BOOT_GUARD_CAMERA_SETTLE_MS,
    private val fallbackDelayMs: Long = BOOT_GUARD_FALLBACK_DELAY_MS,
    private val retryDelayMs: Long = BOOT_GUARD_RETRY_DELAY_MS,
    private val minScreenOffMs: Long = BOOT_GUARD_SCREEN_OFF_MIN_MS,
) {
    var armed: Boolean = false
        private set

    var externalCameraActive: Boolean = false
        private set

    var sawExternalCamera: Boolean = false
        private set

    private var windowDeadlineMs: Long = Long.MIN_VALUE
    private var pullsIssued: Int = 0
    private var screenOffSinceMs: Long = Long.MIN_VALUE

    fun onScreenOff(nowMs: Long) {
        if (screenOffSinceMs == Long.MIN_VALUE) {
            screenOffSinceMs = nowMs
        }
    }

    fun onScreenOn(
        isDefaultHome: Boolean,
        enabled: Boolean,
        nowMs: Long,
    ): BootGuardAction {
        val offSince = screenOffSinceMs
        screenOffSinceMs = Long.MIN_VALUE
        if (offSince == Long.MIN_VALUE) return BootGuardAction.None
        val elapsed = nowMs - offSince
        if (elapsed < minScreenOffMs) return BootGuardAction.None
        return onBootTrigger("screen-on-wake", isDefaultHome, enabled, nowMs)
    }

    fun onAccBroadcast(
        accOn: Boolean,
        isDefaultHome: Boolean,
        enabled: Boolean,
        nowMs: Long,
    ): BootGuardAction {
        if (!accOn) {
            screenOffSinceMs = nowMs
            return if (armed) disarmInternal("acc-off") else BootGuardAction.None
        }
        screenOffSinceMs = Long.MIN_VALUE
        return onBootTrigger("acc-on", isDefaultHome, enabled, nowMs)
    }

    fun onBootTrigger(
        trigger: String,
        isDefaultHome: Boolean,
        enabled: Boolean,
        nowMs: Long,
    ): BootGuardAction {
        if (!isDefaultHome || !enabled) {
            return if (armed) disarmInternal("trigger-blocked-$trigger") else BootGuardAction.None
        }
        armed = true
        externalCameraActive = false
        sawExternalCamera = false
        pullsIssued = 0
        windowDeadlineMs = nowMs + windowMs
        return BootGuardAction.Arm(windowTimeoutMs = windowMs, fallbackDelayMs = fallbackDelayMs)
    }

    fun onCameraUnavailable(
        cameraId: String,
        launcherOwnsCamera: Boolean,
        nowMs: Long,
    ): BootGuardAction {
        if (!armed || cameraId != "0") return BootGuardAction.None
        if (nowMs > windowDeadlineMs) return disarmInternal("window-expired")
        if (!launcherOwnsCamera) {
            externalCameraActive = true
            sawExternalCamera = true
        }
        return BootGuardAction.None
    }

    fun onCameraAvailable(
        cameraId: String,
        nowMs: Long,
    ): BootGuardAction {
        if (!armed || cameraId != "0" || !externalCameraActive) return BootGuardAction.None
        externalCameraActive = false
        if (nowMs > windowDeadlineMs) return disarmInternal("window-expired")
        return BootGuardAction.ScheduleCameraReturn(cameraSettleMs)
    }

    fun onCameraSettleTimer(
        isLauncherForeground: Boolean,
        isDefaultHome: Boolean,
        enabled: Boolean,
        nowMs: Long,
    ): BootGuardAction {
        if (!armed) return BootGuardAction.None
        if (externalCameraActive) return BootGuardAction.None
        if (!isDefaultHome || !enabled || nowMs > windowDeadlineMs) {
            return disarmInternal("settle-cancelled")
        }
        if (isLauncherForeground) {
            return disarmInternal("already-foreground-after-cam")
        }
        if (pullsIssued > 0) return BootGuardAction.None
        pullsIssued = 1
        return BootGuardAction.PullHomeNow(reason = "after-360-cam", scheduleRetryMs = retryDelayMs)
    }

    fun onFallbackTimer(
        isLauncherForeground: Boolean,
        isDefaultHome: Boolean,
        enabled: Boolean,
        nowMs: Long,
    ): BootGuardAction {
        if (!armed) return BootGuardAction.None
        if (externalCameraActive || sawExternalCamera || pullsIssued > 0) return BootGuardAction.None
        if (!isDefaultHome || !enabled || nowMs > windowDeadlineMs) {
            return disarmInternal("fallback-cancelled")
        }
        if (isLauncherForeground) {
            return disarmInternal("already-foreground-fallback")
        }
        pullsIssued = 1
        return BootGuardAction.PullHomeNow(reason = "boot-fallback-4s", scheduleRetryMs = retryDelayMs)
    }

    fun onRetryTimer(
        isLauncherForeground: Boolean,
        isDefaultHome: Boolean,
        enabled: Boolean,
        nowMs: Long,
    ): BootGuardAction {
        if (!armed) return BootGuardAction.None
        if (externalCameraActive) return BootGuardAction.None
        if (!isDefaultHome || !enabled || nowMs > windowDeadlineMs) {
            return disarmInternal("retry-cancelled")
        }
        if (isLauncherForeground) {
            return disarmInternal("foreground-before-retry")
        }
        if (pullsIssued == 1) {
            pullsIssued = 2
            armed = false
            externalCameraActive = false
            windowDeadlineMs = Long.MIN_VALUE
            return BootGuardAction.PullHomeNow(reason = "boot-retry-1.5s", scheduleRetryMs = null)
        }
        return disarmInternal("retry-exhausted")
    }

    fun onLauncherResumed(): BootGuardAction {
        if (!armed) return BootGuardAction.None
        if ((sawExternalCamera && !externalCameraActive) || pullsIssued > 0) {
            return disarmInternal("launcher-resumed")
        }
        return BootGuardAction.None
    }

    fun onUserOpenedApp(): BootGuardAction {
        if (!armed) return BootGuardAction.None
        return disarmInternal("user-opened-app")
    }

    fun onWindowExpired(): BootGuardAction {
        if (!armed) return BootGuardAction.None
        return disarmInternal("window-expired")
    }

    fun onEnabledChanged(enabled: Boolean): BootGuardAction {
        if (!enabled && armed) {
            return disarmInternal("disabled-by-setting")
        }
        return BootGuardAction.None
    }

    private fun disarmInternal(reason: String): BootGuardAction.Disarm {
        armed = false
        externalCameraActive = false
        sawExternalCamera = false
        pullsIssued = 0
        windowDeadlineMs = Long.MIN_VALUE
        return BootGuardAction.Disarm(reason)
    }
}
