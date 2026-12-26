package com.magicpro97.za002launcher.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraDrawStatsTest {
    private val ms = 1_000_000L

    @Test fun countsRateAndGapsAndGoesOnAfterATick() {
        val stats = CameraDrawStats().apply { screen = "SIDE_CAM/LEFT" }
        assertEquals(null, stats.take(5 * ms, 0, "close"))
        for (i in 1..751) stats.frame(i * 40 * ms)
        assertFalse(stats.due(30_039 * ms))
        assertTrue(stats.due(30_040 * ms))
        assertEquals(
            "camdraw screen=SIDE_CAM/LEFT end=tick sec=30.0 fps=25.0 maxGapMs=40 gaps60=0 gaps100=0 maxSwapMs=7",
            stats.take(30_040 * ms, 7 * ms, "tick"),
        )
        stats.frame(30_110 * ms) // 70 ms after the picture before the tick
        stats.frame(30_230 * ms)
        assertEquals(
            "camdraw screen=SIDE_CAM/LEFT end=close sec=0.2 fps=10.0 maxGapMs=120 gaps60=2 gaps100=1 maxSwapMs=0",
            stats.take(30_240 * ms, 0, "close"),
        )
        assertEquals("closed", null, stats.take(40_000 * ms, 0, "close"))
        assertFalse(stats.due(90_000 * ms))
    }

    @Test fun aPictureThatStopsShowsInTheLongestGap() {
        val stats = CameraDrawStats()
        stats.frame(1_000 * ms)
        stats.frame(1_040 * ms)
        assertTrue(stats.take(3_040 * ms, 0, "tick")!!.contains("maxGapMs=2000"))
    }
}
