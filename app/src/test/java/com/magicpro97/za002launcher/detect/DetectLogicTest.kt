package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.FisheyeEstimate
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.calibrated
import com.magicpro97.za002launcher.domain.adas.distanceMeters
import com.magicpro97.za002launcher.domain.adas.fitNearTruck
import com.magicpro97.za002launcher.domain.adas.ttcSeconds
import com.magicpro97.za002launcher.domain.adas.warnByDistance
import com.magicpro97.za002launcher.domain.adas.warnByTtc
import com.magicpro97.za002launcher.domain.adas.warnLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Pure rules of the warning layer: COCO folding, pinhole distance, colour ladders, pinned model. */
class DetectLogicTest {

    @Test
    fun cocoHeadIndicesFoldIntoFourClasses() {
        assertEquals(ObjectClass.PEDESTRIAN, ObjectClass.COCO_INDEX[0]) // person
        assertEquals(ObjectClass.MOTORCYCLE, ObjectClass.COCO_INDEX[1]) // bicycle -> two-wheeler
        assertEquals(ObjectClass.CAR, ObjectClass.COCO_INDEX[2])        // car
        assertEquals(ObjectClass.MOTORCYCLE, ObjectClass.COCO_INDEX[3]) // motorcycle
        assertEquals(ObjectClass.TRUCK, ObjectClass.COCO_INDEX[5])      // bus -> heavy vehicle
        assertEquals(ObjectClass.TRUCK, ObjectClass.COCO_INDEX[7])      // truck
        // Everything outside the 6 COCO road-user classes is dropped.
        val used = setOf(0, 1, 2, 3, 5, 7)
        for (index in 0..89) {
            if (index !in used) assertTrue("index $index must be dropped", index !in ObjectClass.COCO_INDEX)
        }
    }

    @Test
    fun distanceIsPinholeWithClassHeight() {
        // f = 0.42 * 320 px, person 1.7 m, box 45 px -> 5.1 m
        assertEquals(5.08f, distanceMeters(45f, 1.7f, 320f), 0.02f)
        // Same box height, shorter object -> proportionally nearer.
        assertEquals(4.48f, distanceMeters(45f, 1.5f, 320f), 0.02f)
        // The same object fills twice the pixels at half the width -> half the focal length.
        assertEquals(2.54f, distanceMeters(45f, 1.7f, 160f), 0.02f)
        // A degenerate box cannot be placed; the caller's ladder then shows no warning.
        assertTrue(distanceMeters(0f, 1.7f, 320f).isInfinite())
        assertTrue(distanceMeters(-3f, 1.7f, 320f).isInfinite())
    }

    private fun frontCar(raw: Float) =
        Warning(ObjectClass.CAR, .8f, 110f, 30f, 210f, 100f, raw, warnLevel(raw))
            .calibrated(SurroundSide.FRONT)

    @Test
    fun vf3FrontCarAnchorsDriveLabelsAndDistanceLevels() {
        for ((raw, tape) in listOf(4f to 2f, 8f to 3.5f, 17f to 5.5f)) {
            val hit = frontCar(raw)
            assertEquals(tape, hit.distanceM, .25f)
            assertEquals(hit.distanceM, hit.displayDistanceM, 0f)
            assertEquals(warnLevel(tape), hit.level)
            assertEquals(raw, hit.rawDistanceM, 0f)
        }
    }

    @Test
    fun frontBoxFitIsLimitedToCarsAndTrucksWhoseBoxReachesTheNearRoad() {
        val box = Warning(ObjectClass.CAR, .8f, 110f, 30f, 210f, 100f, 17f, WarnLevel.YELLOW)
        for (side in SurroundSide.entries) {
            for (kind in ObjectClass.entries) {
                if (side == SurroundSide.FRONT && kind == ObjectClass.CAR) continue
                val hit = box.copy(objectClass = kind).calibrated(side)
                assertEquals(17f, hit.distanceM, 0f)
                assertEquals(WarnLevel.YELLOW, hit.level)
            }
        }
        val truck = box.copy(objectClass = ObjectClass.TRUCK)
        val fitted = truck.fitNearTruck()
        assertEquals(5.029f, fitted.distanceM, .01f)
        assertEquals(WarnLevel.ORANGE, fitted.level)
        assertEquals(17f, fitted.rawDistanceM, 0f)
        val farTruck = truck.copy(bottom = 53f, boxHeightPx = 23f, distanceM = 17f, rawDistanceM = 17f)
        assertEquals(17f, farTruck.fitNearTruck().distanceM, 0f)
        assertEquals(WarnLevel.YELLOW, farTruck.fitNearTruck().level)
        val narrowTruck = farTruck.copy(bottom = 70f, left = 192f, right = 210f)
        assertEquals(17f, narrowTruck.fitNearTruck().distanceM, 0f)
        assertEquals(WarnLevel.YELLOW, narrowTruck.fitNearTruck().level)
        val csv = FisheyeEstimate(5f, 1f, FisheyeEstimate.Source.CSV)
        assertEquals(5f, box.calibrated(SurroundSide.FRONT, csv).distanceM, 0f)
    }

