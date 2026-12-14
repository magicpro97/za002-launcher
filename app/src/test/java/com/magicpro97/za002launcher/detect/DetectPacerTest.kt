package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectPacerTest {

    @Test
    fun intervalIsCostPlus25ClampedTo100And280() {
        assertEquals(100L, detectIntervalMs(0)) // 25 ms -> floor
        assertEquals(100L, detectIntervalMs(75)) // 100 ms -> floor
        assertEquals(145L, detectIntervalMs(120)) // 145 ms in band
        assertEquals(280L, detectIntervalMs(260)) // 285 ms -> ceiling
        assertEquals(280L, detectIntervalMs(1_000)) // a very slow frame cannot stall the pane
    }

    @Test
    fun pacerStartsAtTheFloorThenPacesFromTheMeasuredCost() {
        val pacer = DetectPacer()
        assertEquals(100L, pacer.intervalMs) // floor until a frame is measured
        pacer.onFrame(120)
        assertEquals(145L, pacer.intervalMs)
        pacer.onFrame(20) // a cheap frame tightens the gap back to the floor
        assertEquals(100L, pacer.intervalMs)
    }

    @Test
    fun farTileRunsOnEverySecondFrameByDefault() {
        val pacer = DetectPacer()
        assertEquals(2, FAR_STEP)
        assertTrue(pacer.includeFar(0))
        assertFalse(pacer.includeFar(1))
        assertTrue(pacer.includeFar(2))
        assertFalse(pacer.includeFar(3))
    }
}
