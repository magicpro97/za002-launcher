package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LaneDepartureSide
import com.magicpro97.za002launcher.domain.adas.LaneDrivingSnapshot
import org.junit.Assert.*
import org.junit.Test

class LaneDepartureTrackerTest {
    private val tracker = LaneDepartureTracker()
    private fun sample(
        at: Long,
        offset: Float?,
        speed: Int = 30,
        gear: String = "D",
        frameAt: Long = at,
        drivingAt: Long = at,
        left: Boolean = false,
        right: Boolean = false,
        hazard: Boolean = false,
        enabled: Boolean = true,
    ) = tracker.sample(
        now = at,
        frameAtMs = frameAt,
        offset = offset,
        driving = LaneDrivingSnapshot(gear, speed, left, right, hazard, drivingAt),
        enabled = enabled,
    )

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
    fun directionChangesAndSignalHoldResetConfirmation() {
        assertNull(sample(100L, 0.55f))
        assertNull(sample(200L, null))
        assertNull(sample(300L, 0.55f))
        assertNull(sample(400L, -0.55f))
        assertNull("two on each side are not three on one", sample(450L, 0.55f))
        assertNull(sample(480L, -0.55f))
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
        assertEquals(LaneDepartureSide.LEFT, sample(5_600, .55f)?.side)
        assertNull(sample(5_700, .55f))
        assertNull(sample(5_800, .55f))
    }

    @Test
    fun rejectsStaleInferenceFramesDuplicateTimestampsGapsAndSignFlippingNoise() {
        // Stale inference frame (> 2500 ms old) never accumulates.
        assertNull(sample(at = 3_000L, frameAt = 499L, offset = 0.60f, speed = 40))
        assertNull(sample(at = 3_100L, frameAt = 599L, offset = 0.60f, speed = 40))
        assertNull(sample(at = 3_200L, frameAt = 699L, offset = 0.60f, speed = 40))
        assertNull(tracker.active)

        // Duplicate frame timestamps do not double-count confirmation.
        assertNull(sample(at = 4_000L, frameAt = 4_000L, offset = 0.55f, speed = 40))
        assertNull(sample(at = 4_050L, frameAt = 4_000L, offset = 0.55f, speed = 40))
        assertNull(sample(at = 4_100L, frameAt = 4_000L, offset = 0.55f, speed = 40))
        assertNull(tracker.active)

        // > 2500 ms gap resets partial confirmation before the 3rd sample.
        assertNull(sample(at = 4_200L, offset = 0.55f, speed = 40))
        assertNull(sample(at = 6_800L, offset = 0.55f, speed = 40))
        assertNull(tracker.active)

        // Sign-flipping noise across consecutive frames never triggers.
        listOf(0.55f, -0.55f, 0.55f, -0.55f, 0.55f, -0.55f).forEachIndexed { idx, off ->
            assertNull(sample(at = 7_000L + idx * 100L, offset = off, speed = 50))
        }
        assertNull(tracker.active)
    }

    @Test
    fun nightLaneOcclusionReappearanceThermalSuspendAndSingleEpisodePerCrossing() {
        // Build active crossing episode in D at 45 km/h.
        assertNull(sample(1_000L, 0.52f, speed = 45))
        assertNull(sample(1_100L, 0.54f, speed = 45))
        val first = sample(1_200L, 0.56f, speed = 45)
        assertEquals(LaneDepartureSide.LEFT, first?.side)
        // Sustained crossing emits NO repeat episodes per frame.
        repeat(5) { idx ->
            assertNull(sample(1_300L + idx * 100L, 0.58f, speed = 45))
            assertNotNull(tracker.active)
        }

        // Night lane occlusion (null offset) clears active episode; reappearance requires 3 fresh samples after cooldown.
        assertNull(sample(2_000L, null, speed = 45))
        assertNull(tracker.active)
        assertNull(sample(6_300L, 0.55f, speed = 45))
        assertNull(sample(6_400L, 0.55f, speed = 45))
        val afterReappear = sample(6_500L, 0.55f, speed = 45)
        assertEquals(LaneDepartureSide.LEFT, afterReappear?.side)

        // Thermal suspension (enabled = false) immediately clears active episode and blocks alerts until re-enabled.
        assertNull(sample(6_600L, 0.55f, speed = 45, enabled = false))
        assertNull(tracker.active)
        assertNull(sample(12_000L, 0.55f, speed = 45, enabled = false))
        assertNull(sample(12_100L, 0.55f, speed = 45, enabled = false))
        assertNull(sample(12_200L, 0.55f, speed = 45, enabled = false))
        assertNull(tracker.active)

        // Once thermal resumes (enabled = true), genuine crossing warns cleanly.
        assertNull(sample(12_300L, -0.55f, speed = 45, enabled = true))
        assertNull(sample(12_400L, -0.55f, speed = 45, enabled = true))
        assertEquals(LaneDepartureSide.RIGHT, sample(12_500L, -0.55f, speed = 45, enabled = true)?.side)
    }

    /** The car read a lane in 586 of 3009 front looks on 2026-12-27; three in a row almost never happens. */
    @Test
    fun aMissedLookBetweenGoodOnesDoesNotThrowThemAwayButTheWindowStillHolds() {
        assertNull(sample(1_000L, 0.55f, speed = 40))
        assertNull(sample(1_330L, null, speed = 40))
        assertNull(sample(1_660L, 0.55f, speed = 40))
        assertNull(sample(1_990L, null, speed = 40))
        assertEquals(LaneDepartureSide.LEFT, sample(2_320L, 0.55f, speed = 40)?.side)
        tracker.reset()
        // The third good sample comes more than 2.5 s after the first.
        assertNull(sample(10_000L, 0.55f, speed = 40))
        assertNull(sample(11_300L, 0.55f, speed = 40))
        assertNull(sample(11_600L, null, speed = 40))
        assertNull(sample(12_600L, 0.55f, speed = 40))
    }

    @Test
    fun theLogSaysWhyNothingWasWarned() {
        tracker.stats.drain()
        sample(1_000L, null, speed = 40)
        sample(1_100L, 0.12f, speed = 40)
        sample(1_200L, 0.55f, speed = 20)
        sample(1_300L, -0.60f, speed = 40, right = true)
        sample(3_000L, 0.50f, speed = 40)
        assertEquals("noLane=1 inLane=1 slow=1 signal=1 few=1 maxOff=-0.60", tracker.stats.drain().replace(',', '.'))
        assertEquals("none maxOff=0.00", tracker.stats.drain().replace(',', '.'))
    }
}
