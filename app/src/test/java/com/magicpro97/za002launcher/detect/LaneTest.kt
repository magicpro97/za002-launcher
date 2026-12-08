package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lane rules: only the bottom 40% is scanned, both edges must fit, the gap must be lane-width,
 * and a fit only reaches the pane after three agreeing frames.
 */
class LaneTest {

    private val w = 320
    private val h = 144

    /** Dark road, two bright stripes at [left] and [right], only on rows [fromY]..[toY]. */
    private fun frame(left: Int, right: Int, fromY: Int = 0, toY: Int = h - 1, stripe: Int = 6): IntArray {
        val gray = IntArray(w * h) { 40 }
        for (y in fromY..toY) {
            for (dx in 0 until stripe) {
                gray[y * w + left + dx] = 220
                gray[y * w + right + dx] = 220
            }
        }
        return gray
    }

    @Test
    fun twoStripesOnTheRoadGiveACentredLane() {
        val lane = findLane(frame(left = 100, right = 214), w, h)
        assertNotNull("two clear stripes in the bottom band must fit", lane)
        lane!!
        assertEquals(0f, lane.offset, 0.05f)
        assertEquals(LaneLevel.GREEN, lane.level)
        assertTrue("rows=${lane.rows}", lane.rows >= LANE_MIN_ROWS)
        assertTrue(lane.leftAt(lane.bottomY) < lane.rightAt(lane.bottomY))
    }

    @Test
    fun stripesOnlyAboveTheBottomBandAreIgnored() {
        // Paint in the top half only: the scanned band is 40% of 144 px, so rows 0..80 never count.
        assertNull(findLane(frame(left = 100, right = 214, toY = 80), w, h))
    }

    @Test
    fun stripesTooCloseTogetherAreNotALane() {
        // 20 px gap is 0.06 frame widths, under LANE_MIN_WIDTH.
        assertNull(findLane(frame(left = 140, right = 160), w, h))
    }

    @Test
    fun anEmptyFrameGivesNoLane() {
        assertNull(findLane(IntArray(w * h) { 40 }, w, h))
        assertNull(findLane(IntArray(w * h) { 0 }, w, h))
        assertNull(findLane(IntArray(10), w, h))
    }

    @Test
    fun offsetColoursFollowTheLadder() {
        fun fit(offset: Float) = LaneFit(0f, 0f, 0f, w.toFloat(), 86f, 143f, offset, 10)
        assertEquals(LaneLevel.GREEN, fit(0.1f).level)
        assertEquals(LaneLevel.GREEN, fit(-0.15f).level)
        assertEquals(LaneLevel.YELLOW, fit(0.3f).level)
        assertEquals(LaneLevel.ORANGE, fit(-0.5f).level)
    }

    @Test
    fun aLaneIsShownOnlyAfterThreeAgreeingFrames() {
        val stabilizer = LaneStabilizer()
        fun fit(offset: Float) = LaneFit(0f, 0f, 0f, w.toFloat(), 86f, 143f, offset, 10)
        assertNull(stabilizer.update(fit(0.1f)))
        assertNull(stabilizer.update(fit(0.12f)))
        assertNotNull(stabilizer.update(fit(0.11f)))
        // A jump resets the window: the lane disappears instead of lagging behind a turn.
        assertNull(stabilizer.update(fit(0.4f)))
        // Losing the fit drops it at once, and the window restarts from scratch.
        assertNull(stabilizer.update(null))
        assertNull(stabilizer.update(fit(0.1f)))
    }
}
