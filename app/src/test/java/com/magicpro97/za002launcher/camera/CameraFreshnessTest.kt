package com.magicpro97.za002launcher.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraFreshnessTest {
    @Test fun enforcesExact1500msBoundaryAndRequiresTwoNewPresentationsToRecover() {
        val watchdog = CameraFreshnessWatchdog()
        val target = Any()
        val frame1 = CameraPresentation(epoch = 1, sequence = 1, atMs = 100, branch = CameraSourceBranch.OES)
        assertEquals(CameraFreshness.LIVE, watchdog.update(100, target, 1, frame1))
        assertEquals(CameraFreshness.LIVE, watchdog.update(1599, target, 1, frame1))
        assertEquals(CameraFreshness.LIVE, watchdog.update(1600, target, 1, frame1))
        assertEquals(CameraFreshness.LOST, watchdog.update(1601, target, 1, frame1))

        // Duplicate sequence or stale presentation never recovers.
        assertEquals(CameraFreshness.LOST, watchdog.update(1650, target, 1, frame1))
        assertEquals(CameraFreshness.LOST, watchdog.update(1700, target, 1, CameraPresentation(1, 2, 100)))

        // Exactly one fresh presentation after loss keeps LOST; second consecutive recovers LIVE.
        assertEquals(CameraFreshness.LOST, watchdog.update(1700, target, 1, CameraPresentation(1, 2, 1700)))
        assertEquals(CameraFreshness.LOST, watchdog.update(1750, target, 1, CameraPresentation(1, 2, 1700)))
        assertEquals(CameraFreshness.LIVE, watchdog.update(1800, target, 1, CameraPresentation(1, 3, 1800)))
    }

    @Test fun acceptsFreshFramePresentedJustBeforeFirstPollOfNewEpochOrTarget() {
        val watchdog = CameraFreshnessWatchdog()
        val target = Any()
        val presentedBeforePoll = CameraPresentation(epoch = 2, sequence = 1, atMs = 510, branch = CameraSourceBranch.FALLBACK)
        assertEquals(CameraFreshness.LIVE, watchdog.update(now = 560, generation = target, cameraEpoch = 2, frame = presentedBeforePoll))
        assertEquals(50L, watchdog.ageMs(560))
    }

    @Test fun ignoresOldEpochAndTracksSeparateTargetDeadlines() {
        val watchdog = CameraFreshnessWatchdog()
        val targetA = Any()
        val targetB = Any()
        val oldEpochFrame = CameraPresentation(epoch = 1, sequence = 5, atMs = 200)
        assertEquals(CameraFreshness.WAITING, watchdog.update(200, targetA, cameraEpoch = 2, frame = oldEpochFrame))
        assertEquals(CameraFreshness.WAITING, watchdog.update(1700, targetA, cameraEpoch = 2, frame = oldEpochFrame))
        assertEquals(CameraFreshness.LOST, watchdog.update(1701, targetA, cameraEpoch = 2, frame = oldEpochFrame))

        // Opening a brand-new target generation starts WAITING with its own fresh deadline.
        assertEquals(CameraFreshness.WAITING, watchdog.update(1800, targetB, cameraEpoch = 2, frame = null))
        assertEquals(CameraFreshness.WAITING, watchdog.update(3300, targetB, cameraEpoch = 2, frame = null))
        assertEquals(CameraFreshness.LOST, watchdog.update(3301, targetB, cameraEpoch = 2, frame = null))
    }

    @Test fun recoversWhenTwoPostLossFramesArriveBetweenPollTicks() {
        val watchdog = CameraFreshnessWatchdog()
        val target = Any()
        assertEquals(CameraFreshness.WAITING, watchdog.update(0, target, 1, null))
        assertEquals(CameraFreshness.LOST, watchdog.update(1600, target, 1, null))
        // Two distinct presentations drawn at 1700 and 1740 before poll runs at 1750.
        assertEquals(CameraFreshness.LIVE, watchdog.update(1750, target, 1, CameraPresentation(1, 2, 1740)))
    }

    @Test fun resetsRecoveryCounterIfSecondFrameTimesOut() {
        val watchdog = CameraFreshnessWatchdog()
        val target = Any()
        assertEquals(CameraFreshness.WAITING, watchdog.update(0, target, 1, null))
        assertEquals(CameraFreshness.LOST, watchdog.update(1600, target, 1, null))
        assertEquals(CameraFreshness.LOST, watchdog.update(1700, target, 1, CameraPresentation(1, 1, 1700)))
        // Second frame stalls > 1500 ms after frame 1 -> recovery counter resets.
        assertEquals(CameraFreshness.LOST, watchdog.update(3201, target, 1, CameraPresentation(1, 1, 1700)))
        assertEquals(CameraFreshness.LOST, watchdog.update(3300, target, 1, CameraPresentation(1, 2, 3300)))
        assertEquals(CameraFreshness.LIVE, watchdog.update(3400, target, 1, CameraPresentation(1, 3, 3400)))
    }

    @Test fun entersIdleWhenCameraNotDemandedOrHandedOverToOem() {
        val watchdog = CameraFreshnessWatchdog()
        val target = Any()
        assertEquals(CameraFreshness.WAITING, watchdog.update(100, target, 1, null, demanded = true))
        assertEquals(CameraFreshness.IDLE, watchdog.update(200, target, 1, null, demanded = false))
        assertEquals(CameraFreshness.IDLE, watchdog.update(5000, target, 1, null, demanded = false))
        // Returning to launcher demand restarts a fresh WAITING window.
        assertEquals(CameraFreshness.WAITING, watchdog.update(5100, target, 2, null, demanded = true))
        assertEquals(CameraFreshness.WAITING, watchdog.update(6600, target, 2, null, demanded = true))
        assertEquals(CameraFreshness.LOST, watchdog.update(6601, target, 2, null, demanded = true))
    }

    @Test fun beingCoveredIsNotALostSignalButACameraThatStaysSilentAfterwardsIs() {
        val watchdog = CameraFreshnessWatchdog()
        val target = Any()
        val last = CameraPresentation(1, 1, 100)
        assertEquals(CameraFreshness.LIVE, watchdog.update(100, target, 1, last))
        for (now in 200L..9_000L step 100) watchdog.hold(now)
        assertEquals(CameraFreshness.LIVE, watchdog.update(9_100, target, 1, last))
        assertEquals(CameraFreshness.LOST, watchdog.update(10_600, target, 1, last))
    }
}
