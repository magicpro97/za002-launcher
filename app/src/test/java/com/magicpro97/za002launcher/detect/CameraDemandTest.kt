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
}
