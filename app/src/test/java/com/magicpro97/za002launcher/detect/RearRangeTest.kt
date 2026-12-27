package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.TestBus
import com.magicpro97.za002launcher.domain.adas.FisheyeEstimate
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SURROUND_HOLD_MS
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_CONF
import com.magicpro97.za002launcher.domain.adas.SURROUND_MIN_HITS
import com.magicpro97.za002launcher.domain.adas.SideRiskSummary
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Track
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RearRangeTest {
    @get:Rule val folder = TemporaryFolder()

    // detect-proof/logs/car-near.log, 1600 x 720 JPEGs, integer box coordinates.
    private val car = Warning(ObjectClass.CAR, .57f, 802f, 520f, 1240f, 710f, 5.13f, WarnLevel.ORANGE)

    @Test fun replayBoxes() {
        for ((height, expected) in listOf(190f to 5.1284f, 144f to 6.7667f)) {
            val roi = nearRoi(1600, 720, SurroundSide.REAR)
            val px = roi.realHeightPx(height * roi.scale(300), 300)
            val raw = distanceMeters(px, car.objectClass.realHeightM, 1600f)
            val box = car.copy(distanceM = raw)
            val rear = box.calibrated(SurroundSide.REAR)
            val front = box.calibrated(SurroundSide.FRONT)
            println("boxH=$px frameWidthPx=1600 pinhole=$raw rearFit=${rear.distanceM} frontFit=${front.distanceM} report=${rear.rearReport().distanceM}")
            assertEquals(expected, raw, .001f)
            assertEquals(raw, rear.distanceM, 0f)
            assertEquals(if (height == 190f) 2.45f else 2.97f, front.distanceM, .01f)
        }
    }

    @Test fun reportPreservesRawAndNearerHits() {
        val hit = car.calibrated(SurroundSide.REAR).rearReport()
        assertEquals(2f, hit.distanceM, 0f)
        assertEquals(WarnLevel.RED, hit.level)
        assertEquals(5.13f, hit.rawDistanceM, 0f)
        assertEquals(1.4f, car.copy(distanceM = 1.4f).rearReport().distanceM, 0f)
    }

    private fun track(warning: Warning) = Track(1, warning, 0f, 0f, emptyList())

    /** Steady 15 m follower through the real rear tracker settings and summary. */
    private fun followerSummary(reversing: Boolean): SideRiskSummary {
        val tracker = Tracker(holdMs = SURROUND_HOLD_MS, minHits = SURROUND_MIN_HITS, minConfidence = SURROUND_MIN_CONF)
        val hit = car.copy(distanceM = 15f).calibrated(SurroundSide.REAR)
        var tracks = emptyList<Track>()
        for (i in 0..4) tracks = tracker.update(listOf(hit), 1_000L + i * 400L, 1600f).tracks
        assertEquals(1, tracks.size)
        val summary = evaluateSideRisk(SurroundSide.REAR, tracks.rearReports(reversing), 2_600L)
        assertEquals(15f, tracks.single().warning.distanceM, .01f) // the tracker keeps the original
        return summary
    }

    @Test fun reversingCapsFarRearCar() {
        val summary = followerSummary(reversing = true)
        assertEquals(WarnLevel.ORANGE, summary.level)
        assertEquals(2f, summary.closestDistanceM, 0f)
    }

    @Test fun forwardDrivingKeepsFarFollowerOutOfRed() {
        val summary = followerSummary(reversing = false)
        assertEquals(WarnLevel.YELLOW, summary.level)
        assertEquals(15f, summary.closestDistanceM, .01f)
    }

    @Test fun lostGearIsNotReversing() {
        val bus = TestBus()
        fun reversing() = reverseAnalysisEnabled(bus.reversing, true, CameraViewAngle.REAR, CameraFeedMode.QUAD_2X2)
        assertEquals(WarnLevel.YELLOW, followerSummary(reversing()).level)
        bus.gear = "R"
        assertEquals(WarnLevel.ORANGE, followerSummary(reversing()).level)
        bus.clear() // what the USB reader does once its last frame is stale
        assertEquals(WarnLevel.YELLOW, followerSummary(reversing()).level)
        bus.setMcuReverse(true) // the head unit's own reverse line does not need USB
        assertEquals(WarnLevel.ORANGE, followerSummary(reversing()).level)
    }

    @Test fun uncalibratedRearShowsQuestionMark() {
        for (reversing in listOf(true, false)) {
            val rear = followerSummary(reversing)
            assertEquals("?", rear.closestText)
            assertNull(rear.closestRoundedM)
        }
        val track = track(car)
        assertEquals("5m", SideRiskSummary(SurroundSide.LEFT, closestDistanceM = 5.13f, topTracks = listOf(track)).closestText)
        val measured = track(car.copy(fisheyeEstimate = FisheyeEstimate(5.13f, 1f, FisheyeEstimate.Source.CSV)))
        assertEquals("5m", SideRiskSummary(SurroundSide.REAR, closestDistanceM = 5.13f, topTracks = listOf(measured)).closestText)
        assertNull(SideRiskSummary(SurroundSide.REAR).closestText)
    }

    @Test fun measuredCsvBypassesCeilingAndNeverExtrapolates() {
        val file = folder.newFile("fixture.csv")
        file.writeText("v1,1,270,0,0.8,0.5,0.3")
        val range = requireNotNull(FisheyeRange.load(file))
        assertNull(range.estimate(.5f, .9f))
        val m = requireNotNull(range.estimate(.5f, .4f))
        val reading = FisheyeEstimate(m, 1f, FisheyeEstimate.Source.CSV)
        assertEquals(7.5f, car.calibrated(SurroundSide.REAR, reading).rearReport().distanceM, .001f)
    }
}
