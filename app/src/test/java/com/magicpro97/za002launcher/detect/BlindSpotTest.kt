package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.LIVE_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.inBlindSpot
import org.junit.Assert.*
import org.junit.Test

class BlindSpotTest {
    private val car = Warning(ObjectClass.CAR, 0.8f, 100f, 80f, 200f, 180f, 6f, WarnLevel.ORANGE)

    @Test fun onlyOuterQuartersQualify() {
        assertTrue(inBlindSpot(249f, 1000f))
        assertFalse(inBlindSpot(250f, 1000f))
        assertFalse(inBlindSpot(750f, 1000f))
        assertTrue(inBlindSpot(751f, 1000f))
    }

    @Test fun parallelCarAtSixMetresNeedsNoClosingSpeed() {
        val tracker = Tracker(minHits = LIVE_MIN_HITS)
        tracker.update(listOf(car), 100L, 1000f)
        val track = tracker.update(listOf(car), 500L, 1000f).tracks.single()
        assertEquals(0f, track.closingMps, 0f)
        assertNull(track.warning.ttcS)
        assertTrue(track.warning.blind)
        assertEquals("ĐIỂM MÙ", track.warning.badge)
    }

    @Test fun emptyRoadAndDistantCarAreClear() {
        val tracker = Tracker()
        assertTrue(tracker.update(emptyList(), 100L, 1000f).tracks.isEmpty())
        val far = tracker.update(listOf(car.copy(distanceM = 20f)), 500L, 1000f)
        assertFalse(far.tracks.single().warning.blind)
        assertEquals(WarnLevel.YELLOW, evaluateSideRisk(SurroundSide.LEFT, far.tracks, 500L).level)
    }

    @Test fun centredRearApproachKeepsCollisionBadge() {
        val tracker = Tracker()
        val rear = car.copy(left = 450f, right = 550f, distanceM = 4f)
        tracker.update(listOf(rear), 100L, 1000f)
        val scene = tracker.update(listOf(rear.copy(distanceM = 2f)), 500L, 1000f)
        val warning = scene.tracks.single().warning
        assertFalse(warning.blind)
        assertEquals("VA CHẠM", warning.badge)
        assertEquals(WarnLevel.RED, evaluateSideRisk(SurroundSide.REAR, scene.tracks, 500L).level)
    }
}
