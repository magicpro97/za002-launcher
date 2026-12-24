package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.domain.adas.BoxReject
import com.magicpro97.za002launcher.domain.adas.ObjectClass
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.adas.Tracker
import com.magicpro97.za002launcher.domain.adas.WarnLevel
import com.magicpro97.za002launcher.domain.adas.Warning
import com.magicpro97.za002launcher.domain.adas.boxReject
import com.magicpro97.za002launcher.domain.adas.isValidBox
import com.magicpro97.za002launcher.domain.adas.warnByDistance
import com.magicpro97.za002launcher.domain.camera.CameraSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoGeometryTest {
    private fun box(roi: Roi, modelPx: Float): Warning {
        val half = modelPx / 600f
        val rect = roi.toFrame(floatArrayOf(0.5f - half, 0.5f - half, 0.5f + half, 0.5f + half), 300, 320, 180)
        return Warning(ObjectClass.CAR, 0.6f, rect.left, rect.top, rect.right, rect.bottom, 30f,
            WarnLevel.NONE, modelScale = roi.scale(300), farTile = roi.threshold == FAR_THRESHOLD)
    }

    @Test fun readabilityUsesEachTileScaleAfterMapping() {
        val near = nearRoi(320, 180)
        for (roi in listOf(near, farRoi(320, 180, 411), farRoi(320, 180, 261))) {
            for (px in listOf(22f, 25f, 30f)) {
                val w = box(roi, px)
                assertEquals(px, (w.bottom - w.top) * roi.scale(300), 0.001f)
                assertTrue(w.isValidBox(320f, 180f))
            }
            assertEquals(BoxReject.SMALL, box(roi, 20f).boxReject(320f, 180f, SurroundSide.FRONT))
        }
        assertFalse(box(near, 22f).copy(modelScale = 1f).isValidBox(320f, 180f))
    }

    @Test fun uprightCameraCropAndMappedCentre() {
        val roi = cameraFarRoi(320, 180, 411, CameraSlot(0, 0))
        assertEquals(Roi(119, 19, 82, 82, FAR_THRESHOLD), roi)
        val hit = box(roi, 30f)
        assertEquals(60f, (hit.bottom + hit.top) / 2f, 0.001f)
        assertEquals(farRoi(320, 180, 411), cameraFarRoi(320, 180, 411, CameraSlot(0, 270)))
    }

    @Test fun uprightSideTilesOverlapAcrossTheRoadAfterSensorRotation() {
        for ((side, slot) in listOf(SurroundSide.LEFT to CameraSlot(2, 270),
            SurroundSide.RIGHT to CameraSlot(3, 90))) {
            val centre = requireNotNull(uprightSideRoi(side, slot, 320, 180))
            assertEquals(centre, uprightSideRoi(side, slot.copy(rotationDeg = 0), 320, 180))
            assertEquals(Roi(70, 0, 180, 108, NEAR_THRESHOLD), centre)
            assertEquals(Roi(19, 0, 180, 108, NEAR_THRESHOLD), centre.sideEnd(320, right = false))
            assertEquals(Roi(121, 0, 180, 108, NEAR_THRESHOLD), centre.sideEnd(320, right = true))
            assertNull(uprightSideRoi(side, slot.copy(rotationDeg = 180), 320, 180))
        }
        assertNull(uprightSideRoi(SurroundSide.FRONT, CameraSlot(0, 0), 320, 180))
    }

    @Test fun zoomFragmentsDoNotHidePeopleOrOtherCars() {
        val w = box(nearRoi(320, 180), 80f)
        val part = w.copy(left = w.left + 10f, right = w.right - 10f)
        assertTrue(w.containsVehiclePart(part))
        assertFalse(w.containsVehiclePart(part.copy(objectClass = ObjectClass.PEDESTRIAN)))
        assertFalse(w.containsVehiclePart(part.copy(left = 10f, right = 20f)))
    }

    @Test fun smallFarJitterCannotEscalateDistanceToCollision() {
        val tracker = Tracker()
        val w = box(farRoi(320, 180, 411), 35f)
        tracker.update(listOf(w), 1000L, 320f)
        val next = tracker.update(listOf(w.copy(distanceM = 18f)), 1080L, 320f).tracks.single()
        assertNull(next.warning.ttcS)
        assertEquals(warnByDistance(next.warning.distanceM), next.warning.level)
    }
}
