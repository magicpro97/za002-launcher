package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LaneLevel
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
    fun laneCentreRightOfImageHasPositiveOffset() {
        val lane = checkNotNull(findLane(frame(left = 115, right = 235), w, h))
        assertTrue(lane.offset > 0f)
    }

    @Test
    fun stripesOnlyAboveTheBottomBandOrOnTheBumperAreIgnored() {
        assertEquals(20, LANE_MIN_CONTRAST)
        assertEquals(2, LANE_SCAN_STEP)
        assertEquals(5, LANE_MIN_ROWS)
        // Paint above Y = 0.55 (rows 0..76 on h=144) never counts.
        assertNull(findLane(frame(left = 100, right = 214, fromY = 0, toY = 76), w, h))
        // Paint only on the bottom 16% VF3 hood/bumper band (Y > 0.84, rows 123..143 on h=144) is ignored.
        assertNull(findLane(frame(left = 100, right = 214, fromY = 123, toY = 143), w, h))
        assertNull(findLane(frame(left = 100, right = 214, fromY = 134, toY = 143), w, h))
    }

    @Test
    fun glareCrossedXLinesInsideRoadBandAreRejected() {
        val gray = IntArray(w * h) { 40 }
        val topY = (h * LANE_SCAN_TOP_FRACTION).toInt()
        val botY = (h * LANE_SCAN_BOTTOM_FRACTION).toInt()
        // Construct two bright glare streaks that meet/cross at topY (gap = 2 px < 0.04 * 320).
        for (y in topY..botY) {
            val t = (y - topY).toFloat() / (botY - topY).coerceAtLeast(1)
            val crossLx = (159 - (t * 80f)).toInt().coerceIn(20, 159)
            val crossRx = (161 + (t * 80f)).toInt().coerceIn(160, w - 21)
            for (dx in 0 until 4) {
                gray[y * w + crossLx + dx] = 230
                gray[y * w + crossRx + dx] = 230
            }
        }
        // At topY, left=159 and right=161 -> gap is only 2 px (< 0.04 * 320 = 12.8 px) -> rejected!
        assertNull(findLane(gray, w, h))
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
        fun fit(offset: Float) = LaneFit(0f, 0f, 0f, w.toFloat(), 86f, 132f, offset, 10)
        assertEquals(LaneLevel.GREEN, fit(0.1f).level)
        assertEquals(LaneLevel.GREEN, fit(-0.15f).level)
        assertEquals(LaneLevel.YELLOW, fit(0.3f).level)
        assertEquals(LaneLevel.ORANGE, fit(-0.5f).level)
    }

    @Test
    fun stabilizerLocksInTwoFramesAndSurvivesTwoDashedLineMisses() {
        val stabilizer = LaneStabilizer()
        fun fit(offset: Float) = LaneFit(0f, 0f, 0f, w.toFloat(), 86f, 132f, offset, 10)
        assertNull(stabilizer.update(fit(0.1f)))
        val locked = stabilizer.update(fit(0.12f))
        assertNotNull("need=2 should lock on second agreeing frame", locked)

        // Dashed-line gaps: up to 2 consecutive missed frames keep the locked lane alive.
        assertNotNull("miss 1 holds locked lane", stabilizer.update(null))
        assertNotNull("miss 2 holds locked lane", stabilizer.update(null))
        // A fresh hit recovers immediately without dropping out.
        assertNotNull("resumed dashed paint stays locked", stabilizer.update(fit(0.11f)))

        // 3 consecutive misses exceed graceMisses=2 and clear the lane cleanly.
        assertNotNull(stabilizer.update(null))
        assertNotNull(stabilizer.update(null))
        assertNull("miss 3 drops lane", stabilizer.update(null))

        // After drop, requires 2 agreeing frames again.
        assertNull(stabilizer.update(fit(0.1f)))
        assertNotNull(stabilizer.update(fit(0.11f)))

        // A large jump resets the window immediately.
        assertNull(stabilizer.update(fit(0.5f)))
    }
}
