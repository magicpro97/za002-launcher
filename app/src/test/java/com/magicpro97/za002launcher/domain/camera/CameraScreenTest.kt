package com.magicpro97.za002launcher.domain.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraScreenTest {
    private val turning = CameraScreen(side = SideCamOverlay.LEFT)
    private val reversing = CameraScreen(full360 = true, angle = CameraViewAngle.REAR, auto = true)
    private val hazard = CameraScreen(full360 = true, angle = CameraViewAngle.ALL_4, auto = true)

    @Test fun reverseTakesTheWholeScreenOverASideView() {
        assertEquals(reversing, turning.follow(CameraViewAngle.REAR, 0))
        assertNull("repeating the request changes nothing", reversing.follow(CameraViewAngle.REAR, 1))
        assertEquals("hazard and reverse swap views", hazard, reversing.follow(CameraViewAngle.ALL_4, 1))
        assertEquals("reverse wins over hazard", reversing, hazard.follow(CameraViewAngle.REAR, 1))
    }

    @Test fun reverseNeverClosesByItself() {
        assertNull(reversing.closesAtMs)
        assertEquals(reversing, reversing.touched(9_999))
        assertNull(reversing.expired(Long.MAX_VALUE))
    }

    @Test fun leavingReverseShowsTheFrontForFiveSecondsAndThenCloses() {
        val front = checkNotNull(reversing.follow(null, 1_000))
        assertEquals(CameraScreen(full360 = true, angle = CameraViewAngle.FRONT, auto = true, closesAtMs = 6_000), front)
        assertNull("the time is not started again", front.follow(null, 3_000))
        assertNull(front.expired(5_999))
        assertFalse(checkNotNull(front.expired(6_000)).full360)
    }

    @Test fun reverseAgainWithinTheFiveSecondsShowsTheRearAtOnce() {
        val front = checkNotNull(reversing.follow(null, 1_000))
        val again = checkNotNull(front.follow(CameraViewAngle.REAR, 1_001))
        assertEquals(reversing, again)
        assertNull("the old deadline is gone", again.expired(6_000))
    }

    @Test fun theFrontAfterReverseCanBeClosedOrTakenOverByTheDriver() {
        val front = checkNotNull(reversing.follow(null, 1_000))
        val closed = front.closedByDriver()
        assertFalse(closed.full360)
        assertNull("it stays closed", closed.follow(null, 1_100))
        assertEquals("the next R opens as always", reversing, closed.follow(CameraViewAngle.REAR, 1_200))
        val touched = front.touched(2_000)
        assertFalse(touched.auto)
        assertEquals(2_000 + DRIVER_IDLE_MS, touched.closesAtMs)
    }

    @Test fun aViewTheDriverClosedStaysClosedUntilThatSignalEnds() {
        for (view in listOf(reversing, hazard)) {
            val closed = view.closedByDriver()
            assertFalse(closed.full360)
            assertNull(closed.follow(view.angle, 100))
            val over = checkNotNull(closed.follow(null, 200))
            assertFalse("no front camera after a closed reverse", over.full360)
            assertEquals(view, over.follow(view.angle, 300))
        }
        assertEquals("reverse still opens over a closed hazard", reversing,
            hazard.closedByDriver().follow(CameraViewAngle.REAR, 100))
    }

    @Test fun aScreenTheDriverOpenedClosesAfterFifteenIdleSeconds() {
        val chosen = turning.openedByDriver(CameraViewAngle.FRONT, 1_000)
        assertNull(chosen.expired(15_999))
        assertFalse(checkNotNull(chosen.expired(16_000)).full360)
        val touched = chosen.touched(10_000)
        assertNull(touched.expired(16_000))
        assertTrue(touched.expired(25_000) != null)
    }

    @Test fun aScreenTheDriverOpenedIsTakenOverByReverseButNotClosedByTheEndOfASignal() {
        val chosen = turning.openedByDriver(CameraViewAngle.ALL_4, 0)
        assertNull(chosen.follow(null, 1))
        assertEquals("the same angle still becomes automatic", hazard, chosen.follow(CameraViewAngle.ALL_4, 1))
        assertEquals(reversing, chosen.follow(CameraViewAngle.REAR, 1))
    }

    @Test fun hazardClosesWithoutTheFrontCamera() {
        assertEquals(CameraScreen(angle = CameraViewAngle.ALL_4), hazard.follow(null, 1))
    }

    @Test fun nothingAskedNothingChanged() {
        assertNull(CameraScreen().follow(null, 0))
        assertNull(turning.follow(null, 0))
        assertEquals("closing keeps the side view", turning, turning.closed())
        assertEquals("nothing to keep open", turning, turning.touched(5))
    }
}
