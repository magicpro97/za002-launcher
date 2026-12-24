package com.magicpro97.za002launcher.domain.speed

import com.magicpro97.za002launcher.domain.DrivingSample
import com.magicpro97.za002launcher.domain.DrivingState
import com.magicpro97.za002launcher.domain.drivingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The speed rules side by side: they look alike and must stay different. */
class SpeedRulesTest {
    @Test fun adasNeverSeesGpsAndOnlyReadsTheMirrorWithoutUsb() {
        assertEquals(0, adasSpeed(0) { error("the mirror must not be read") })
        assertEquals(40, adasSpeed(null) { 40 })
        assertNull(adasSpeed(null) { null })
    }

    @Test fun theTileHoldsWhatTheAdasRuleDrops() {
        val hold = SpeedHold()
        assertEquals(40, hold.sample(can = 40, gps = 38, nowMs = 0))
        assertEquals(38, hold.sample(can = null, gps = 38, nowMs = 1_000))
        assertEquals(38, hold.sample(can = null, gps = null, nowMs = 11_000))
        assertNull(hold.sample(can = null, gps = null, nowMs = 11_001))
        assertEquals("USB back", 41, hold.sample(can = 41, gps = null, nowMs = 12_000))
    }

    @Test fun theLockUsesTheMirrorOnlyWhenUsbIsOlderThanFiveSeconds() {
        val still = DrivingSample(gear = "P", speedKmh = 0, parkedConfirmed = true, atMs = 0)
        assertEquals(DrivingState.PARKED, still.drivingState(4_999, reverse = false, fallbackSpeed = 30))
        assertEquals(DrivingState.MOVING, still.drivingState(5_000, reverse = false, fallbackSpeed = 30))
        assertEquals(DrivingState.IDLING, still.drivingState(5_000, reverse = false, fallbackSpeed = null))
    }
}
