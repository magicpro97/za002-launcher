package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.SpeedBand
import com.magicpro97.za002launcher.domain.adas.farCropFor
import com.magicpro97.za002launcher.domain.adas.farCropForBand
import com.magicpro97.za002launcher.domain.adas.farCropWidth
import com.magicpro97.za002launcher.domain.adas.legalSafeM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeTest {

    @Test
    fun legalSafeDistanceFollowsTheFourBands() {
        assertEquals(35f, legalSafeM(0f), 0.001f)
        assertEquals(35f, legalSafeM(60f), 0.001f)
        assertEquals(55f, legalSafeM(60.1f), 0.001f)
        assertEquals(55f, legalSafeM(80f), 0.001f)
        assertEquals(70f, legalSafeM(80.1f), 0.001f)
        assertEquals(70f, legalSafeM(100f), 0.001f)
        assertEquals(100f, legalSafeM(100.1f), 0.001f)
    }

    @Test
    fun cropWidthPutsTheBandObjectOnTheTwentyOnePixelFloor() {
        // floor(14400 / band): rounding up would put the band object a sliver under 21 px.
        assertEquals(411, farCropWidth(35f))
        assertEquals(261, farCropWidth(55f))
        assertEquals(205, farCropWidth(70f))
        assertEquals(144, farCropWidth(100f))
        for (band in listOf(35f, 55f, 70f, 100f)) {
            val crop = farCropForBand(band)
            val inputPx = (1008f / band) * 300f / crop.widthPx
            assertTrue("band $band gives $inputPx px", inputPx >= 21f || crop.clamped)
        }
    }

    @Test
    fun noSpeedFallsBackToTheFiftyFiveMetreBand() {
        val crop = farCropFor(null)
        assertEquals(55f, crop.distanceM, 0.001f)
        assertEquals(261, crop.widthPx)
        assertFalse(crop.clamped)
        assertEquals(1.15f, crop.scale, 0.01f) // 300 / 261
    }

    @Test
    fun bandMovesOnlyPastTheBoundaryPlusHysteresis() {
        val band = SpeedBand()
        // 58 km/h sits in the 3 km/h dead zone under 60: still the 55 m band, not 35.
        assertEquals(55f, band.update(58f, 0L), 0.001f)
        // 100 km/h sustained for a second clears 35 -> 55 -> 70.
        var now = 500L
        repeat(4) {
            now += 500L
            band.update(100f, now)
        }
        assertEquals(70f, band.update(100f, now), 0.001f)
        // 40 km/h wins the one-second average only after the 100 km/h samples leave the window.
        now += 600L
        band.update(40f, now)
        now += 600L
        assertEquals(35f, band.update(40f, now), 0.001f)
    }

    @Test
    fun farTileIsASquareOnTheHorizonBand() {
        val roi = farRoi(1600, 720, 262)
        assertEquals(262, roi.w)
        assertEquals(262, roi.h)
        assertEquals(800f, roi.x + roi.w / 2f, 1f)
        assertEquals(400f, roi.y + roi.h / 2f, 1f)
        assertEquals(300f / 262f, roi.scale(300), 0.0001f)
        // A crop wider than the frame is clamped, never negative.
        val huge = farRoi(1600, 720, 5000)
        assertEquals(600, huge.w)
        assertTrue(huge.x >= 0 && huge.y >= 0)
    }
}
