package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.BoxReject
import com.magicpro97.za002launcher.domain.adas.MAX_BOX_AREA_FRAC
import com.magicpro97.za002launcher.domain.adas.MIN_OBJECT_PX
import com.magicpro97.za002launcher.domain.adas.SIDE_DUPLICATE_CONTAIN
import com.magicpro97.za002launcher.domain.adas.SIDE_TILE_LARGE_UP_MAX
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.iou
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.boxReject
import com.magicpro97.za002launcher.domain.adas.isValidBox
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [Warning.isValidBox] — the shared geometric filter that rejects full-frame and
 * edge-hugging artifacts before they reach the [Tracker].
 *
 * Root cause reference: FrameDetector.kt:22 `NEAR_THRESHOLD = 0.32f` lowers the confidence gate
 * enough for the model to output full-frame boxes [0,0,1,1] at ~0.33 confidence. Without this
 * filter those boxes produce `distanceMeters < 1m → RED → COLLISION alert` on every frame.
 */
class WarningFilterTest {

    // Helper — creates a Warning with minimal valid fields.
    private fun w(l: Float, t: Float, r: Float, b: Float) = Warning(
        objectClass = ObjectClass.CAR,
        confidence = 0.5f,
        left = l, top = t, right = r, bottom = b,
        distanceM = 10f,
        level = WarnLevel.YELLOW,
    )

