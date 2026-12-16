package com.magicpro97.za002launcher.detect

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.data.CameraOrientationMigration
import com.magicpro97.za002launcher.data.applyCameraSlotSwap
import com.magicpro97.za002launcher.data.applyLauncherConfig
import com.magicpro97.za002launcher.data.clearAllQuadTileCalibrations
import com.magicpro97.za002launcher.data.exportLauncherConfig
import com.magicpro97.za002launcher.data.readCameraMap
import com.magicpro97.za002launcher.data.readQuadTileCalibration
import com.magicpro97.za002launcher.data.readQuadTileCalibrations
import com.magicpro97.za002launcher.data.writeCameraMap
import com.magicpro97.za002launcher.data.writeQuadTileCalibration
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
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
    fun cpuYuvSamplerAndGpuTextureMatrixArePixelEquivalentAcrossAllSixteenOrientations() {
        // 32×32 synthetic 2×2 YUV mosaic (each quadrant is 16×16 luma, 8×8 chroma).
        // Inside TOP_RIGHT quadrant (x=16..31, y=0..15), assign a unique luma to EVERY pixel (x,y)
        // so that an asymmetric pattern can never accidentally match a wrong rotation or flip!
        val srcW = 32
        val srcH = 32
        val qSize = 16
        val yArr = ByteArray(srcW * srcH)
        val uArr = ByteArray((srcW / 2) * (srcH / 2)) { 128.toByte() }
        val vArr = ByteArray((srcW / 2) * (srcH / 2)) { 128.toByte() }

        val qOriginX = 16
        val qOriginY = 0
        for (ly in 0 until qSize) {
            for (lx in 0 until qSize) {
                // Unique luma 0..255 encoding exact source coordinates (lx, ly) inside quadrant.
                yArr[(qOriginY + ly) * srcW + (qOriginX + lx)] = (ly * 16 + lx).toByte()
            }
        }

        val yBuf = ByteBuffer.wrap(yArr)
        val uBuf = ByteBuffer.wrap(uArr)
        val vBuf = ByteBuffer.wrap(vArr)

        val roi = NormalizedRoi.QUAD_TOP_RIGHT
        val dstW = qSize
        val dstH = qSize
        val argb = IntArray(dstW * dstH)
        val luma = IntArray(dstW * dstH)

        // Square viewport matching quadrant 1:1 so TextureView coordinates map directly to output pixels.
        val viewW = dstW.toFloat()
        val viewH = dstH.toFloat()

        for (rot in listOf(0, 90, 180, 270)) {
            for (fx in listOf(false, true)) {
                for (fy in listOf(false, true)) {
                    val mapping = CameraMapping(roi = roi, rotation = rot, flipX = fx, flipY = fy)
                    yuv420ToRgbAndLuma(
                        yBuf = yBuf, uBuf = uBuf, vBuf = vBuf,
                        yRowStride = srcW, yPixelStride = 1,
                        uvRowStride = srcW / 2, uvPixelStride = 1,
                        srcW = srcW, srcH = srcH,
                        dstW = dstW, dstH = dstH,
                        outArgb = argb, outLuma = luma,
                        mapping = mapping,
                    )
                    val gpuTx = quadrantCenterCropTransform(
                        viewW = viewW,
                        viewH = viewH,
                        bufW = srcW.toFloat(),
                        bufH = srcH.toFloat(),
                        mapping = mapping,
                    )

                    // For every pixel in the 16×16 quadrant, verify the exact source pixel (lx, ly)
                    // sampled by CPU YUV lands at the EXACT same output pixel (dx, dy) under GPU Matrix!
                    for (dy in 0 until dstH) {
                        for (dx in 0 until dstW) {
                            val sampledCode = luma[dy * dstW + dx]
                            val srcLx = sampledCode and 0x0F
                            val srcLy = (sampledCode ushr 4) and 0x0F
                            val texX = (roi.left + (srcLx + 0.5f) / qSize * roi.width) * viewW
                            val texY = (roi.top + (srcLy + 0.5f) / qSize * roi.height) * viewH
                            val (gx, gy) = gpuTx.mapTexturePoint(texX, texY)
                            assertEquals("rot=$rot fx=$fx fy=$fy px=($dx,$dy) X", dx + 0.5f, gx, 1e-3f)
                            assertEquals("rot=$rot fx=$fx fy=$fy px=($dx,$dy) Y", dy + 0.5f, gy, 1e-3f)
                        }
                    }

                    // Also verify unrotateNormalizedRect is the exact inverse of the forward transform.
                    val box = NormalizedRoi(0.125f, 0.25f, 0.375f, 0.5f)
                    val unrot = unrotateNormalizedRect(box.left, box.top, box.right, box.bottom, rot, fx, fy)
                    val (cX, cY) = gpuTx.mapTexturePoint(
                        (roi.left + unrot.centerX * roi.width) * viewW,
                        (roi.top + unrot.centerY * roi.height) * viewH,
                    )
                    assertEquals("unrot center X rot=$rot fx=$fx fy=$fy", gpuTx.crop.mapNormX(box.centerX), cX, 1e-3f)
                    assertEquals("unrot center Y rot=$rot fx=$fx fy=$fy", gpuTx.crop.mapNormY(box.centerY), cY, 1e-3f)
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
