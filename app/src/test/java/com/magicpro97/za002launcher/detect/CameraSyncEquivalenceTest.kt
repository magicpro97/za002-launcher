package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.data.camera.CameraOrientationMigration
import com.magicpro97.za002launcher.data.camera.applyCameraSlotSwap
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.camera.clearAllQuadTileCalibrations
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.camera.readCameraMap
import com.magicpro97.za002launcher.data.camera.readQuadTileCalibration
import com.magicpro97.za002launcher.data.camera.readQuadTileCalibrations
import com.magicpro97.za002launcher.data.camera.writeCameraMap
import com.magicpro97.za002launcher.data.camera.writeQuadTileCalibration
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import com.magicpro97.za002launcher.detect.gl.CameraGlMath
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraMapping
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.SideCamOverlay
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Exhaustive cross-consumer equivalence, CPU↔GPU pixel parity, migration/reset, and
 * static architectural guard tests for the unified camera pipeline.
 */
class CameraSyncEquivalenceTest {

    private val allAngles = listOf(
        CameraViewAngle.FRONT,
        CameraViewAngle.REAR,
        CameraViewAngle.LEFT,
        CameraViewAngle.RIGHT,
    )

    @Test
    fun allSevenConsumersResolveIdenticalCameraMappingAcrossSwapsAndAllSixteenOrientations() {
        val swaps = listOf(
            CameraMap.DEFAULT,
            CameraMap.DEFAULT.withSwap(CameraViewAngle.FRONT, CameraViewAngle.RIGHT),
            CameraMap.DEFAULT.withSwap(CameraViewAngle.LEFT, CameraViewAngle.REAR),
            CameraMap.DEFAULT.withSwap(CameraViewAngle.FRONT, CameraViewAngle.LEFT)
                .withSwap(CameraViewAngle.REAR, CameraViewAngle.RIGHT),
        )
        val rotations = listOf(0, 90, 180, 270)
        val bools = listOf(false, true)

        for (base in swaps) {
            for (rot in rotations) {
                for (fx in bools) {
                    for (fy in bools) {
                        var map = base
                        for (a in allAngles) {
                            map = map.withSlot(a, map.quadrantOf(a), rot, fx, fy)
                        }
                        // Bijection invariant holds for every variant.
                        assertEquals((0..3).toSet(), allAngles.map(map::quadrantOf).toSet())

                        val config = QuadCameraConfig(feedMode = CameraFeedMode.QUAD_2X2, cameraMap = map)
                        for (angle in allAngles) {
                            val expected = CameraMapping(
                                roi = NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(map.quadrantOf(angle))),
                                rotation = rot,
                                flipX = fx,
                                flipY = fy,
                            )
                            val side = angle.toSurroundSide()
                            val paneAngle = config.quadPaneAngle(CameraQuadrant.fromIndex(map.quadrantOf(angle)))

                            // 1. Home 4-Cam
                            assertEquals("Home 4-Cam $angle", expected, config.previewMapping(paneAngle))
                            // 2. Home Single-Cam HW TextureView
                            assertEquals("Home Single-Cam HW $angle", expected, config.copy(viewAngle = angle).viewMapping())
                            // 3. Home Single-Cam Fallback bitmap
                            assertEquals("Home Single-Cam Fallback $angle", expected, config.previewMapping(angle))
                            // 4. Fullscreen 4-Cam & Mini-quad
                            assertEquals("Fullscreen 4-Cam $angle", expected, map.mappingFor(config.feedMode, angle))
                            // 5. Fullscreen Single-Cam (right column)
                            assertEquals("Fullscreen Single-Cam $angle", expected, config.full360Mapping(angle))
                            // 6. Turn-Signal (LEFT/RIGHT) live + trial
                            if (angle == CameraViewAngle.LEFT || angle == CameraViewAngle.RIGHT) {
                                val overlay = if (angle == CameraViewAngle.LEFT) SideCamOverlay.LEFT else SideCamOverlay.RIGHT
                                assertEquals("Turn-Signal live $angle", expected, turnCameraCrop(config, side))
                                assertEquals(
                                    "Turn-Signal trial $angle",
                                    expected,
                                    turnCameraCrop(config, side, TurnCameraTrial(overlay, dvrLayout = false, cameraMap = map)),
                                )
                            }
                            // 7. ADAS Surround + FarTile
                            assertEquals("ADAS Surround $side", expected, config.mappingFor(side))
                            val subBox = NormalizedRoi(0.25f, 0.20f, 0.75f, 0.60f)
                            val expectedFar = subRoiInSource(expected.roi, subBox, rot, fx, fy)
                            assertTrue(expectedFar.left >= expected.roi.left - 1e-5f && expectedFar.right <= expected.roi.right + 1e-5f)
                            assertTrue(expectedFar.top >= expected.roi.top - 1e-5f && expectedFar.bottom <= expected.roi.bottom + 1e-5f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun yuvAndShaderSampleTheSameRectangularViewport() {
        val frameW = 128
        val frameH = 72
        val quadW = frameW / 2
        val quadH = frameH / 2
        val luma = ByteArray(frameW * frameH) { index -> ((index % frameW) * 3 + (index / frameW) * 17).toByte() }
        val neutral = ByteArray(frameW * frameH / 4) { 128.toByte() }
        for ((viewW, viewH) in listOf(464 to 354, 950 to 640)) {
            for (quadrant in 0..3) for (rotation in listOf(0, 90, 180, 270)) for (flip in 0..3) {
                val roi = NormalizedRoi.forQuadrant(CameraQuadrant.fromIndex(quadrant))
                val flipX = flip and 1 != 0
                val flipY = flip and 2 != 0
                val sideways = rotation % 180 != 0
                val sourceW = if (sideways) quadH else quadW
                val sourceH = if (sideways) quadW else quadH
                val upright = IntArray(sourceW * sourceH)
                val rgb = IntArray(upright.size)
                yuv420ToRgbAndLuma(
                    ByteBuffer.wrap(luma), ByteBuffer.wrap(neutral), ByteBuffer.wrap(neutral),
                    frameW, 1, quadW, 1, frameW, frameH, sourceW, sourceH, rgb, upright,
                    CameraMapping(roi, rotation, flipX, flipY),
                )
                val crop = CameraGlMath.computeSingleCamViewportTransform(
                    CameraViewAngle.LEFT, sourceW.toFloat(), sourceH.toFloat(), viewW.toFloat(), viewH.toFloat(),
                )
                val gl = CameraGlMath.buildSinglePxToQuadMatrix(crop, sourceW.toFloat(), sourceH.toFloat(), rotation, flipX, flipY)
                for (stRot in 0..3) {
                    val oes = CameraGlMath.computeRawToOesMatrix(cameraStMatrix(stRot))
                    for (x in listOf(3.23f, 82.79f, viewW - 2.75f)) for (y in listOf(5.37f, 124.31f, viewH - 0.8f)) {
                        val ux = floor((x - crop.offsetX) / crop.scale).toInt().coerceIn(0, sourceW - 1)
                        val uy = floor((y - crop.offsetY) / crop.scale).toInt().coerceIn(0, sourceH - 1)
                        val qx = (gl[0] * x + gl[3] * y + gl[6]).coerceIn(0.5f / quadW, 1f - 0.5f / quadW)
                        val qy = (gl[1] * x + gl[4] * y + gl[7]).coerceIn(0.5f / quadH, 1f - 0.5f / quadH)
                        val rawX = floor((oes[0] * (roi.left + qx * roi.width) + oes[6]) * frameW).toInt()
                        val rawY = floor((oes[4] * (roi.top + qy * roi.height) + oes[7]) * frameH).toInt()
                        assertEquals("view=$viewW rotation=$rotation flip=$flip quadrant=$quadrant",
                            upright[uy * sourceW + ux], luma[rawY * frameW + rawX].toInt() and 255)
                    }
                }
            }
        }
    }

    @Test
    fun computePreviewBufferSizePreservesPhysicalRotatedAspectRatio() {
        val srcW = 1280
        val srcH = 720
        val roi = NormalizedRoi.QUAD_TOP_LEFT // 640×360 (16:9)
        val landscape = computePreviewBufferSize(srcW, srcH, CameraMapping(roi, 0), QUAD_PREVIEW_HOME_MAX_DIM)
        val portrait = computePreviewBufferSize(srcW, srcH, CameraMapping(roi, 270), QUAD_PREVIEW_HOME_MAX_DIM)
        assertEquals(384 to 216, landscape)
        assertEquals(216 to 384, portrait)
        assertEquals((640f / 360f), landscape.first.toFloat() / landscape.second, 0.02f)
        assertEquals((360f / 640f), portrait.first.toFloat() / portrait.second, 0.02f)

        val full360Landscape = computePreviewBufferSize(srcW, srcH, CameraMapping(roi, 0), QUAD_PREVIEW_FULL360_MAX_DIM)
        val full360Portrait = computePreviewBufferSize(srcW, srcH, CameraMapping(roi, 270), QUAD_PREVIEW_FULL360_MAX_DIM)
        assertEquals(512 to 288, full360Landscape)
        assertEquals(288 to 512, full360Portrait)

        val sidePortrait = computePreviewBufferSize(srcW, srcH, CameraMapping(roi, 90), SIDE_CAM_MAX_DIM)
        assertEquals(360, sidePortrait.second)
        assertEquals(0, sidePortrait.first % 2)
        assertEquals((360f / 640f), sidePortrait.first.toFloat() / sidePortrait.second, 0.02f)
    }

    @Test
    fun migrationAndLegacyJsonImportFoldAe82fe9KeysIntoCameraMapAndRemoveAllLegacyKeys() = runTest {
        val legacyBaseRotFront = intPreferencesKey("quad_tile_FRONT_base_rot")
        val legacyFlipXFront = booleanPreferencesKey("quad_tile_FRONT_flipx")
        val legacyFlipYLeft = booleanPreferencesKey("quad_tile_LEFT_flipy")
        val legacyScaleFront = floatPreferencesKey("quad_tile_FRONT_scale")

        val oldPrefs = mutablePreferencesOf(
            stringPreferencesKey("adas_custom_quad_order") to "0:3:2:1",
            stringPreferencesKey("adas_custom_quad_rotations") to "270:90:270:90",
            legacyBaseRotFront to 90,
            legacyFlipXFront to true,
            legacyFlipYLeft to true,
            legacyScaleFront to 0.75f,
        )

        assertTrue(CameraOrientationMigration.shouldMigrate(oldPrefs))
        val migrated = CameraOrientationMigration.migrate(oldPrefs)
        assertFalse(CameraOrientationMigration.shouldMigrate(migrated))

        val map = migrated.readCameraMap()
        // FRONT: 270 + 90 = 0°, flipX = true, flipY = false
        assertEquals(0, map.rotationOf(CameraViewAngle.FRONT))
        assertTrue(map.flipXOf(CameraViewAngle.FRONT))
        assertFalse(map.flipYOf(CameraViewAngle.FRONT))
        // LEFT: 270°, flipX = false, flipY = true
        assertEquals(270, map.rotationOf(CameraViewAngle.LEFT))
        assertFalse(map.flipXOf(CameraViewAngle.LEFT))
        assertTrue(map.flipYOf(CameraViewAngle.LEFT))
        // Legacy sub-1.0f scale clamped safely to 1.0f on read
        assertEquals(1.0f, migrated.readQuadTileCalibration(CameraViewAngle.FRONT).scale, 0f)
        // Zero legacy orientation keys remain in DataStore
        assertTrue(migrated.asMap().keys.none { it.name.endsWith("_base_rot") || it.name.endsWith("_flipx") || it.name.endsWith("_flipy") })

        // Same ae82fe9 JSON imported via applyLauncherConfig yields identical CameraMap + clean keys
        val legacyJson = JSONObject(
            """{
                "adas_custom_quad_order": "0:3:2:1",
                "adas_custom_quad_rotations": "270:90:270:90",
                "quad_tile_FRONT_base_rot": 90,
                "quad_tile_FRONT_flipx": true,
                "quad_tile_LEFT_flipy": true,
                "quad_tile_FRONT_scale": 0.75
            }""",
        )
        val imported = mutablePreferencesOf()
        applyLauncherConfig(imported, legacyJson)
        assertEquals(map, imported.readCameraMap())
        assertEquals(1.0f, imported.readQuadTileCalibration(CameraViewAngle.FRONT).scale, 0f)
        assertTrue(imported.asMap().keys.none { it.name.endsWith("_base_rot") || it.name.endsWith("_flipx") || it.name.endsWith("_flipy") })

        // Export from canonical prefs round-trips flips cleanly and never emits legacy keys
        val exported = JSONObject(exportLauncherConfig(migrated).toString())
        assertTrue(exported.keys().asSequence().none { it.endsWith("_base_rot") || it.endsWith("_flipx") || it.endsWith("_flipy") })
        assertEquals("1:0:2:0", exported.getString("adas_custom_quad_flips"))
        val reimported = mutablePreferencesOf()
        applyLauncherConfig(reimported, exported)
        assertEquals(map, reimported.readCameraMap())
    }

    @Test
    fun swapCameraSlotsMatchesSettingsQuadrantSwapAndResetClearsAllFramingKeys() {
        val dragPrefs = mutablePreferencesOf()
        val settingsPrefs = mutablePreferencesOf()

        val initialMap = CameraMap.DEFAULT
            .withFlipXToggled(CameraViewAngle.FRONT)
            .withFlipYToggled(CameraViewAngle.RIGHT)
        val frontCalib = QuadTileCalibration(scale = 1.6f, rotDeg = 7f, dx = 0.08f, dy = -0.05f)
        val rightCalib = QuadTileCalibration(scale = 1.25f, rotDeg = -4f, dx = -0.1f, dy = 0.06f)

        for (p in listOf(dragPrefs, settingsPrefs)) {
            p.writeCameraMap(initialMap)
            p.writeQuadTileCalibration(CameraViewAngle.FRONT, frontCalib)
            p.writeQuadTileCalibration(CameraViewAngle.RIGHT, rightCalib)
        }

        // Drag-to-swap: FRONT ↔ RIGHT
        dragPrefs.applyCameraSlotSwap(CameraViewAngle.FRONT, CameraViewAngle.RIGHT)

        // Settings setQuadAngleQuadrant(FRONT, TOP_RIGHT(1)): looks up angleOf(1) == RIGHT, delegates to swapCameraSlots
        val targetAngle = settingsPrefs.readCameraMap().angleOf(CameraQuadrant.TOP_RIGHT.index)
        settingsPrefs.applyCameraSlotSwap(CameraViewAngle.FRONT, targetAngle)

        assertEquals(dragPrefs.readCameraMap(), settingsPrefs.readCameraMap())
        assertEquals(dragPrefs.readQuadTileCalibrations(), settingsPrefs.readQuadTileCalibrations())
        // Flips followed their physical cameras across the swap
        assertFalse(dragPrefs.readCameraMap().flipXOf(CameraViewAngle.FRONT))
        assertTrue(dragPrefs.readCameraMap().flipYOf(CameraViewAngle.FRONT))
        assertTrue(dragPrefs.readCameraMap().flipXOf(CameraViewAngle.RIGHT))
        assertFalse(dragPrefs.readCameraMap().flipYOf(CameraViewAngle.RIGHT))

        // Clean reset removes 100% of quad_tile_* keys while leaving CameraMap intact
        dragPrefs.clearAllQuadTileCalibrations()
        assertTrue(dragPrefs.asMap().keys.none { it.name.startsWith("quad_tile_") })
        assertEquals(QuadTileCalibration.defaults, dragPrefs.readQuadTileCalibrations())
        assertEquals(settingsPrefs.readCameraMap(), dragPrefs.readCameraMap())
    }

    @Test
    fun staticArchitecturalGuardPreventsRegressionsInMainSourceTree() {
        val mainJavaDir = locateMainJavaDir()
        assertTrue("Expected app/src/main/java at ${mainJavaDir.absolutePath}", mainJavaDir.isDirectory)

        val ktFiles = mainJavaDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected Kotlin source files under ${mainJavaDir.absolutePath}", ktFiles.size > 20)

        val bannedGlobalPatterns = listOf(
            Regex("\\bbaseRotDeg\\b"),
            Regex("detachFromGLContext|attachToGLContext|reconfigurePreviewIfNeeded"),
            Regex("quad_tile_.*_base_rot"),
            Regex("quad_tile_.*_flip"),
        )
        val uiMirrorGuardFiles = setOf("CameraOverlayHost.kt", "CarStatusPane.kt", "HomeScreen.kt")
        val adHocFlipPatterns = listOf(
            Regex("scale\\(\\s*-1f\\s*,\\s*1f"),
            Regex("scale\\(\\s*1f\\s*,\\s*-1f"),
        )

        val violations = mutableListOf<String>()
        for (file in ktFiles) {
            val content = file.readText()
            if (file.name in setOf("CameraOverlayHost.kt", "TurnSignalCameraController.kt")) {
                assertTrue("${file.name} must request hardware acceleration", "FLAG_HARDWARE_ACCELERATED" in content)
            }
            for (pattern in bannedGlobalPatterns) {
                pattern.findAll(content).forEach { match ->
                    violations.add("${file.name}: banned pattern '${pattern.pattern}' matched '${match.value}'")
                }
            }
            if (file.name in uiMirrorGuardFiles) {
                for (pattern in adHocFlipPatterns) {
                    pattern.findAll(content).forEach { match ->
                        violations.add("${file.name}: banned ad-hoc UI flip '${match.value}'")
                    }
                }
            }
            if (file.name == "CarStatusPane.kt") {
                val tileBlockRegex = Regex("placeWithLayer\\s*\\([^)]*\\)\\s*\\{[^}]*(scaleX|scaleY|rotationZ)")
                tileBlockRegex.findAll(content).forEach {
                    violations.add("${file.name}: QuadCameraTile/CarCenteredQuadViewport must not use placeWithLayer with scaleX/scaleY/rotationZ")
                }
            }
        }
        assertTrue("Static architectural guard violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    private fun locateMainJavaDir(): File {
        val candidates = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
        )
        return candidates.firstOrNull { it.isDirectory } ?: File("src/main/java")
    }
}