    @Test
    fun normalBoxPassesFilter() {
        // A car occupying the right third of the frame — normal detection.
        val box = w(210f, 36f, 310f, 108f)  // 100×72 px = 15.6% of 320×144
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun fullFrameBoxIsRejected() {
        // SSD artifact: box maps to [0, 0, 1, 1] after tile mapping — 100% area, 4 edges.
        val box = w(0f, 0f, 320f, 144f)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun boxExceeding55PercentAreaIsRejected() {
        // 56% area — just over MAX_BOX_AREA_FRAC = 0.55.
        // 258×100 = 25800 / 46080 = 55.99%
        val box = w(0f, 0f, 258f, 100f)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun boxBelow55PercentAreaPasses() {
        // 54% area — just under threshold.
        // 253×99 = 25047 / 46080 = 54.4%
        val box = w(0f, 0f, 253f, 99f)
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun threeEdgeHuggingBoxIsRejected() {
        // Box touches left, top, and right within BOX_EDGE_FRAC (2%) = 6.4 px wide.
        // Right edge at 320 (frame width) = within 2%.
        val box = w(0f, 0f, 320f, 100f)  // left, top, right all within 2%
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun twoEdgeHuggingBoxPasses() {
        // A box in the top-left corner — only 2 edges. Should pass.
        val box = w(0f, 0f, 80f, 60f)  // left + top only
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun tooSmallWidthIsRejected() {
        // Width one pixel below MIN_OBJECT_PX = 21f.
        val box = w(50f, 50f, 50f + MIN_OBJECT_PX - 1f, 50f + MIN_OBJECT_PX)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun tooSmallHeightIsRejected() {
        val box = w(50f, 50f, 50f + MIN_OBJECT_PX, 50f + MIN_OBJECT_PX - 1f)
        assertFalse(box.isValidBox(320f, 144f))
    }

    @Test
    fun exactMinSizeBoxPasses() {
        val box = w(50f, 50f, 50f + MIN_OBJECT_PX, 50f + MIN_OBJECT_PX)
        assertTrue(box.isValidBox(320f, 144f))
    }

    @Test
    fun nearThresholdLoweredScenario() {
        // With NEAR_THRESHOLD = 0.32f the model outputs a near-full-frame box at confidence 0.33.
        // This was the actual symptom: constant RED collision alert every frame.
        val fullFrame = w(2f, 1f, 318f, 143f)  // hugs left, top, right, bottom — 4 edges
        assertFalse("Near-full-frame box must be filtered", fullFrame.isValidBox(320f, 144f))
    }

    @Test
    fun realCarBoxAtCloseRangePassesFilter() {
        // Car at ~8 m taking about 20% of frame width, 25% height = 5% area.
        val carBox = w(120f, 50f, 184f, 86f)  // 64×36 = 2304 px = 5% of 46080
        assertTrue(carBox.isValidBox(320f, 144f))
    }

    @Test
    fun rearSidewalkCurbOversizedLowerCornerBoxIsRejectedWhileRealRearCarsPass() {
        val fw = 640f
        val fh = 360f
        // Giant red-brick sidewalk/curb FP in lower-left corner of REAR (x=0.06..0.48, y=0.22..0.78 -> area ~23.5%, cx=0.27).
        val leftCurbFp = w(fw * 0.06f, fh * 0.22f, fw * 0.48f, fh * 0.78f)
        assertFalse("REAR lower-left sidewalk FP must be rejected", leftCurbFp.isValidBox(fw, fh, SurroundSide.REAR))
        // Symmetric lower-right curb FP also rejected on REAR.
        val rightCurbFp = w(fw * 0.52f, fh * 0.24f, fw * 0.94f, fh * 0.78f)
        assertFalse("REAR lower-right sidewalk FP must be rejected", rightCurbFp.isValidBox(fw, fh, SurroundSide.REAR))
        // FRONT is unaffected by the REAR curb guard (zero FRONT regression).
        assertTrue("FRONT must stay unaffected", leftCurbFp.isValidBox(fw, fh, SurroundSide.FRONT))

        // Real close car centered directly behind in REAR (e.g. 07-50-30 yellow VinFast, cx=0.50, area ~16%, bottom=0.74) MUST pass!
        val realCloseCenterCar = w(fw * 0.30f, fh * 0.34f, fw * 0.70f, fh * 0.74f)
        assertTrue("Real centered close car in REAR must pass", realCloseCenterCar.isValidBox(fw, fh, SurroundSide.REAR))

        // Real passing black SUV at right corner of REAR (17-08-05_004/005, x=0.75..0.98, y=0.30..0.60, area ~7%) MUST pass!
        val realCornerSuv = w(fw * 0.75f, fh * 0.30f, fw * 0.98f, fh * 0.60f)
        assertTrue("Real corner passing SUV in REAR must pass", realCornerSuv.isValidBox(fw, fh, SurroundSide.REAR))
    }

    @Test
    fun sideHeartbeatSeparatesLowScoresAndLargeBoxesAndClearsCounts() {
        val stats = DetectionStats()
        stats.candidate(null, 0.97f)
        stats.candidate(ObjectClass.CAR, 0.44f)
        stats.frame(false, 0)
        assertEquals("1/0 v44 2/1/0/0/0", stats.drain())
        stats.candidate(ObjectClass.TRUCK, 0.76f)
        stats.candidate(ObjectClass.PEDESTRIAN, 0.91f)
        stats.frame(false, 2)
        val large = w(0f, 0f, 258f, 100f).copy(objectClass = ObjectClass.TRUCK, confidence = 0.76f)
        stats.afterNms(large.boxReject(320f, 144f, SurroundSide.LEFT), large)
        val person = w(210f, 36f, 310f, 108f).copy(objectClass = ObjectClass.PEDESTRIAN, confidence = 0.91f)
        stats.afterNms(person.boxReject(320f, 144f, SurroundSide.LEFT), person)
        assertEquals("1/0 v76 2/2/2/2/1 drop=0/1/0/0/0 reject=LARGE:TRUCK76@0,0,258x100 kept=PEDESTRIAN91@210,36,100x72", stats.drain())
        val held = Track(7, person, 0f, 0f, emptyList(), consecutiveMisses = 1)
        assertEquals("- live=1:#7m1=PEDESTRIAN91@210,36,100x72", stats.drain(listOf(held)))
        assertEquals("-", stats.drain())
    }

    @Test
    fun letterboxIsUndoneBeforeCheckingShortEdgeAndReportingSmallVehicles() {
        val roi = nearRoi(320, 180)
        // Centered 30x22 model pixels become 28.2x20.68 frame pixels, just below the gate.
        val rect = roi.toFrame(floatArrayOf(139f / 300, .45f, 161f / 300, .55f), 300, 320, 180)
        val small = w(rect.left, rect.top, rect.right, rect.bottom)
        val stats = DetectionStats()
        stats.frame(false, 1)
        stats.afterNms(small.boxReject(320f, 180f, SurroundSide.FRONT), small)
        assertTrue(stats.drain().contains("reject=SMALL:CAR50@"))
        // Rounded FRONT box from the Dec 19 night DVR replay.
        assertTrue(w(133f, 35f, 209f, 83f).isValidBox(320f, 180f, SurroundSide.FRONT))
        stats.frame(false, 0)
        assertEquals("1/0 v0 0/0/0/0/0", stats.drain())
    }

    @Test
    fun frontHeartbeatCountsFarTilesAndNmsSuppression() {
        val stats = DetectionStats()
        repeat(2) { stats.candidate(ObjectClass.CAR, 0.7f) }
        stats.frame(true, 2)
        stats.afterNms(null, w(133f, 35f, 209f, 83f).copy(confidence = 0.7f))
        stats.frame(false, 0)
        assertEquals("2/1 v70 2/2/2/1/1 kept=CAR70@133,35,76x48", stats.drain())
    }

    @Test
    fun sideTileLargeUpAdmitsRealCarsUpToNinetyPercentOfTheTileAndKeepsTheFrameRule() {
        assertEquals(0.90f, SIDE_TILE_LARGE_UP_MAX)
        assertEquals(0.55f, MAX_BOX_AREA_FRAC)
        val tile = uprightSideRoi(SurroundSide.LEFT, CameraSlot(2, 270), 320, 180)!!
        assertEquals(180 * 108, tile.w * tile.h)
        val area = (tile.w * tile.h).toFloat()
        // Replay boxes on real cars ~2 m beside (17-08-05 LEFT f45: 56% tile, 17-48-57 LEFT f25: 71%):
        // rejected at 0.55, admitted now, and clean under the unchanged frame-level checks.
        for (car in listOf(w(31f, 15f, 176f, 90f), w(122f, 7f, 271f, 100f))) {
            assertFalse(car.exceedsSideTile(tile))
            assertEquals(null, car.boxReject(320f, 180f, SurroundSide.LEFT))
        }
        // Just under / over 0.90 of the tile (180 wide): 96 px tall = 0.889, 98 px tall = 0.907.
        assertFalse(w(19f, 0f, 199f, 96f).exceedsSideTile(tile))
        assertTrue(w(19f, 0f, 199f, 98f).exceedsSideTile(tile))
        // The night ego-view artifact spills into the letterbox: 117% of the tile, still LARGE_UP.
        assertTrue(w(19f, 0f, 199f, 126.7f).exceedsSideTile(tile))
        // A 0.90-tile box is ~30% of the frame, so the frame rule alone would not catch it ...
        assertEquals(0.30f, SIDE_TILE_LARGE_UP_MAX * area / (320f * 180f), 0.01f)
        // ... and a box over 55% of the frame is still LARGE on any side.
        assertEquals(BoxReject.LARGE, w(19f, 0f, 301f, 151f).boxReject(320f, 180f, SurroundSide.LEFT))
    }

    @Test
    fun sideTileDropsTheOversizedCopyOfABoxItContainsButKeepsALoneLargeBox() {
        assertEquals(0.60f, SIDE_DUPLICATE_CONTAIN)
        val tile = uprightSideRoi(SurroundSide.LEFT, CameraSlot(2, 270), 320, 180)!!
        // 17-08-05 LEFT f41: the SUV's normal box and a 0.90-tile copy around it (IoU ~0.31-0.40).
        val normal = w(71f, 9f, 160f, 70f)
        val copy = w(26f, 3f, 183f, 114f)
        assertTrue(iou(normal, copy) < 0.5f)
        assertEquals(listOf(normal), listOf(copy, normal).dropSideDuplicates(tile))
        val tracker = Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)
        assertEquals(1, tracker.update(listOf(copy, normal).dropSideDuplicates(tile), nowMs = 0).tracks.size)

        // 17-48-57 LEFT f25: a close car seen only as a large box keeps its box.
        val lone = w(122f, 7f, 271f, 100f)
        assertEquals(listOf(lone), listOf(lone).dropSideDuplicates(tile))

        // A large box beside an unrelated box (covers 33% of it) or over another class: both stay.
        val neighbour = w(150f, 20f, 230f, 60f)
        val bigLeft = w(31f, 15f, 176f, 90f)
        assertEquals(listOf(bigLeft, neighbour), listOf(bigLeft, neighbour).dropSideDuplicates(tile))
        val rider = w(80f, 20f, 120f, 70f).copy(objectClass = ObjectClass.PEDESTRIAN)
        assertEquals(listOf(bigLeft, rider), listOf(bigLeft, rider).dropSideDuplicates(tile))

        // Under the old 0.55-tile size a box is never treated as a copy, even if it contains another.
        val medium = w(70f, 10f, 160f, 90f)
        assertEquals(listOf(medium, normal.copy(left = 80f, right = 150f)), listOf(medium, normal.copy(left = 80f, right = 150f)).dropSideDuplicates(tile))
    }
}
