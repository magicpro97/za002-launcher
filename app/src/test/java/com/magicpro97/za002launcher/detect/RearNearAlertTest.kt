package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.detect.gl.GlLayoutMode
import com.magicpro97.za002launcher.detect.gl.GlRenderSpec
import com.magicpro97.za002launcher.detect.gl.rearFit
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.thermal.ThermalTier
import com.magicpro97.za002launcher.thermal.inferenceGapMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RearNearAlertTest {
    private val tracker = Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)
    private val hold = RearNearHold()

    /** The REAR branch of runSurroundCameraInference while reversing. */
    private fun frame(atMs: Long, vararg hits: Warning): SideRiskSummary {
        val tracks = hold.update(tracker.update(hits.toList(), atMs, 320f).tracks, atMs, 320f)
        return evaluateSideRisk(SurroundSide.REAR, tracks.rearReports(true), atMs)
    }

    private fun car(left: Float, top: Float, right: Float, bottom: Float) = Warning(
        ObjectClass.CAR, .6f, left, top, right, bottom,
        distanceMeters(bottom - top, 1.45f, 320f), WarnLevel.NONE,
    ).calibrated(SurroundSide.REAR)

    // Host replay of DVR 20261214_07-50-30.ts, REAR: kept in 332 of 332 frames, box about 0.35 wide.
    private val realCloseCar = car(114f, 18.5f, 224.5f, 83.4f)

    @Test fun carLostAtTheBumperKeepsWarning() {
        assertEquals(WarnLevel.RED, frame(0, realCloseCar).level)
        // The model now sees nothing for 9 s: longer than the tracker's hold.
        for (t in 400L..9_000L step 400L) assertEquals("at $t ms", WarnLevel.RED, frame(t).level)
        assertTrue(hold.holding)
        assertEquals(WarnLevel.NONE, frame(10_400).level)
    }

    @Test fun holdEndsWhenTheCarIsSeenLeavingOrReverseEnds() {
        frame(0, realCloseCar)
        for (i in 1..4) frame(i * 400L, car(140f, 30f, 200f, 60f))
        assertEquals(WarnLevel.NONE, frame(6_000).level)
        frame(6_400, realCloseCar)
        hold.reset()
        assertEquals(WarnLevel.NONE, frame(10_000).level)
    }

    @Test fun smallOffAxisOrPedestrianBoxesAreNotHeld() {
        for (box in listOf(
            car(138f, 25f, 192f, 61f), // parked SUV in DVR 11-11-59, 0.17 wide
            car(0f, 20f, 110f, 90f),
            realCloseCar.copy(objectClass = ObjectClass.PEDESTRIAN),
        )) {
            tracker.reset()
            hold.reset()
            frame(0, box)
            assertEquals(WarnLevel.NONE, frame(4_000).level)
        }
    }

    @Test fun warningOutlastsTheSlowestAnalysisCadence() {
        // Camera samples every 400 ms, so a longer thermal gap lands on the next multiple.
        val gap = ThermalTier.REDUCED.inferenceGapMs(REVERSE_INTERVAL_MS)
        val rounded = (gap / REVERSE_INTERVAL_MS + 1) * REVERSE_INTERVAL_MS
        assertTrue(REVERSE_FRESH_MS >= rounded + 982)
    }

    @Test fun boxLandsOnTheMirroredPicture() {
        val dst = full360Panes(Full360View.SPLIT, CameraViewAngle.REAR, 1600f, 720f).cameras.single().rect
        for ((reverse, fill) in listOf(false to false, false to true, true to true)) {
            val spec = GlRenderSpec(
                GlLayoutMode.FULL360_SPLIT, CameraFeedMode.QUAD_2X2, CameraMap.DEFAULT,
                CameraViewAngle.REAR, primaryRectPx = dst, reverseZoom = reverse, rearFill = fill,
            )
            val fit = checkNotNull(spec.rearFit(640f, 360f))
            val m = CameraGlMath.rearFitPxToQuad(fit, dst.left, dst.top, 0, false, false, reverse)
            fun source(x: Float) = m[0] * (x - dst.left) + m[3] * (fit.imageRect.centerY - dst.top) + m[6]
            val box = car(40f, 20f, 100f, 90f)
            val (left, right) = box.screenSpan(fit.imageRect.left, fit.imageRect.width, 320f, reverse)
            assertTrue(left < right)
            // The camera pixels under the drawn edges must be the ones the detector measured.
            assertEquals(setOf(40, 100), setOf(source(left), source(right)).map { Math.round(it * 320f) }.toSet())
        }
    }

    @Test fun redBehindTheCarIsAlwaysHeardAndAFarCarIsNeitherRedNorHeard() {
        val bumper = frame(0, realCloseCar)
        assertTrue(bumper.rearBeep())
        assertEquals(800L, bumper.rearBeepGapMs())
        tracker.reset()
        hold.reset()
        // Car log 2026-12-27 00:59:57Z, kept=CAR63@151,33,37x21: red for 46 s without one beep on 382.
        val parked = frame(0, car(151f, 33f, 188f, 54f))
        assertEquals(WarnLevel.RED, parked.level)
        assertTrue(parked.rearBeep())
        assertEquals(1_800L, parked.rearBeepGapMs())
        tracker.reset()
        hold.reset()
        val far = frame(0, car(150f, 50f, 170f, 62f))
        assertEquals(WarnLevel.ORANGE, far.level)
        assertTrue(far.isRearDanger())
        assertFalse(far.rearBeep())
    }

    @Test fun reverseLogAlwaysAnswersWhetherAnalysisRan() {
        val lines = ArrayList<String>()
        val log = ReverseAnalysisLog { lines += it }
        log.end(0, "")
        assertTrue(lines.isEmpty())
        log.begin(1_000)
        log.end(5_000, "open=false")
        assertEquals("rear R end ms=4000 frames=0 worst=NONE held=0 lost={} open=false", lines.single())
        lines.clear()
        log.begin(10_000)
        var drains = 0
        log.drop("view")
        for (i in 1..20) log.frame(10_000L + i * 400, 250, frame(i * 400L, realCloseCar), false) { "s${++drains}" }
        assertEquals(4, lines.size)
        assertEquals("rear R frames=5 ms=250 level=RED objs=1 hold=false lost={view=1} ssd=s1", lines[0])
        log.end(18_500, "tier=NORMAL")
        assertEquals("rear R end ms=8500 frames=20 worst=RED held=0 lost={view=1} tier=NORMAL", lines.last())
    }
}
