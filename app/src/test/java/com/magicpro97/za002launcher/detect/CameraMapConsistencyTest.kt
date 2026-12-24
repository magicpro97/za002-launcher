package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.magicpro97.za002launcher.data.camera.applyCameraSlotSwap
import com.magicpro97.za002launcher.data.camera.CameraMapMigration
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.camera.readCameraMap
import com.magicpro97.za002launcher.data.camera.readQuadTileCalibration
import com.magicpro97.za002launcher.data.camera.setCameraSlot
import com.magicpro97.za002launcher.data.camera.swapCameraSlots
import com.magicpro97.za002launcher.data.camera.writeCameraMap
import com.magicpro97.za002launcher.data.camera.writeQuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraMapping
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CameraMapConsistencyTest {
    @get:Rule val folder = TemporaryFolder()

    private val oldFile = """{"turn_signal_left_cam_index":3,"turn_signal_left_rotation":180,"turn_signal_right_cam_index":1,"turn_signal_right_rotation":90}"""
    private val order = listOf(0, 3, 2, 1)
    private val rotations = listOf(270, 90, 270, 90)
    private val angles = listOf(CameraViewAngle.FRONT, CameraViewAngle.REAR, CameraViewAngle.LEFT, CameraViewAngle.RIGHT)
    private val rois = listOf(NormalizedRoi.QUAD_TOP_LEFT, NormalizedRoi.QUAD_TOP_RIGHT,
        NormalizedRoi.QUAD_BOTTOM_LEFT, NormalizedRoi.QUAD_BOTTOM_RIGHT)

    @Test
    fun allResolversAgreeAndEveryPrefsVariantIsBijective() {
        val oldPrefs = mutablePreferencesOf()
        applyLauncherConfig(oldPrefs, JSONObject(oldFile))
        val customOrder = listOf(2, 1, 3, 0)
        val customRotations = listOf(0, 180, 90, 270)
        val variants = listOf(
            Triple(CameraMap.from(null, null), order, rotations),
            Triple(CameraMap.from(customOrder, rotations), customOrder, rotations),
            Triple(CameraMap.from(order, customRotations), order, customRotations),
            Triple(CameraMap.from(customOrder, customRotations), customOrder, customRotations),
            Triple(CameraMap.DEFAULT.withSlot(CameraViewAngle.RIGHT, 2, 180), listOf(0, 3, 1, 2), listOf(270, 90, 270, 180)),
            Triple(oldPrefs.readCameraMap(), listOf(0, 2, 3, 1), listOf(270, 90, 180, 90)),
        )
        for ((map, expectedOrder, expectedRotations) in variants) {
            val config = QuadCameraConfig(cameraMap = map)
            assertEquals((0..3).toSet(), angles.map(map::quadrantOf).toSet())
            assertEquals(expectedOrder, config.effectiveQuadOrder())
            assertEquals(expectedRotations, map.rotations())
            for ((i, angle) in angles.withIndex()) {
                val position = expectedOrder[i]
                val expected = CameraMapping(rois[position], expectedRotations[i])
                val paneAngle = config.quadPaneAngle(CameraQuadrant.fromIndex(position))
                assertEquals(angle, map.angleOf(map.quadrantOf(angle)))
                assertEquals(angle, paneAngle)
                assertEquals("quad pane $angle", expected, config.previewMapping(paneAngle))
                assertEquals("full-screen 360 $angle", expected, config.full360Mapping(angle))
                val side = angle.toSurroundSide()
                assertEquals("scheduled ADAS $side", expected, CameraMapping(config.roiFor(side), config.rotationFor(side)))
                for (overlay in listOf(SideCamOverlay.LEFT, SideCamOverlay.RIGHT)) {
                    if (overlay.name != angle.name) continue
                    val requestedSide = requireNotNull(overlay.toSurroundSideOrNull())
                    assertEquals("side overlay $overlay", expected, turnCameraCrop(config, requestedSide))
                    assertEquals("DVR layout $overlay", expected,
                        turnCameraCrop(config, requestedSide, TurnCameraTrial(overlay, dvrLayout = true, cameraMap = map)))
                }
            }
        }
    }

    @Test
    fun malformedOrPartialPairsFallBackTogether() {
        val otherOrder = listOf(3, 2, 0, 1)
        val otherRotations = listOf(0, 0, 180, 180)
        for ((o, r) in listOf(otherOrder to null, null to otherRotations, listOf(0, 0, 1, 2) to otherRotations,
            otherOrder to listOf(0, 0, 45, 180), listOf(0, 1, 2) to otherRotations)) {
            assertEquals(CameraMap.DEFAULT, CameraMap.from(o, r))
        }
        val prefs = mutablePreferencesOf()
        applyLauncherConfig(prefs, JSONObject("""{"adas_custom_quad_order":"3:2:0:1","adas_custom_quad_rotations":"0:0:180:180"}"""))
        applyLauncherConfig(prefs, JSONObject("""{"adas_custom_quad_order":"broken","adas_custom_quad_rotations":"0:0:180:180"}"""))
        assertEquals(CameraMap.DEFAULT, prefs.readCameraMap())
    }

    @Test
    fun slotWriterRoundTripsOnDiskAndThroughExport() = runTest {
        val file = folder.root.resolve("launcher.preferences_pb")
        val expected = CameraMap.DEFAULT.withSlot(CameraViewAngle.RIGHT, 3, 180)
        val writerJob = Job()
        val writer = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + writerJob)) { file }
        try {
            writer.setCameraSlot(CameraViewAngle.RIGHT, 3, 180)
            val snapshot = writer.data.first()
            assertEquals(expected, snapshot.readCameraMap())
            val json = JSONObject(exportLauncherConfig(snapshot).toString())
            assertEquals("0:1:2:3", json.getString("adas_custom_quad_order"))
            assertEquals("270:90:270:180", json.getString("adas_custom_quad_rotations"))
            val imported = mutablePreferencesOf()
            applyLauncherConfig(imported, json)
            assertEquals(expected, imported.readCameraMap())
        } finally {
            writerJob.cancelAndJoin()
        }
        val readerJob = Job()
        try {
            val reader = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + readerJob)) { file }
            assertEquals(expected, reader.data.first().readCameraMap())
        } finally {
            readerJob.cancelAndJoin()
        }
    }

    @Test
    fun oldDataStoreAndOldExportMigrateToTheSameMapOnlyOnce() = runTest {
        val legacy = mutablePreferencesOf(
            intPreferencesKey("turn_signal_left_cam_index") to 3,
            intPreferencesKey("turn_signal_left_rotation") to 180,
            intPreferencesKey("turn_signal_right_cam_index") to 1,
            intPreferencesKey("turn_signal_right_rotation") to 90,
        )
        assertTrue(CameraMapMigration.shouldMigrate(legacy))
        val migrated = CameraMapMigration.migrate(legacy)
        assertFalse(CameraMapMigration.shouldMigrate(migrated))
        val imported = mutablePreferencesOf()
        applyLauncherConfig(imported, JSONObject(oldFile))
        assertEquals(CameraMap.DEFAULT.withSlot(CameraViewAngle.LEFT, 3, 180), migrated.readCameraMap())
        assertEquals(migrated.readCameraMap(), imported.readCameraMap())
        val exported = exportLauncherConfig(migrated)
        assertFalse(exported.keys().asSequence().any { it.startsWith("turn_signal_") })
        assertTrue(migrated.asMap().keys.none { it.name.startsWith("turn_signal_") })

        val invalid = mutablePreferencesOf(intPreferencesKey("turn_signal_left_cam_index") to 9,
            intPreferencesKey("turn_signal_left_rotation") to 270)
        val cleaned = CameraMapMigration.migrate(invalid)
        assertEquals(CameraMap.DEFAULT, cleaned.readCameraMap())
        assertTrue(cleaned.asMap().isEmpty())
    }

    @Test
    fun withSwapExchangesBothSlotsAndBothAnglesLeaveOthersTouched() {
        val map = CameraMap.DEFAULT // FRONT=q0r270, REAR=q3r90, LEFT=q2r270, RIGHT=q1r90
        val swapped = map.withSwap(CameraViewAngle.FRONT, CameraViewAngle.RIGHT)
        // After swap: FRONT at q1r90 (was RIGHT), RIGHT at q0r270 (was FRONT)
        assertEquals(1, swapped.quadrantOf(CameraViewAngle.FRONT))
        assertEquals(90, swapped.rotationOf(CameraViewAngle.FRONT))
        assertEquals(0, swapped.quadrantOf(CameraViewAngle.RIGHT))
        assertEquals(270, swapped.rotationOf(CameraViewAngle.RIGHT))
        // REAR and LEFT unchanged
        assertEquals(3, swapped.quadrantOf(CameraViewAngle.REAR))
        assertEquals(90, swapped.rotationOf(CameraViewAngle.REAR))
        assertEquals(2, swapped.quadrantOf(CameraViewAngle.LEFT))
        assertEquals(270, swapped.rotationOf(CameraViewAngle.LEFT))
        // Bijection maintained
        val angles = listOf(CameraViewAngle.FRONT, CameraViewAngle.REAR, CameraViewAngle.LEFT, CameraViewAngle.RIGHT)
        assertEquals((0..3).toSet(), angles.map(swapped::quadrantOf).toSet())
        // Swap is symmetric (swap back = original)
        assertEquals(map, swapped.withSwap(CameraViewAngle.FRONT, CameraViewAngle.RIGHT))
    }

    @Test
    fun swapCameraSlotsMutatesSlotAndCalibrationTogether() {
        // Test applyCameraSlotSwap on in-memory MutablePreferences (avoids Windows DataStore rename bug).
        val prefs = mutablePreferencesOf()
        // Initial state: FRONT at q1r90, RIGHT at q0r270 (swapped from default)
        prefs.writeCameraMap(
            CameraMap.DEFAULT.withSlot(CameraViewAngle.FRONT, 1, 90)
                .withSlot(CameraViewAngle.RIGHT, 0, 270)
        )
        val calibFront = QuadTileCalibration(scale = 1.2f, rotDeg = 5f, dx = 0.1f, dy = 0.0f)
        val calibRight = QuadTileCalibration(scale = 1.4f, rotDeg = -3f, dx = 0.0f, dy = 0.05f)
        prefs.writeQuadTileCalibration(CameraViewAngle.FRONT, calibFront)
        prefs.writeQuadTileCalibration(CameraViewAngle.RIGHT, calibRight)
        // Apply the swap
        prefs.applyCameraSlotSwap(CameraViewAngle.FRONT, CameraViewAngle.RIGHT)
        val afterMap = prefs.readCameraMap()
        val afterFrontCalib = prefs.readQuadTileCalibration(CameraViewAngle.FRONT)
        val afterRightCalib = prefs.readQuadTileCalibration(CameraViewAngle.RIGHT)
        // Slots swapped back to default positions (FRONT=q0r270, RIGHT=q1r90)
        assertEquals(0, afterMap.quadrantOf(CameraViewAngle.FRONT))
        assertEquals(270, afterMap.rotationOf(CameraViewAngle.FRONT))
        assertEquals(1, afterMap.quadrantOf(CameraViewAngle.RIGHT))
        assertEquals(90, afterMap.rotationOf(CameraViewAngle.RIGHT))
        // Calibrations also swapped (each follows its camera)
        assertEquals(calibRight, afterFrontCalib)
        assertEquals(calibFront, afterRightCalib)
        // REAR and LEFT unchanged
        assertEquals(3, afterMap.quadrantOf(CameraViewAngle.REAR))
        assertEquals(2, afterMap.quadrantOf(CameraViewAngle.LEFT))
        // Applying to center tile (null) is a no-op for bijection — test via pure map swap
        val centered = CameraMap.DEFAULT
        // withSwap on same angle returns equal map
        assertEquals(centered, centered.withSwap(CameraViewAngle.FRONT, CameraViewAngle.FRONT))
    }
}
