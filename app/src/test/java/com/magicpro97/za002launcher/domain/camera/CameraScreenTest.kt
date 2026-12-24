package com.magicpro97.za002launcher.domain.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraScreenTest {
    private val turning = CameraScreen(side = SideCamOverlay.LEFT)

    @Test fun reverseTakesTheWholeScreenOverASideViewAndGivesItBack() {
        val reversing = checkNotNull(turning.follow(CameraViewAngle.REAR))
        assertEquals(CameraScreen(full360 = true, angle = CameraViewAngle.REAR, auto = true), reversing)
        assertNull("repeating the request changes nothing", reversing.follow(CameraViewAngle.REAR))
        assertEquals("hazard and reverse swap views", CameraViewAngle.ALL_4, reversing.follow(CameraViewAngle.ALL_4)?.angle)
        assertEquals(CameraScreen(angle = CameraViewAngle.REAR), reversing.follow(null))
    }

    @Test fun aScreenTheDriverOpenedIsTakenOverByReverseButNotClosedByTheEndOfASignal() {
        val chosen = turning.openedByDriver(CameraViewAngle.ALL_4)
        assertEquals(CameraScreen(full360 = true, angle = CameraViewAngle.ALL_4), chosen)
        assertNull(chosen.follow(null))
        assertEquals("the same angle still becomes automatic", true, chosen.follow(CameraViewAngle.ALL_4)?.auto)
        assertEquals(CameraViewAngle.REAR, chosen.follow(CameraViewAngle.REAR)?.angle)
    }

    @Test fun nothingAskedNothingChanged() {
        assertNull(CameraScreen().follow(null))
        assertNull(turning.follow(null))
        assertEquals("closing keeps the side view", turning, turning.closed())
    }
}
