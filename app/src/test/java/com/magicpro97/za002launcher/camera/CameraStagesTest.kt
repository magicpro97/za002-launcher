package com.magicpro97.za002launcher.camera

import org.junit.Assert.*
import org.junit.Test

class CameraStagesTest {
    private val ms = 1_000_000L

    @Test fun firstSwapOfBPrecedesWatchdogClosingA() {
        val a = CameraStages(1, 1)
        val b = CameraStages(2, 1)
        val w = StageWindow()
        val draw = CameraDrawStats()
        w.start(a, 0, 0, ms)
        draw.frame(ms, w.presented)
        repeat(25) { i ->
            a.targets[0].swap((i+1)*40*ms, 3*ms, true)
            draw.frame((i+1)*40*ms, w.presented)
        }
        b.targets[0].swap(1001*ms, 81*ms, true)
        val old = draw.take(1001*ms, w.presented, w.takeMaxSwapNs(), "switch")!!
        assertTrue(old, old.contains("glFps=25.0"))
        assertTrue(old, old.contains("maxSwapMs=3 "))
        w.close()
        w.start(b, 0, 20, 1002*ms)
        assertEquals(1L, w.presented)
        assertEquals(81*ms, w.takeMaxSwapNs())
        assertEquals(0L, w.takeMaxSwapNs())
    }

    @Test fun shortReverseWindowRetainsDurationWithoutRoundedZero() {
        val draw = CameraDrawStats().apply { screen = "FULL360/R" }
        draw.frame(ms, 1)
        draw.frame(41*ms, 2)
        val line = draw.take(41*ms+125000, 2, ms, "close")!!
        assertTrue(line, line.contains("elapsedMs=40.125 short=true"))
        assertFalse(line, line.contains("sec=0.0 "))
    }

    @Test fun redrawAndOverlappingViewsDoNotConsumeEachOthersCounts() {
        val s = CameraStages(77, 2)
        val a = StageWindow()
        val b = StageWindow()
        val other = StageWindow()
        a.start(s, 0, 100, 1*ms)
        b.start(s, 0, 100, 1*ms)
        other.start(s, 1, 100, 1*ms)
        for (i in 1L..21) {
            s.capture.event(i*40*ms)
            s.oes.event(i*40*ms)
            s.targets[0].swap(i*40*ms, 2*ms, true)
            a.texture(i*40*ms)
        }
        s.targets[0].swap(850*ms, 99*ms, false)
        val line = a.take(550)
        assertTrue(line, line.contains("session=77 cpuMs=450"))
        assertTrue(line, line.contains("capture=21 captureP95=40 oes=21 oesP95=40"))
        assertTrue(line, line.contains("unique=21 uniqueP95=40 redraw=1 swapP95=2 tvP95=40"))
        assertTrue(b.take(550).contains("unique=21"))
        assertTrue(other.take(550).contains("unique=0 uniqueP95=na redraw=0"))
        assertTrue(a.take(551).contains("capture=0 captureP95=na"))
    }

    @Test fun sessionAndWindowBoundariesDoNotCarryOldValues() {
        val s = CameraStages(1, 1)
        val w = StageWindow()
        w.start(s, 0, 10, ms)
        w.texture(201*ms)
        assertTrue(w.take(20).contains("tvP95=128+"))
        w.start(CameraStages(2, 1), 0, 30, 300*ms)
        s.capture.event(400*ms)
        val next = w.take(35)
        assertTrue(next, next.contains("session=2 cpuMs=5 capture=0"))
        assertTrue(next, next.contains("tvP95=na"))
    }
}
