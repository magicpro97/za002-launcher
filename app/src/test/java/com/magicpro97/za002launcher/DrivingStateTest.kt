package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class DrivingStateTest {
    @Test fun onlyFreshConfirmedParkUnlocks() {
        val parked = DrivingSample("P", 0, true, 100)
        assertEquals(DrivingState.PARKED, parked.drivingState(100, false))
        assertEquals(DrivingState.IDLING, parked.drivingState(5100, false))
        assertEquals(DrivingState.IDLING, parked.drivingState(100, true))
        assertEquals(DrivingState.IDLING, parked.copy(gear = null).drivingState(100, false))
        assertEquals(DrivingState.MOVING, parked.copy(speedKmh = 1).drivingState(100, false))
        assertEquals(DrivingState.MOVING, null.drivingState(100, false, 1))
    }
}
