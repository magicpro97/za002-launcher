package com.magicpro97.za002launcher.camera

import org.junit.Assert.*
import org.junit.Test

class CameraStagesTest {
    private val ms = 1_000_000L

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
