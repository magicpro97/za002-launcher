package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoiTest {

    @Test
    fun farTileAtTheFiftyFiveMetreBandUpscalesInsteadOfShrinking() {
        val roi = farRoi(1600, 720, farCropFor(70f).widthPx) // 70 km/h -> 55 m -> 261 px
        assertEquals(261, roi.w)
        assertEquals(261, roi.h)
        // 300 / 261 > 1: the crop is enlarged, so a 21 px car stays 21 px in the model.
        assertTrue(roi.scale(300) > 1f)
        assertEquals(300f / 261f, roi.scale(300), 0.0001f)
    }

    @Test
    fun ssdFloorMeansTheCropNeverDropsTheBandObject() {
        for (kmh in listOf(30f, 70f, 90f, 110f)) {
            val crop = farCropFor(kmh)
            val inputPx = (1008f / crop.distanceM) * crop.scale // native px * zoom
            // Float arithmetic lands on 20.999998 at the 100 m band; the floor is 21, not 21.0001.
            assertTrue("$kmh km/h gives $inputPx px", inputPx >= 21f - 1e-3f)
        }
        // A car at 50 m is 20 px native: one pixel under the floor, which is why the band exists.
        assertEquals(48f, distanceMeters(MIN_OBJECT_PX, 1.5f, 1600f), 0.5f)
    }

    @Test
    fun nearTileScalesToThreeTenthsAndKeepsTheKerbs() {
        val near = nearRoi(1600, 720)
        assertEquals(0.3f, near.scale(300), 0.001f)
        assertEquals(25.2f, distanceMeters(40f, 1.5f, 1600f), 0.3f)
        assertTrue(near.x < 550 && near.x + near.w > 1150)
    }

    @Test
    fun farTileBoxMapsBackToFramePixels() {
        val roi = farRoi(1600, 720, 300)
        val box = floatArrayOf(0.4f, 0.45f, 0.5f, 0.55f) // ymin, xmin, ymax, xmax in the 300 square
        val rect = roi.toFrame(box, 300, 1600, 720)
        // Scale 1.0 at a 300 px crop: centre of the square is the frame centre, height 30 px.
        assertEquals(800f, rect.cx, 1f)
        assertEquals(30f, rect.height, 0.5f)
    }

    @Test
    fun ttcNeedsRealClosingSpeedAndABlindSpotIsOffCentre() {
        assertEquals(2f, ttcSeconds(10f, 5f)!!, 0.001f)
        assertNull(ttcSeconds(10f, 0.1f))
        assertNull(ttcSeconds(60f, 5f))
        assertFalse(inBlindSpot(800f, 1600f))
        assertFalse(inBlindSpot(1150f, 1600f))
        // The near tile spans 300..1300, so a centre at 350 is the closest a real target can get to
        // the left edge; it must already count as beside the car.
        assertTrue(inBlindSpot(350f, 1600f))
        assertTrue(inBlindSpot(1500f, 1600f))
    }

    @Test
    fun farTileScalesProportionallyOnDownscaledCapture() {
        val slow = farRoi(320, 144, farCropFor(30f).widthPx) // 35 m band
        val med = farRoi(320, 144, farCropFor(70f).widthPx)  // 55 m band
        val fast = farRoi(320, 144, farCropFor(90f).widthPx) // 70 m band
        assertTrue("35 m crop (${slow.w}) must be wider than 55 m (${med.w})", slow.w > med.w)
        assertTrue("55 m crop (${med.w}) must be wider than 70 m (${fast.w})", med.w > fast.w)
        assertTrue("crop must stay within frame bounds", slow.w < 144)
    }
}