    @Test
    fun vf3RangeMonotonicallySaturatesAtBothEnds() {
        var previous = frontCar(0f).distanceM
        assertEquals(1.2f, previous, 0f)
        for (i in 1..4000) {
            val current = frontCar(i / 100f).distanceM
            assertTrue(current in previous..150f)
            if (previous > 1.2f && previous < 150f) assertTrue(current > previous)
            previous = current
        }
        for (raw in listOf(Float.MAX_VALUE, Float.POSITIVE_INFINITY, Float.NaN)) {
            assertEquals(150f, frontCar(raw).distanceM, 0f)
        }
    }

    @Test
    fun distanceLadderColoursAtItsThresholds() {
        assertEquals(WarnLevel.RED, warnByDistance(5f))
        assertEquals(WarnLevel.ORANGE, warnByDistance(5.1f))
        assertEquals(WarnLevel.ORANGE, warnByDistance(10f))
        assertEquals(WarnLevel.YELLOW, warnByDistance(10.1f))
        assertEquals(WarnLevel.YELLOW, warnByDistance(20f))
        assertEquals(WarnLevel.NONE, warnByDistance(20.1f))
        assertEquals(WarnLevel.NONE, warnByDistance(Float.POSITIVE_INFINITY))
    }

    @Test
    fun ttcLadderColoursAtItsThresholds() {
        assertEquals(WarnLevel.RED, warnByTtc(1f))
        assertEquals(WarnLevel.ORANGE, warnByTtc(1.1f))
        assertEquals(WarnLevel.ORANGE, warnByTtc(1.5f))
        assertEquals(WarnLevel.YELLOW, warnByTtc(2.5f))
        assertEquals(WarnLevel.NONE, warnByTtc(2.6f))
    }

    @Test
    fun ttcWinsWhenMoreSevereAndNeverDowngradesDistance() {
        assertEquals(WarnLevel.RED, warnLevel(distanceM = 18f, ttcSeconds = 0.8f))
        assertEquals(WarnLevel.YELLOW, warnLevel(distanceM = 18f, ttcSeconds = null))
        // Slow-closing obstacle right in front of bumper (3 m, TTC 5 s) must stay RED.
        assertEquals(WarnLevel.RED, warnLevel(distanceM = 3f, ttcSeconds = 5f))
        assertEquals(WarnLevel.ORANGE, warnLevel(distanceM = 8f, ttcSeconds = 4f))
    }

    @Test
    fun labelCarriesClassAndRoundedMetres() {
        val warning = Warning(ObjectClass.MOTORCYCLE, 0.8f, 0f, 0f, 10f, 10f, 12.4f, WarnLevel.ORANGE)
        assertEquals("Xe máy 12 m", warning.label)
        // An unplaceable box still gets a class label rather than "2147483647 m".
        val unplaced = warning.copy(distanceM = Float.POSITIVE_INFINITY)
        assertEquals("Xe máy", unplaced.label)
    }

    /**
     * The index map above is only valid for this exact file. Swapping in another COCO export (other
     * labelmap order, other post-process) must fail here instead of silently mislabelling the pane.
     */
    @Test
    fun modelAssetIsThePinnedSsdInt8() {
        val model = File("src/main/assets/$MODEL_ASSET")
        assertTrue("missing $model", model.isFile)
        val digest = MessageDigest.getInstance("SHA-256").digest(model.readBytes())
        assertEquals(MODEL_SHA256, digest.joinToString("") { "%02x".format(it) })
    }

    private companion object {
        const val MODEL_SHA256 = "e4b118e5e4531945de2e659742c7c590f7536f8d0ed26d135abcfe83b4779d13"
    }
}
