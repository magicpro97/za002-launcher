package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.FisheyeEstimate
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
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
