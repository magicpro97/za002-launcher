package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraDemandTest {
    @Test
    fun foregroundAndVehiclePriority() {
        assertEquals(CameraDemand.Idle, cameraDemand(true, true, true, true, screenOff = true))
        assertEquals(CameraDemand.Idle, cameraDemand(true, true, true, true, stock = true))
        assertEquals(CameraDemand.Idle, cameraDemand(true, true, true, true, oemReverse = true))
        assertEquals(CameraDemand.Idle, cameraDemand(false, true, false, true))
        assertEquals(CameraDemand.Idle, cameraDemand(false, true, true, false))
        assertEquals(CameraDemand.PreviewOnly, cameraDemand(false, true, true, true))
        assertEquals(CameraDemand.PreviewOnly, cameraDemand(true, true, true, true, internalReverse = true))
        assertEquals(CameraDemand.FullAdas, cameraDemand(true, true, true, true))
        assertEquals(CameraDemand.PreviewOnly, cameraDemand(true, false, true, true))
        assertEquals(CameraDemand.Idle, cameraDemand(true, false, true, false))
    }

    /** Car log 2026-12-27 00:59:54: Home hidden, and 3 ms later the camera and every alert were off. */
    @Test
    fun drivingKeepsTheAnalysisBehindAnotherApp() {
        assertEquals(CameraDemand.FullAdas, cameraDemand(false, true, true, false, driving = true))
        assertEquals(CameraDemand.FullAdas, cameraDemand(false, true, true, true, driving = true))
        assertEquals(CameraDemand.Idle, cameraDemand(false, false, true, false, driving = true))
        assertEquals(CameraDemand.PreviewOnly, cameraDemand(false, true, true, true, internalReverse = true, driving = true))
        for (idle in listOf(
            cameraDemand(false, true, true, true, stock = true, driving = true),
            cameraDemand(false, true, true, true, screenOff = true, driving = true),
            cameraDemand(false, true, true, true, oemReverse = true, driving = true),
        )) assertEquals(CameraDemand.Idle, idle)
    }
}
