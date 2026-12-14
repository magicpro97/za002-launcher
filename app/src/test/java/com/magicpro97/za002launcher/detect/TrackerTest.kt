package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ids by IoU, velocity sign and the ghost fade: the rules the ghost/arrow overlay stands on. */
class TrackerTest {

    private fun box(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        objectClass: ObjectClass = ObjectClass.CAR,
    ) = Warning(objectClass, 0.8f, left, top, right, bottom, 12f, WarnLevel.YELLOW)

    @Test
    fun overlappingBoxKeepsItsIdAndMeasuredMotion() {
        val tracker = Tracker()
        val first = tracker.update(listOf(box(100f, 40f, 160f, 100f)), nowMs = 0)
        assertEquals(1, first.tracks.single().id)
        assertEquals(0f, first.tracks.single().vxPxPerS)

        // 30 px right in one second: the arrow must point +x and the trail must hold the old box.
        val second = tracker.update(listOf(box(130f, 40f, 190f, 100f)), nowMs = 1000)
        val track = second.tracks.single()
        assertEquals(1, track.id)
        assertEquals(30f, track.vxPxPerS, 0.01f)
        assertEquals(0f, track.vyPxPerS, 0.01f)
        assertEquals(1, track.trail.size)
        assertEquals(100f, track.trail.first().left, 0.01f)

        // Third frame: the trail grows, older box first, capped at TRAIL_LEN.
        var scene = second
        repeat(4) { i ->
            scene = tracker.update(listOf(box(130f + 10f * (i + 1), 40f, 190f + 10f * (i + 1), 100f)), 2000L + i * 333)
        }
        assertEquals(TRAIL_LEN, scene.tracks.single().trail.size)
        assertTrue(scene.tracks.single().trail.first().left < scene.tracks.single().warning.left)
    }

    @Test
    fun aDifferentClassNeverInheritsTheId() {
        val tracker = Tracker()
        tracker.update(listOf(box(100f, 40f, 160f, 100f)), nowMs = 0)
        val scene = tracker.update(
            listOf(box(100f, 40f, 160f, 100f, ObjectClass.PEDESTRIAN)),
            nowMs = 333,
        )
        assertEquals(2, scene.tracks.single().id)
    }

    @Test
    fun aMissedFrameHoldsTheBoxThenItBecomesAGhostThatFadesOut() {
        val tracker = Tracker(ghostMs = 1000, holdMs = 300)
        tracker.update(listOf(box(100f, 40f, 160f, 100f)), nowMs = 0)
        // One missed frame: still drawn, faded, same id - this is what stopped the boxes blinking.
        val held = tracker.update(emptyList(), nowMs = 200)
        val still = held.tracks.single()
        assertEquals(1, still.id)
        assertTrue("held box must fade: ${still.hold}", still.hold in 0f..0.9f)
        assertTrue(held.ghosts.isEmpty())
        // Past the hold window it leaves as a ghost, and dies ghostMs after that.
        val gone = tracker.update(emptyList(), nowMs = 400)
        assertTrue(gone.tracks.isEmpty())
        // The ghost starts at full alpha and fades over ghostMs, so it is drawn, not blinked out.
        assertEquals(1f, gone.ghosts.single().alpha, 0.001f)
        assertTrue(tracker.update(emptyList(), nowMs = 1400).ghosts.isEmpty())
    }

    @Test
    fun iouIsZeroForTouchingBoxesAndOneForTheSameBox() {
        val a = box(0f, 0f, 100f, 100f)
        assertEquals(1f, iou(a, a), 0.001f)
        assertEquals(0f, iou(a, box(100f, 0f, 200f, 100f)), 0.001f)
        // Half overlap: 50*100 / (10000 + 10000 - 5000)
        assertEquals(5000f / 15000f, iou(a, box(50f, 0f, 150f, 100f)), 0.001f)
    }

