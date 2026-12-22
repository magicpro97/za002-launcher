package com.magicpro97.za002launcher.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BootHomeGuardControllerTest {

    @Test
    fun externalCameraSweepIsNeverInterruptedThenPullsHomeAfter350msWithMaxOneRetry() {
        val ctrl = BootHomeGuardController()

        // 1. ACC ON arms the 75s window with a 4000ms fallback timer.
        val arm = ctrl.onAccBroadcast(accOn = true, isDefaultHome = true, enabled = true, nowMs = 1_000L)
        assertEquals(BootGuardAction.Arm(BOOT_GUARD_WINDOW_MS, BOOT_GUARD_FALLBACK_DELAY_MS), arm)
        assertTrue(ctrl.armed)

        // 2. Stock ivicar takes Camera "0" (launcher does NOT own it) -> mark external camera active, NO pull!
        assertEquals(
            BootGuardAction.None,
            ctrl.onCameraUnavailable("0", launcherOwnsCamera = false, nowMs = 1_500L),
        )
        assertTrue(ctrl.externalCameraActive)
        assertTrue(ctrl.sawExternalCamera)

        // 3. Even if fallback timer fires while ivicar is sweeping, NEVER interrupt ivicar.
        assertEquals(
            BootGuardAction.None,
            ctrl.onFallbackTimer(
                isLauncherForeground = false,
                isDefaultHome = true,
                enabled = true,
                nowMs = 5_000L,
            ),
        )
        assertTrue(ctrl.armed)

        // 4. ivicar finishes 360 roundover -> Camera "0" becomes available -> schedule 350 ms settle.
        assertEquals(
            BootGuardAction.ScheduleCameraReturn(BOOT_GUARD_CAMERA_SETTLE_MS),
            ctrl.onCameraAvailable("0", nowMs = 9_000L),
        )
        assertFalse(ctrl.externalCameraActive)

        // 5. After 350 ms settle, launcher still not foreground (maps uncovered) -> pull Home once + 1500 ms retry.
        assertEquals(
            BootGuardAction.PullHomeNow(reason = "after-360-cam", scheduleRetryMs = BOOT_GUARD_RETRY_DELAY_MS),
            ctrl.onCameraSettleTimer(
                isLauncherForeground = false,
                isDefaultHome = true,
                enabled = true,
                nowMs = 9_350L,
            ),
        )
        assertTrue(ctrl.armed)

        // 6. If CarStatusService.startNavi() covered Home again before retry -> max 1 retry at +1500 ms, then disarmed!
        val retry = ctrl.onRetryTimer(
            isLauncherForeground = false,
            isDefaultHome = true,
            enabled = true,
            nowMs = 10_850L,
        )
        assertEquals(BootGuardAction.PullHomeNow(reason = "boot-retry-1.5s", scheduleRetryMs = null), retry)
        assertFalse(ctrl.armed)

        // 7. Any further timer does nothing (strictly max 1 retry).
        assertEquals(
            BootGuardAction.None,
            ctrl.onRetryTimer(
                isLauncherForeground = false,
                isDefaultHome = true,
                enabled = true,
                nowMs = 12_350L,
            ),
        )
    }

    @Test
    fun noExternalCameraUses4000msFallbackAndMaxOneRetryWhenStartupNavigatorStealsScreen() {
        val ctrl = BootHomeGuardController()

        val arm = ctrl.onBootTrigger(
            trigger = "android.intent.action.BOOT_COMPLETED",
            isDefaultHome = true,
            enabled = true,
            nowMs = 10_000L,
        )
        assertEquals(BootGuardAction.Arm(BOOT_GUARD_WINDOW_MS, BOOT_GUARD_FALLBACK_DELAY_MS), arm)

        // Launcher opening its own Camera "0" for ADAS must NOT be mistaken for ivicar external sweep.
        assertEquals(
            BootGuardAction.None,
            ctrl.onCameraUnavailable("0", launcherOwnsCamera = true, nowMs = 10_500L),
        )
        assertFalse(ctrl.externalCameraActive)
        assertFalse(ctrl.sawExternalCamera)

        // At +4000 ms, startup_navigator=1 pushed navigation over Home -> pull Home once + schedule +1500 ms retry.
        assertEquals(
            BootGuardAction.PullHomeNow(reason = "boot-fallback-4s", scheduleRetryMs = BOOT_GUARD_RETRY_DELAY_MS),
            ctrl.onFallbackTimer(
                isLauncherForeground = false,
                isDefaultHome = true,
                enabled = true,
                nowMs = 14_000L,
            ),
        )

        // If Home is already foreground by retry time -> disarms cleanly without a second pull.
        val afterForeground = ctrl.onRetryTimer(
            isLauncherForeground = true,
            isDefaultHome = true,
            enabled = true,
            nowMs = 15_500L,
        )
        assertEquals(BootGuardAction.Disarm("foreground-before-retry"), afterForeground)
        assertFalse(ctrl.armed)
    }

    @Test
    fun checksForegroundAfterSettleAndNeverHijacksUserApps() {
        val ctrl = BootHomeGuardController()

        // Case A: Launcher already foreground at 4s fallback -> disarms without pulling Home.
        ctrl.onBootTrigger("boot", isDefaultHome = true, enabled = true, nowMs = 0L)
        assertEquals(
            BootGuardAction.Disarm("already-foreground-fallback"),
            ctrl.onFallbackTimer(isLauncherForeground = true, isDefaultHome = true, enabled = true, nowMs = 4_000L),
        )
        assertFalse(ctrl.armed)

        // Case B: User opens an app during the 75s window -> disarms immediately and ignores subsequent events.
        ctrl.onAccBroadcast(accOn = true, isDefaultHome = true, enabled = true, nowMs = 10_000L)
        assertTrue(ctrl.armed)
        assertEquals(BootGuardAction.Disarm("user-opened-app"), ctrl.onUserOpenedApp())
        assertFalse(ctrl.armed)
        assertEquals(
            BootGuardAction.None,
            ctrl.onFallbackTimer(isLauncherForeground = false, isDefaultHome = true, enabled = true, nowMs = 14_000L),
        )

        // Case C: After ivicar sweep finishes and Launcher resumes naturally -> recheck after settling.
        ctrl.onAccBroadcast(accOn = true, isDefaultHome = true, enabled = true, nowMs = 20_000L)
        ctrl.onCameraUnavailable("0", launcherOwnsCamera = false, nowMs = 20_200L)
        ctrl.onCameraAvailable("0", nowMs = 24_000L)
        assertTrue(ctrl.armed)
        assertEquals(
            BootGuardAction.Disarm("already-foreground-after-cam"),
            ctrl.onCameraSettleTimer(true, true, true, 24_350L),
        )

        // Case D: Screen-on wake only arms after >= 15,000 ms continuous screen-off.
        ctrl.onScreenOff(nowMs = 30_000L)
        assertEquals(
            BootGuardAction.None,
            ctrl.onScreenOn(isDefaultHome = true, enabled = true, nowMs = 44_999L),
        )
        assertFalse(ctrl.armed)

        ctrl.onScreenOff(nowMs = 50_000L)
        assertEquals(
            BootGuardAction.Arm(BOOT_GUARD_WINDOW_MS, BOOT_GUARD_FALLBACK_DELAY_MS),
            ctrl.onScreenOn(isDefaultHome = true, enabled = true, nowMs = 65_000L),
        )
        assertTrue(ctrl.armed)
        // Window expiration disarms cleanly.
        assertEquals(BootGuardAction.Disarm("window-expired"), ctrl.onWindowExpired())
        assertFalse(ctrl.armed)
    }

    @Test
    fun disabledSettingOrNonDefaultHomeNeverArmsAndDisarmsImmediately() {
        val ctrl = BootHomeGuardController()

        // Disabled setting -> never arms.
        assertEquals(
            BootGuardAction.None,
            ctrl.onBootTrigger("boot", isDefaultHome = true, enabled = false, nowMs = 1_000L),
        )
        assertFalse(ctrl.armed)

        // Not default Home -> never arms.
        assertEquals(
            BootGuardAction.None,
            ctrl.onAccBroadcast(accOn = true, isDefaultHome = false, enabled = true, nowMs = 2_000L),
        )
        assertFalse(ctrl.armed)

        // Toggling setting off while armed disarms immediately.
        assertTrue(
            ctrl.onAccBroadcast(accOn = true, isDefaultHome = true, enabled = true, nowMs = 3_000L)
                is BootGuardAction.Arm,
        )
        assertTrue(ctrl.armed)
        assertEquals(BootGuardAction.Disarm("disabled-by-setting"), ctrl.onEnabledChanged(false))
        assertFalse(ctrl.armed)

        // ACC OFF while armed disarms cleanly.
        assertTrue(
            ctrl.onAccBroadcast(accOn = true, isDefaultHome = true, enabled = true, nowMs = 4_000L)
                is BootGuardAction.Arm,
        )
        assertEquals(BootGuardAction.Disarm("acc-off"), ctrl.onAccBroadcast(accOn = false, isDefaultHome = true, enabled = true, nowMs = 5_000L))
        assertFalse(ctrl.armed)
        assertNull(
            (ctrl.onFallbackTimer(false, isDefaultHome = true, enabled = true, nowMs = 9_000L) as? BootGuardAction.PullHomeNow)?.reason,
        )
    }

    @Test
    fun longSweepSurvivesDuplicateScreenAndAccWithoutResettingTheDeadline() {
        val ctrl = BootHomeGuardController()
        ctrl.onScreenOff(0)
        assertTrue(ctrl.onScreenOn(true, true, 20_000) is BootGuardAction.Arm)
        ctrl.onCameraUnavailable("0", false, 23_950)
        assertEquals(BootGuardAction.None, ctrl.onAccBroadcast(true, true, true, 24_000))
        assertEquals(BootGuardAction.None, ctrl.onFallbackTimer(false, true, true, 24_000))
        assertEquals(BootGuardAction.ScheduleCameraReturn(350), ctrl.onCameraAvailable("0", 71_000))
        assertTrue(ctrl.onCameraSettleTimer(false, true, true, 71_350) is BootGuardAction.PullHomeNow)
        ctrl.onCameraUnavailable("0", false, 72_000)
        assertEquals(BootGuardAction.None, ctrl.onRetryTimer(false, true, true, 72_850))
        assertEquals(BootGuardAction.None, ctrl.onBootTrigger("duplicate", true, true, 94_000))
        assertEquals(BootGuardAction.Disarm("window-expired"), ctrl.onCameraAvailable("0", 95_001))
    }

    @Test
    fun cameraAfterFirstPullDefersRetryAndNeverIssuesThirdPull() {
        val ctrl = BootHomeGuardController()
        ctrl.onAccBroadcast(true, true, true, 0)
        assertTrue(ctrl.onFallbackTimer(false, true, true, 4000) is BootGuardAction.PullHomeNow)
        ctrl.onCameraUnavailable("0", false, 4024)
        assertEquals(BootGuardAction.None, ctrl.onRetryTimer(true, true, true, 5500))
        assertTrue(ctrl.armed)
        ctrl.onCameraAvailable("0", 51_000)
        assertEquals(BootGuardAction.None, ctrl.onRetryTimer(false, true, true, 51_001))
        assertEquals(BootGuardAction.PullHomeNow("after-camera-retry", null),
            ctrl.onCameraSettleTimer(false, true, true, 51_350))
        assertEquals(BootGuardAction.None, ctrl.onRetryTimer(false, true, true, 52_850))
    }

    @Test
    fun cancelledOrIneligibleDuringSweepNeverPulls() {
        for (reason in listOf("user", "role", "setting", "acc-off")) {
            val ctrl = BootHomeGuardController()
            ctrl.onAccBroadcast(true, true, true, 0)
            ctrl.onCameraUnavailable("0", false, 3950)
            ctrl.onCameraAvailable("0", 51_000)
            if (reason == "user") ctrl.onUserOpenedApp()
            if (reason == "acc-off") ctrl.onAccBroadcast(false, true, true, 51_100)
            assertFalse(ctrl.onCameraSettleTimer(false, reason != "role", reason != "setting",
                51_350) is BootGuardAction.PullHomeNow)
            assertFalse(ctrl.armed)
        }
    }

    @Test
    fun reverseAndTransientResumeDeferTheDecision() {
        assertTrue(bootDecisionDelayMs(true, false, 6000) > 0)
        assertTrue(bootDecisionDelayMs(true, true, 6000) > 0)
        assertEquals(550L, bootDecisionDelayMs(false, true, 200))
        assertEquals(0L, bootDecisionDelayMs(false, true, 750))
        assertEquals(0L, bootDecisionDelayMs(false, false, 200))
    }

    @Test
    fun screenOffCancelsPendingPullAndDuplicatesCannotUndoUserChoice() {
        val ctrl = BootHomeGuardController()
        ctrl.onAccBroadcast(true, true, true, 0)
        assertEquals(BootGuardAction.Disarm("screen-off"), ctrl.onScreenOff(3000))
        assertEquals(BootGuardAction.None, ctrl.onFallbackTimer(false, true, true, 4000))
        assertTrue(ctrl.onScreenOn(true, true, 20_000) is BootGuardAction.Arm)
        ctrl.onUserOpenedApp()
        assertEquals(BootGuardAction.None, ctrl.onAccBroadcast(true, true, true, 20_200))
        assertFalse(ctrl.armed)
    }
}
