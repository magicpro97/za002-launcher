package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.ALERT_EXIT_MISSES
import com.magicpro97.za002launcher.domain.adas.BOX_EMA
import com.magicpro97.za002launcher.domain.adas.FAR_FAST_CONFIRM_CONF
import com.magicpro97.za002launcher.domain.adas.GHOST_MS
import com.magicpro97.za002launcher.domain.adas.INSTANT_CONFIRM_CONF
import com.magicpro97.za002launcher.domain.adas.INSTANT_CONFIRM_M
import com.magicpro97.za002launcher.domain.adas.LIVE_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.NEAR_LATCH_M
import com.magicpro97.za002launcher.domain.adas.NEAR_LATCH_MS
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.TRAIL_LEN
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.iou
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

    // ── Track confirm + hysteresis (phase 2 requirements) ────────────────────────────────────

    @Test
    fun singleDetectionDoesNotTriggerAlert() {
        // Requirement: 3 consecutive frames to enter alert.
        // Use conf=0.3 (<INSTANT_CONFIRM_CONF=0.42) and dist=25m (>INSTANT_CONFIRM_M=18) to avoid instant confirm.
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val car = Warning(ObjectClass.CAR, 0.3f, 100f, 50f, 160f, 110f, 25f, WarnLevel.YELLOW)
        // Frame 1: not confirmed.
        assertTrue("1st frame must not be confirmed", tracker.update(listOf(car), 0).tracks.isEmpty())
        // Frame 2: still not confirmed (needs 3 hits).
        assertTrue("2nd frame must not be confirmed", tracker.update(listOf(car.copy(left = 102f, right = 162f)), 400).tracks.isEmpty())
    }

    @Test
    fun threeConsecutiveFramesEnterAlert() {
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val car = Warning(ObjectClass.CAR, 0.3f, 100f, 50f, 160f, 110f, 25f, WarnLevel.YELLOW)
        tracker.update(listOf(car), 0)
        tracker.update(listOf(car.copy(left = 102f, right = 162f)), 400)
        val after3 = tracker.update(listOf(car.copy(left = 104f, right = 164f)), 800)
        assertEquals("3 consecutive hits must confirm", 1, after3.tracks.size)
        assertEquals(0, after3.tracks.single().consecutiveMisses)
    }

    @Test
    fun alertExitsAfterEightConsecutiveMisses() {
        // Requirement: 8 consecutive misses to exit alert.
        // Use non-instant conf/dist so only hit count drives confirm.
        // Use holdMs=5000 to outlast 8 misses at 400ms each (8*400=3200 < 5000ms) so the
        // expiry comes from ALERT_EXIT_MISSES, not from the hold window.
        val tracker = Tracker(holdMs = 5000L, minHits = LIVE_MIN_HITS)
        val car = Warning(ObjectClass.CAR, 0.3f, 100f, 50f, 160f, 110f, 25f, WarnLevel.YELLOW)
        // Confirm the track over 3 hits.
        for (i in 0 until LIVE_MIN_HITS) {
            tracker.update(listOf(car.copy(left = 100f + i * 2, right = 160f + i * 2)), (i * 400).toLong())
        }
        // Last confirmed hit at t = (LIVE_MIN_HITS-1)*400 = 800ms.
        val lastHitMs = (LIVE_MIN_HITS - 1) * 400L
        // Frame LIVE_MIN_HITS: still matches, confirms.
        var scene = tracker.update(listOf(car.copy(left = 100f + LIVE_MIN_HITS * 2, right = 160f + LIVE_MIN_HITS * 2)), lastHitMs + 400L)
        assertEquals("confirmed", 1, scene.tracks.size)
        val matchedAtMs = lastHitMs + 400L
        // Produce 7 misses — still below ALERT_EXIT_MISSES = 8.
        for (miss in 1..7) {
            scene = tracker.update(emptyList(), matchedAtMs + miss * 400L)
            assertEquals("miss $miss < $ALERT_EXIT_MISSES: track should still be in scene", 1, scene.tracks.size)
        }
        // 8th miss: should drop the track from alert (consecutiveMisses = 8 >= ALERT_EXIT_MISSES).
        val after8miss = tracker.update(emptyList(), matchedAtMs + 8 * 400L)
        assertTrue(
            "After $ALERT_EXIT_MISSES consecutive misses, track must exit alert set",
            after8miss.tracks.isEmpty(),
        )
    }

    @Test
    fun farTileHitNeedsTwoSightingsThenHoldsTwiceAsLong() {
        // Far tile runs every other FRONT tick; 0.32+ needs two sightings (not three, not one glare).
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val truck = Warning(ObjectClass.TRUCK, 0.34f, 150f, 50f, 180f, 62f, 30f, WarnLevel.YELLOW, farTile = true)
        assertTrue("one far sighting must not confirm", tracker.update(listOf(truck), nowMs = 0).tracks.isEmpty())
        val second = tracker.update(listOf(truck), nowMs = 1_300)
        assertEquals("second far sighting confirms", 1, second.tracks.size)
        assertEquals(0, second.tracks.single().consecutiveMisses)
        assertTrue("farTile flag must survive smoothing", second.tracks.single().warning.farTile)
        // 2x hold bridges the 1.1-1.3 s far cadence, then ghost fades and clears.
        assertEquals(1, tracker.update(emptyList(), nowMs = 1_300 + LIVE_HOLD_MS * 2).tracks.size)
        val pastHold = tracker.update(emptyList(), nowMs = 1_300 + LIVE_HOLD_MS * 2 + 1)
        assertTrue(pastHold.tracks.isEmpty())
        assertEquals(1, pastHold.ghosts.size)
        assertTrue(tracker.update(emptyList(), nowMs = 1_300 + LIVE_HOLD_MS * 2 + 1 + GHOST_MS).ghosts.isEmpty())
    }

    @Test
    fun farTileBelowFastThresholdStillNeedsThreeHits() {
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val weak = Warning(ObjectClass.CAR, 0.31f, 100f, 50f, 160f, 110f, 25f, WarnLevel.YELLOW, farTile = true)
        assertTrue(tracker.update(listOf(weak), nowMs = 0).tracks.isEmpty())
        assertTrue("0.31 must not fast-confirm on hit 2", tracker.update(listOf(weak), nowMs = 400).tracks.isEmpty())
        assertEquals("third hit confirms", 1, tracker.update(listOf(weak), nowMs = 800).tracks.size)

        // Exactly at the fast threshold needs only two sightings.
        val edge = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val atThreshold = weak.copy(confidence = FAR_FAST_CONFIRM_CONF)
        assertTrue(edge.update(listOf(atThreshold), nowMs = 0).tracks.isEmpty())
        assertEquals(1, edge.update(listOf(atThreshold), nowMs = 400).tracks.size)
    }

    @Test
    fun farTileOneFrameGlareAbove18mNeverConfirmsOrGhosts() {
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val glare = Warning(ObjectClass.CAR, 0.34f, 140f, 50f, 170f, 65f, 25f, WarnLevel.YELLOW, farTile = true)
        assertTrue(tracker.update(listOf(glare), nowMs = 0).tracks.isEmpty())
        assertTrue(tracker.update(emptyList(), nowMs = LIVE_HOLD_MS * 2 + 100).tracks.isEmpty())
        assertTrue(tracker.update(emptyList(), nowMs = LIVE_HOLD_MS * 2 + 2_000).ghosts.isEmpty())
    }

    @Test
    fun farTileMovingTargetConfirmsAcrossOnePointThreeSecondGap() {
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val first = Warning(ObjectClass.TRUCK, 0.34f, 150f, 50f, 180f, 62f, 30f, WarnLevel.YELLOW, farTile = true)
        val moved = first.copy(left = 170f, right = 200f)
        assertTrue(tracker.update(listOf(first), nowMs = 0).tracks.isEmpty())
        val second = tracker.update(listOf(moved), nowMs = 1_300)
        assertEquals(1, second.tracks.size)
        assertEquals(1, second.tracks.single().id)
        assertTrue("motion must keep the track moving right", second.tracks.single().vxPxPerS > 0f)
    }

    @Test
    fun nearFarAlternationKeepsFarHoldStickyPerTrack() {
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val far = Warning(ObjectClass.CAR, 0.34f, 100f, 50f, 160f, 100f, 25f, WarnLevel.YELLOW, farTile = true)
        val near = far.copy(confidence = 0.80f, farTile = false)
        assertTrue(tracker.update(listOf(far), nowMs = 0).tracks.isEmpty())
        val confirmed = tracker.update(listOf(near), nowMs = 400)
        assertEquals(1, confirmed.tracks.size)
        assertTrue("near match must not clear farTile", confirmed.tracks.single().warning.farTile)
        // A miss 1.6 s later is past the near hold (1.15 s) but still inside the sticky far hold (2.3 s).
        assertEquals(1, tracker.update(emptyList(), nowMs = 2_000).tracks.size)
        assertTrue(tracker.update(emptyList(), nowMs = 400 + LIVE_HOLD_MS * 2 + 1).tracks.isEmpty())

        // The reverse swap (near-born track matched by a far box) must also latch farTile.
        val nearFirst = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        assertEquals(1, nearFirst.update(listOf(near), nowMs = 0).tracks.size)
        val switched = nearFirst.update(listOf(far), nowMs = 400)
        assertEquals(1, switched.tracks.size)
        assertTrue("far match must latch farTile", switched.tracks.single().warning.farTile)
    }

    @Test
    fun consecutiveMissCounterResetsOnRematch() {
        val tracker = Tracker(holdMs = LIVE_HOLD_MS, minHits = LIVE_MIN_HITS)
        val car = Warning(ObjectClass.CAR, 0.3f, 100f, 50f, 160f, 110f, 25f, WarnLevel.YELLOW)
        for (i in 0 until LIVE_MIN_HITS) {
            tracker.update(listOf(car.copy(left = 100f + i * 2, right = 160f + i * 2)), (i * 400).toLong())
        }
        // Last hit was at t = (LIVE_MIN_HITS-1)*400. LIVE_HOLD_MS = 1150ms allows ~2 missed frames at 400ms.
        // Use 2 misses (within holdMs) then rematch to verify consecutiveMisses resets.
        val base = (LIVE_MIN_HITS - 1) * 400L   // last seen frame time
        tracker.update(emptyList(), base + 400L)  // miss 1 at base+400
        tracker.update(emptyList(), base + 800L)  // miss 2 at base+800 (goneMs=800 < 1150)
        // Re-match: consecutiveMisses must reset to 0.
        val rematch = tracker.update(listOf(car.copy(left = 112f, right = 172f)), base + 1000L)
        assertEquals(1, rematch.tracks.size)
        assertEquals(0, rematch.tracks.single().consecutiveMisses)
    }

    private fun surround() = Tracker(
        holdMs = SURROUND_HOLD_MS,
        minHits = SURROUND_MIN_HITS,
        minConfidence = SURROUND_MIN_CONF,
    )

    private fun side(distanceM: Float, shift: Float = 0f) =
        Warning(ObjectClass.CAR, 0.6f, 70f + shift, 4f, 172f + shift, 73f, distanceM, WarnLevel.RED)

    /** The 17-08-05 LEFT shape: a tile-wide LARGE_UP box swallowing the confirmed car. */
    private val oversized = Warning(ObjectClass.CAR, 0.56f, 19f, 0f, 191f, 123f, 1.5f, WarnLevel.RED)

    @Test
    fun nearLatchKeepsAClosingConfirmedTrackAliveOnOversizedEvidenceThenLetsGo() {
        assertEquals(3f, NEAR_LATCH_M)
        assertEquals(3_000L, NEAR_LATCH_MS)
        val tracker = surround()
        tracker.update(listOf(side(2.9f)), nowMs = 0)
        val seen = tracker.update(listOf(side(2.6f, shift = 2f)), nowMs = 400).tracks.single()
        assertTrue("closing", seen.closingMps > 0f)

        // SSD loses the car; only the oversized box remains, long past the 2.8 s hold.
        val lastSeen = 400L
        var t = lastSeen
        while (t + 400 <= lastSeen + SURROUND_HOLD_MS + NEAR_LATCH_MS) {
            t += 400
            val held = tracker.update(emptyList(), t, evidence = listOf(oversized)).tracks.single()
            assertEquals(seen.id, held.id)
            // Evidence never moves the box or ages the track.
            assertEquals(seen.warning.left, held.warning.left, 0.001f)
            assertEquals(seen.warning.bottom, held.warning.bottom, 0.001f)
            assertEquals(seen.warning.distanceM, held.warning.distanceM, 0.001f)
            assertEquals(0, held.consecutiveMisses)
        }
        assertTrue("latched past the plain hold", t > lastSeen + SURROUND_HOLD_MS)
        val released = tracker.update(emptyList(), lastSeen + SURROUND_HOLD_MS + NEAR_LATCH_MS + 1, evidence = listOf(oversized))
        assertTrue(released.tracks.isEmpty())
        assertEquals(1, released.ghosts.size)
    }

    @Test
    fun nearLatchReleasesAsSoonAsTheEvidenceStopsPastTheHold() {
        val tracker = surround()
        tracker.update(listOf(side(2.9f)), nowMs = 0)
        tracker.update(listOf(side(2.6f, shift = 2f)), nowMs = 400)
        assertEquals(1, tracker.update(emptyList(), 400 + SURROUND_HOLD_MS + 500, evidence = listOf(oversized)).tracks.size)
        assertTrue(tracker.update(emptyList(), 400 + SURROUND_HOLD_MS + 900).tracks.isEmpty())
    }

    @Test
    fun oversizedEvidenceAloneNeverCreatesATrack() {
        val tracker = surround()
        repeat(5) { i ->
            val scene = tracker.update(emptyList(), i * 400L, evidence = listOf(oversized))
            assertTrue(scene.tracks.isEmpty())
            assertTrue(scene.ghosts.isEmpty())
        }
        assertEquals(0, tracker.issuedIds)
    }

    @Test
    fun nearLatchIgnoresTracksBeyondNearLatchMOrNotClosing() {
        val far = surround()
        far.update(listOf(side(6.5f)), nowMs = 0)
        far.update(listOf(side(6f, shift = 2f)), nowMs = 400)
        assertTrue(far.update(emptyList(), 400 + SURROUND_HOLD_MS + 100, evidence = listOf(oversized)).tracks.isEmpty())

        val receding = surround()
        receding.update(listOf(side(2.4f)), nowMs = 0)
        receding.update(listOf(side(2.8f, shift = 2f)), nowMs = 400)
        assertTrue(receding.update(emptyList(), 400 + SURROUND_HOLD_MS + 100, evidence = listOf(oversized)).tracks.isEmpty())
    }
}
