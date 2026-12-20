package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.detect.gl.GlTargetId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraOverlayRetryTest {
    @Test fun softwareSideDoesNotBlockFull360() {
        val retry = CameraOverlayRetry()
        retry.select(GlTargetId.SIDE_CAM)
        assertTrue(retry.fail(software = true))
        assertTrue(retry.hardwareUnavailable)
        assertTrue(retry.select(GlTargetId.FULL360))
        assertFalse(retry.blocked)
        assertFalse(retry.hardwareUnavailable)
    }

    @Test fun repeatedApplyCannotLoopAfterFailedRetryAndReopenGetsFreshAttempt() {
        val retry = CameraOverlayRetry()
        retry.select(GlTargetId.FULL360)
        assertTrue(retry.fail(software = false))
        assertFalse(retry.hardwareUnavailable)
        assertFalse(retry.select(GlTargetId.FULL360))
        assertTrue(retry.blocked)
        retry.resume()
        assertFalse(retry.blocked)
        assertFalse(retry.fail(software = true))
        assertTrue(retry.blocked)
        retry.select(null)
        retry.select(GlTargetId.FULL360)
        assertFalse(retry.blocked)
        assertTrue(retry.fail(software = true))
    }
}
