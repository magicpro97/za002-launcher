package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdasSensitivityTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun rearScoreGateRequiresDimCentreAndWideCentredCar() {
        val w = 320
        val h = 180
        val luma = IntArray(w * h)
        for (y in 11 until 72) for (x in 80 until 240) luma[y * w + x] = 130
        assertFalse(isDimRearFrame(luma, w, h))
        assertTrue(isDimRearFrame(IntArray(w * h) { 96 }, w, h))
        assertFalse(isDimRearFrame(IntArray(w * h) { 97 }, w, h))
        assertFalse(isDimRearFrame(IntArray(1), w, h))
        assertTrue(allowsDimRearCar(0.36f, ObjectClass.CAR, 0.29f, 0.47f))
        assertFalse(allowsDimRearCar(0.35f, ObjectClass.CAR, 0.29f, 0.47f))
        assertFalse(allowsDimRearCar(0.45f, ObjectClass.TRUCK, 0.29f, 0.47f))
        assertFalse(allowsDimRearCar(0.45f, ObjectClass.CAR, 0.36f, 0.46f))
        assertFalse(allowsDimRearCar(0.45f, ObjectClass.CAR, 0.65f, 0.83f))
        assertEquals(0.50f, nearRoi(w, h, SurroundSide.REAR).threshold, 0f)
    }

    @Test fun faintLaneNeedsTwoConvergingStripesAboveHood() {
        val w = 320
        val h = 180
        val gray = IntArray(w * h) { 35 }
        for (y in 93..151) {
            val d = (y - 93) / 2
            gray[y * w + 125 - d] = 50
            gray[y * w + 195 + d] = 50
        }
        assertNull(findLane(gray, w, h))
        val fit = requireNotNull(findFaintLane(gray, w, h))
        assertEquals(93f, fit.topY, 0f)
        assertEquals(0f, fit.offset, 0.01f)
        val oneEdge = gray.copyOf()
        val parallel = IntArray(w * h) { 35 }
        val hood = IntArray(w * h) { 35 }
        for (y in 93..151) {
            oneEdge[y * w + 195 + (y - 93) / 2] = 35
            parallel[y * w + 105] = 50
            parallel[y * w + 215] = 50
        }
        for (y in 152 until h) for (x in 40..280) hood[y * w + x] = 255
        assertNull(findFaintLane(oneEdge, w, h))
        assertNull(findFaintLane(parallel, w, h))
        assertNull(findFaintLane(hood, w, h))
    }

    @Test fun syntheticAnchorsInterpolateWithoutExtrapolating() {
        val file = folder.newFile(FisheyeRange.FILE_NAME)
        // Synthetic pixels, not ZA002 calibration measurements.
        file.writeText("v1,2,90,3,0.75,0.50,0.25\r\n")
        val range = requireNotNull(FisheyeRange.load(file))
        assertEquals(CameraSlot(2, 90, true, true), range.slot)
        for ((y, metres) in listOf(0.75f to 2f, 0.625f to 3.5f, 0.5f to 5f, 0.375f to 7.5f, 0.25f to 10f)) {
            assertEquals(metres, requireNotNull(range.estimate(0.5f, y)), 0.0001f)
        }
        assertNull(range.estimate(0.5f, 0.76f))
        assertNull(range.estimate(0.5f, 0.24f))
        assertNull(range.estimate(0.6f, 0.5f))
        assertNull(range.estimate(0.5f, Float.NaN))
    }

    @Test fun malformedConfigIsRejected() {
        val file = folder.newFile(FisheyeRange.FILE_NAME)
        for (line in listOf(
            "", "v2,0,0,0,.75,.50,.25", "v1,4,0,0,.75,.50,.25", "v1,0,91,0,.75,.50,.25",
            "v1,0,0,4,.75,.50,.25", "v1,0,0,0,.75,.75,.25", "v1,0,0,0,.75,.50,0",
            "v1,0,0,0,Infinity,.50,.25", "v1,0,0,0,.75,.50,NaN", "v1,0,0,0,.75,.50,.25\nfoo",
            "v1,0,0,0,.75,.50,.25" + " ".repeat(256),
        )) {
            file.writeText(line)
            assertNull(line, FisheyeRange.load(file))
        }
    }
}