    @Test
    fun antiFlickerHoldsAcrossSlowCarFramesAndFiltersOneFrameGhosts() {
        val tracker = Tracker(holdMs = 1100, minHits = 2)
        // Low-confidence far false positive appears for 1 frame -> suppressed (no ghost blink).
        val glare = Warning(ObjectClass.CAR, 0.35f, 100f, 50f, 130f, 80f, 25f, WarnLevel.YELLOW)
        assertTrue(tracker.update(listOf(glare), nowMs = 0).tracks.isEmpty())
        // Real car seen on frame 2 confirms and holds across a 450 ms missed frame (e.g. UIS8581A FAR_STEP=2).
        val confirmed = tracker.update(listOf(glare.copy(left = 104f, right = 134f)), nowMs = 380)
        assertEquals(1, confirmed.tracks.size)
        val id = confirmed.tracks.single().id
        val missed = tracker.update(emptyList(), nowMs = 830) // 450 ms gap > old 300 ms HOLD_MS!
        assertEquals(1, missed.tracks.size)
        assertEquals(id, missed.tracks.single().id)
        // Reappears on frame 4 after moving right -> keeps the SAME id without creating a new blink!
        val rejoined = tracker.update(listOf(glare.copy(left = 116f, right = 146f)), nowMs = 1200)
        assertEquals(1, rejoined.tracks.size)
        assertEquals(id, rejoined.tracks.single().id)
    }

    @Test
    fun closeOrHighConfidenceHazardConfirmsImmediately() {
        assertEquals(0.68f, BOX_EMA, 1e-4f)
        assertEquals(0.42f, INSTANT_CONFIRM_CONF, 1e-4f)
        assertEquals(18f, INSTANT_CONFIRM_M, 1e-4f)
        assertEquals(2_800L, SURROUND_HOLD_MS)
        assertEquals(1, SURROUND_MIN_HITS)
        assertEquals(0.34f, SURROUND_MIN_CONF, 1e-4f)

        val tracker = Tracker(holdMs = 1100, minHits = 2)
        // Conf >= 0.42 confirms on hit 1 even at 25 m.
        val midConfFar = Warning(ObjectClass.CAR, 0.43f, 140f, 90f, 165f, 130f, 25f, WarnLevel.YELLOW)
        assertEquals(1, tracker.update(listOf(midConfFar), nowMs = 0).tracks.size)

        // Within 18 m confirms on hit 1 even with lower fisheye confidence (0.35).
        tracker.reset()
        val within18m = Warning(ObjectClass.MOTORCYCLE, 0.35f, 140f, 90f, 165f, 130f, 16f, WarnLevel.YELLOW)
        assertEquals(1, tracker.update(listOf(within18m), nowMs = 0).tracks.size)
    }

    @Test
    fun secondarySurroundTrackerConfirmsOnFirstHitAndFiltersSubThresholdNoise() {
        val sideTracker = Tracker(
            holdMs = SURROUND_HOLD_MS,
            minHits = SURROUND_MIN_HITS,
            minConfidence = SURROUND_MIN_CONF,
        )
        // Below 0.34 confidence is dropped cleanly.
        val weakNoise = Warning(ObjectClass.CAR, 0.31f, 80f, 60f, 160f, 120f, 9f, WarnLevel.ORANGE)
        assertTrue(sideTracker.update(listOf(weakNoise), nowMs = 0).tracks.isEmpty())

        // >= 0.34 confirms immediately on hit #1 so 4-way cycle never starves blind-spot/rear tracks.
        val sideMoto = Warning(ObjectClass.MOTORCYCLE, 0.36f, 80f, 60f, 150f, 120f, 11f, WarnLevel.YELLOW)
        val first = sideTracker.update(listOf(sideMoto), nowMs = 100)
        assertEquals(1, first.tracks.size)
        // Still held 2500 ms later (within SURROUND_HOLD_MS = 2800 ms).
        assertEquals(1, sideTracker.update(emptyList(), nowMs = 2_600L).tracks.size)
        // Expires cleanly past 2800 ms.
        assertTrue(sideTracker.update(emptyList(), nowMs = 3_000L).tracks.isEmpty())
    }
}
