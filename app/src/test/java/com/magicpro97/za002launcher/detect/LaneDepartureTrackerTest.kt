package com.magicpro97.za002launcher.detect

import org.junit.Assert.*
import org.junit.Test

class LaneDepartureTrackerTest {
    private val tracker = LaneDepartureTracker()
    private fun sample(at: Long, offset: Float?, speed: Int = 30, gear: String = "D") =
        tracker.sample(at, at, offset, LaneDrivingSnapshot(gear, speed, false, false, false, at), true)

    @Test
    fun requiresThreeFreshSamplesAndUsesSpeedAndOffsetHysteresis() {
        listOf(0f, -0.01f, 0.06f, 0.07f, 0.08f, 0.11f, 0.01f, -0.10f, 0.40f).forEachIndexed { i, offset ->
            assertNull(sample(i * 100L, offset))
        }
        assertNull(sample(900L, 0.55f, speed = 29))
        assertNull(sample(1_000L, 0.55f))
        assertNull(sample(1_000L, 0.55f))
        assertNull(sample(1_100L, 0.55f))
        assertEquals(LaneDepartureSide.LEFT, sample(1_200L, 0.55f)?.side)
        sample(1_300L, 0.31f, speed = 27)
        assertNotNull(tracker.active)
        sample(1_400L, 0.30f)
        assertNull(tracker.active)
        assertNull(sample(1_500L, -0.55f))
        assertNull(sample(1_600L, -0.55f))
        assertNull(sample(1_700L, -0.55f))
        assertNull(sample(6_000L, -0.55f))
        assertNull(sample(6_100L, -0.55f))
        assertEquals(LaneDepartureSide.RIGHT, sample(6_200L, -0.55f)?.side)
        sample(6_300L, -0.5f, speed = 26)
        assertNull(tracker.active)
    }

    @Test
    fun missesDirectionChangesAndSignalHoldResetConfirmation() {
        assertNull(sample(100L, 0.55f))
        assertNull(sample(200L, null))
        assertNull(sample(300L, 0.55f))
        assertNull(sample(400L, -0.55f))
        tracker.refresh(500L, LaneDrivingSnapshot("D", 45, false, false, true, 500L), true)
        assertNull(sample(700L, -0.55f))
        assertNull(sample(1_400L, -0.55f))
        assertNull(sample(1_600L, -0.55f, gear = "R"))
        tracker.refresh(1_700L, LaneDrivingSnapshot("D", 45, true, false, false, 1_700L), true)
        assertNull(sample(1_800L, -0.55f))
        assertNull(sample(1_900L, -0.55f))
        assertNotNull(sample(2_000L, -0.55f))
        tracker.refresh(2_100L, LaneDrivingSnapshot("D", 45, false, true, false, 2_100L), true)
        assertNull(tracker.active)
    }

    @Test
    fun replaysOldLogOffsetsAndDropsEpisodesAcrossSourceInterruptions() {
        // Offsets of the legacy warning lines in both Dec 17 exports.
        val offsets = listOf(.12f, .22f, .11f, .01f, .24f, .06f, .18f, .08f, .15f,
            .07f, .12f, -.10f, .02f, -.09f, .05f)
        offsets.forEachIndexed { index, offset -> assertNull(sample(100L * index, offset)) }
        for ((index, gear) in listOf("P", "N", "R").withIndex()) {
            repeat(3) { assertNull(sample(2_000L + index * 500 + it * 100, .55f, gear = gear)) }
        }
        val stale = LaneDrivingSnapshot("D", 35, false, false, false, 0)
        assertNull(tracker.sample(5_000, 5_000, .55f, stale, true))
        assertNull(sample(5_100, .55f))
        assertNull(sample(5_200, .55f))
        tracker.refresh(5_250, stale.copy(atMs = 5_250), enabled = false)
        assertNull(sample(5_300, .55f))
        assertNull(sample(5_400, null))
        assertNull(sample(5_500, .55f))
        assertNull(sample(5_600, .55f))
        assertEquals(LaneDepartureSide.LEFT, sample(5_700, .55f)?.side)
        assertNull(sample(5_800, .55f))
    }
}
