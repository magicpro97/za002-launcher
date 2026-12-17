package com.magicpro97.za002launcher.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraFreshnessTest {
    @Test fun detectsTimeoutAndRequiresNewPresentations() {
        val watchdog = CameraFreshnessWatchdog()
        val target = Any()
        val frame = CameraPresentation(1, 1, 100)
        assertEquals(CameraFreshness.LIVE, watchdog.update(100, target, 1, frame))
        assertEquals(CameraFreshness.LIVE, watchdog.update(1600, target, 1, frame))
        assertEquals(CameraFreshness.LOST, watchdog.update(1601, target, 1, frame))
        assertEquals(CameraFreshness.LOST, watchdog.update(1700, target, 1, CameraPresentation(1, 2, 1700)))
        assertEquals(CameraFreshness.LIVE, watchdog.update(1800, target, 1, CameraPresentation(1, 3, 1800)))
        assertEquals(CameraFreshness.WAITING, watchdog.update(1900, Any(), 2, frame))
    }
}
