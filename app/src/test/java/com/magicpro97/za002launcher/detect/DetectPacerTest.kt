package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectPacerTest {

    @Test
    fun intervalIsCostPlus50ClampedTo120And400() {
        assertEquals(120L, detectIntervalMs(0)) // 50 ms -> floor
        assertEquals(120L, detectIntervalMs(50)) // 100 ms -> floor
        assertEquals(170L, detectIntervalMs(120)) // 170 ms in band
        assertEquals(400L, detectIntervalMs(360)) // 410 ms -> ceiling
        assertEquals(400L, detectIntervalMs(1_000)) // a very slow frame cannot stall the pane
    }

    @Test
    fun pacerStartsAtTheFloorThenPacesFromTheMeasuredCost() {
        val pacer = DetectPacer()
        assertEquals(120L, pacer.intervalMs) // floor until a frame is measured
        pacer.onFrame(120)
        assertEquals(170L, pacer.intervalMs)
        pacer.onFrame(20) // a cheap frame tightens the gap back to the floor
        assertEquals(120L, pacer.intervalMs)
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
