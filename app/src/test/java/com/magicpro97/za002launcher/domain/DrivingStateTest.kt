package com.magicpro97.za002launcher.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class DrivingStateTest {
    @Test fun onlyFreshConfirmedParkUnlocks() {
        val parked = DrivingSample("P", 0, true, 100)
        assertEquals(DrivingState.PARKED, parked.drivingState(100, false))
        assertEquals(DrivingState.PARKED, parked.drivingState(5099, false))
        assertEquals(DrivingState.IDLING, parked.drivingState(5100, false))
        assertEquals(DrivingState.IDLING, parked.drivingState(100, true))
        assertEquals(DrivingState.IDLING, parked.copy(parkedConfirmed = false).drivingState(100, false))
        assertEquals(DrivingState.IDLING, parked.copy(gear = null).drivingState(100, false))
        assertEquals(DrivingState.IDLING, parked.copy(gear = "D").drivingState(100, false))
        assertEquals(DrivingState.IDLING, parked.copy(gear = "N").drivingState(100, false))
        assertEquals(DrivingState.IDLING, parked.copy(gear = "R").drivingState(100, false))
        assertEquals(DrivingState.MOVING, parked.copy(speedKmh = 1).drivingState(100, false))
        assertEquals(DrivingState.MOVING, null.drivingState(100, false, fallbackSpeed = 1))
        assertEquals(DrivingState.IDLING, null.drivingState(100, false, fallbackSpeed = 0))
        assertEquals(DrivingState.IDLING, null.drivingState(100, false, fallbackSpeed = null))
    }

    @Test fun mcuReverseOverridesParkedSampleAndStaleSampleFallsBackConservatively() {
        val parked = DrivingSample("P", 0, true, 1_000)
        assertEquals(DrivingState.IDLING, parked.drivingState(1_200, reverse = true))
        assertEquals(DrivingState.MOVING, parked.drivingState(6_500, reverse = false, fallbackSpeed = 5))
        assertEquals(DrivingState.IDLING, parked.drivingState(6_500, reverse = false, fallbackSpeed = 0))
    }
}
