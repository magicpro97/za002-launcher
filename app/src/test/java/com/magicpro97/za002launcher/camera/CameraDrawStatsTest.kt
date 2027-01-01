package com.magicpro97.za002launcher.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraDrawStatsTest {
    private val ms = 1_000_000L

    @Test fun countsRateAndGapsAndGoesOnAfterATick() {
        val stats = CameraDrawStats().apply { screen = "SIDE_CAM/LEFT" }
        assertEquals(null, stats.take(5 * ms, 0, 0, "close"))
        stats.drawn(900 * ms) // before the first picture
        for (i in 1..751) stats.frame(i * 40 * ms, 100L + i)
        repeat(900) { stats.drawn(8 * ms) }
        stats.drawn(33 * ms)
        assertFalse(stats.due(30_039 * ms))
        assertTrue(stats.due(30_040 * ms))
        assertEquals(
            "camdraw screen=SIDE_CAM/LEFT end=tick sec=30.000 glFps=25.0 fps=25.0 maxGapMs=40 gaps60=0 gaps100=0 maxSwapMs=7 " +
                "winFps=30.0 maxDrawMs=33 elapsedMs=30000.000 short=false",
            stats.take(30_040 * ms, 851, 7 * ms, "tick"),
        )
        stats.frame(30_110 * ms, 853) // 70 ms after the picture before the tick
        stats.frame(30_230 * ms, 856)
        assertEquals(
            "camdraw screen=SIDE_CAM/LEFT end=close sec=0.200 glFps=25.0 fps=10.0 maxGapMs=120 gaps60=2 gaps100=1 maxSwapMs=0 " +
                "winFps=0.0 maxDrawMs=0 elapsedMs=200.000 short=true",
            stats.take(30_240 * ms, 856, 0, "close"),
        )
        assertEquals("closed", null, stats.take(40_000 * ms, 900, 0, "close"))
        assertFalse(stats.due(90_000 * ms))
    }

    @Test fun aPictureThatStopsShowsInTheLongestGap() {
        val stats = CameraDrawStats()
        stats.frame(1_000 * ms, 1)
        stats.frame(1_040 * ms, 2)
        assertTrue(stats.take(3_040 * ms, 2, 0, "tick")!!.contains("maxGapMs=2000"))
    }
}
