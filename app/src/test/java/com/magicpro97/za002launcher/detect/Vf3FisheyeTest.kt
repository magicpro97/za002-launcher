package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import com.magicpro97.za002launcher.domain.adas.warnLevel
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Vf3FisheyeTest {
    private val lens = Vf3Fisheye()
    private val roi = Roi(19, 22, 282, 129, 0.5f)

    @Test
    fun projectsFrontAtStudyDepthAndOnlyDisplaysEstimateWithinScope() {
        val point = lens.projectGround(0.0, 2.0)
        val x = (point.x * 320).toFloat()
        val y = (point.y * 180).toFloat()
        val warning = Warning(ObjectClass.CAR, 0.8f, x - 30, 25f, x + 30, y, 4f, WarnLevel.RED)
        val reading = lens.measure(warning, roi, 320, 180, null)
        val estimate = requireNotNull(reading.estimate)
        assertEquals(FisheyeValidity.VALID, reading.validity)
        assertEquals(2f, estimate.metres, 0.15f)
        assertTrue(estimate.sigmaM > 0f)
        val withEstimate = warning.calibrated(SurroundSide.FRONT, estimate)
        assertEquals(estimate.metres, withEstimate.displayDistanceM, 0f)
        assertEquals(estimate.metres, withEstimate.distanceM, 0f)
        assertEquals(warning.distanceM, withEstimate.rawDistanceM, 0f)
        assertEquals(FisheyeValidity.CLIPPED, lens.measure(warning.copy(bottom = 151f), roi, 320, 180, null).validity)
        val far = lens.projectGround(0.0, 20.0)
        assertNull(lens.measure(warning.copy(top = 61f, bottom = (far.y * 180).toFloat()), roi, 320, 180, null).estimate)
    }

    @Test
    fun fourMetreGroundContactRejectsAnApparentlyNearRoof() {
        assertTrue(supportsFrontRange(CameraSlot(0, 0)))
        val point = lens.projectGround(0.0, 4.0)
        val x = (point.x * 320).toFloat()
        val y = (point.y * 180).toFloat()
        // At this foot, y=27.3 implies 2.5 m by angular height alone.
        val raw = distanceMeters(y - 27.3f, ObjectClass.CAR.realHeightM, 320f)
        val box = Warning(ObjectClass.CAR, .8f, x - 30, 27.3f, x + 30, y, raw, warnLevel(raw))
        val reading = lens.measure(box, roi, 320, 180, null)
        assertEquals(FisheyeValidity.OUT_OF_RANGE, reading.validity)
        assertNull(reading.estimate)
        // The inconsistent synthetic box tests source selection, not ground-truth accuracy.
        assertEquals(2.09f, box.calibrated(SurroundSide.FRONT, reading.estimate).distanceM, .02f)
    }

    @Test
    fun aSingleObservedEdgeNeedsIndependentTemporalSupportAndDoesNotSurviveParking() {
        val tracker = BevLaneTracker(lens)
        val w = 320
        val h = 180
        val gray = IntArray(w * h) { 45 }
        for (sample in 0..650) {
            val p = lens.projectGround(-1.7, 0.9 + 0.01 * sample)
            val x = (p.x * w).toInt()
            val y = (p.y * h).toInt()
            if (x in 2 until w - 2 && y in 0 until h) {
                for (dx in -1..1) gray[y * w + x + dx] = 220
            }
        }
        assertNull(tracker.update(gray, w, h, 100L, parked = false, moving = true))
        assertNull(tracker.update(gray, w, h, 100L, parked = false, moving = true))
        val lane = tracker.update(gray, w, h, 400L, parked = false, moving = true)
        assertNotNull(lane)
        assertTrue(lane!!.leftObserved)
        assertTrue(!lane.rightObserved && !lane.hasPair)
        assertNull(tracker.update(gray, w, h, 500L, parked = true))
        assertNull(tracker.update(gray, w, h, 600L, parked = false, moving = true))
    }
}
