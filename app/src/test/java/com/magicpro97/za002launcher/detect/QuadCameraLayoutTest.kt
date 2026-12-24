package com.magicpro97.za002launcher.detect

import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.domain.adas.SurroundSide
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.DEFAULT_QUAD_ORDER
import com.magicpro97.za002launcher.domain.camera.DEFAULT_QUAD_ORDER_LIST
import com.magicpro97.za002launcher.domain.camera.DEFAULT_QUAD_ROTATIONS
import com.magicpro97.za002launcher.domain.camera.DEFAULT_QUAD_ROTATIONS_LIST
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi
import com.magicpro97.za002launcher.domain.camera.cycleQuadRotation
import com.magicpro97.za002launcher.domain.camera.encodeQuadOrder
import com.magicpro97.za002launcher.domain.camera.encodeQuadRotations
import com.magicpro97.za002launcher.domain.camera.isValidQuadOrder
import com.magicpro97.za002launcher.domain.camera.normalizeQuadRotation
import com.magicpro97.za002launcher.domain.camera.parseQuadOrderOrNull
import com.magicpro97.za002launcher.domain.camera.parseQuadRotationsOrNull
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class QuadCameraLayoutTest {

    @Test
    fun parseIviCameraMapHandlesValidMissingMalformedAndDuplicateEntries() {
        val sampleFile = """
            # ZA002 AVM camera mapping
            NVP6158C_AHD  view:2:0:3:1  record:0:1:2:3
            NVP6158C      view:0:1:2:3  record:0:1:2:3
            TP2854,preview:3:2:1:0,view:3:0:1:2
            BROKEN_DUP    view:0:1:1:3
            BROKEN_RANGE  view:0:1:2:4
            BROKEN_COUNT  view:0:1:2
            BROKEN_TEXT   view:0:a:2:3
            NO_VIEW_TAG   record:0:1:2:3
        """.trimIndent()

        // Exact token match wins over prefix match ("NVP6158C" vs "NVP6158C_AHD").
        assertArrayEquals(intArrayOf(0, 1, 2, 3), parseIviCameraMap(sampleFile, "NVP6158C"))
        assertArrayEquals(intArrayOf(2, 0, 3, 1), parseIviCameraMap(sampleFile, "NVP6158C_AHD"))
        // Ignores `preview:` substring and parses actual `view:` field on comma-delimited line.
        assertArrayEquals(intArrayOf(3, 0, 1, 2), parseIviCameraMap(sampleFile, "TP2854"))

        // Missing / blank chip or invalid entries return null without throwing.
        assertNull(parseIviCameraMap(sampleFile, "UNKNOWN_CHIP"))
        assertNull(parseIviCameraMap(sampleFile, ""))
        assertNull(parseIviCameraMap("", "NVP6158C"))
        assertNull(parseIviCameraMap(sampleFile, "BROKEN_DUP"))
        assertNull(parseIviCameraMap(sampleFile, "BROKEN_RANGE"))
        assertNull(parseIviCameraMap(sampleFile, "BROKEN_COUNT"))
        assertNull(parseIviCameraMap(sampleFile, "BROKEN_TEXT"))
        assertNull(parseIviCameraMap(sampleFile, "NO_VIEW_TAG"))
    }

    @Test
    fun normalizedRoiCoversAllFourQuadrantsAll4AndSingleFull() {
        // Hardware-verified VF3 ZA002 quad order [0, 3, 2, 1] = [FRONT=TL(0), REAR=BR(3), LEFT=BL(2), RIGHT=TR(1)].
        assertArrayEquals(intArrayOf(0, 3, 2, 1), DEFAULT_QUAD_ORDER)
        assertEquals(listOf(0, 3, 2, 1), DEFAULT_QUAD_ORDER_LIST)
        assertEquals(NormalizedRoi.QUAD_TOP_LEFT, CameraMap.DEFAULT.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.FRONT))
        assertEquals(NormalizedRoi.QUAD_BOTTOM_RIGHT, CameraMap.DEFAULT.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.REAR))
        assertEquals(NormalizedRoi.QUAD_BOTTOM_LEFT, CameraMap.DEFAULT.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.LEFT))
        assertEquals(NormalizedRoi.QUAD_TOP_RIGHT, CameraMap.DEFAULT.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.RIGHT))
        assertEquals(NormalizedRoi.FULL, CameraMap.DEFAULT.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.ALL_4))

        // Malformed List<Int> order falls back to ZA002 default [0, 3, 2, 1].
        assertEquals(
            NormalizedRoi.QUAD_TOP_LEFT,
            CameraMap.from(listOf(0, 0, 0, 0), DEFAULT_QUAD_ROTATIONS_LIST).normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.FRONT),
        )
        assertEquals(
            NormalizedRoi.QUAD_BOTTOM_RIGHT,
            CameraMap.from(emptyList(), DEFAULT_QUAD_ROTATIONS_LIST).normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.REAR),
        )

        // Custom permutation override {2, 3, 0, 1}: FRONT=BL(2), REAR=BR(3), LEFT=TL(0), RIGHT=TR(1).
        val custom = CameraMap.from(listOf(2, 3, 0, 1), DEFAULT_QUAD_ROTATIONS_LIST)
        assertEquals(NormalizedRoi.QUAD_BOTTOM_LEFT, custom.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.FRONT))
        assertEquals(NormalizedRoi.QUAD_BOTTOM_RIGHT, custom.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.REAR))
        assertEquals(NormalizedRoi.QUAD_TOP_LEFT, custom.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.LEFT))
        assertEquals(NormalizedRoi.QUAD_TOP_RIGHT, custom.normalizedRoi(CameraFeedMode.QUAD_2X2, CameraViewAngle.RIGHT))

        // Manual frontQuadrant override places Front on chosen quadrant while keeping all 4 angles distinct.
        val angles = listOf(CameraViewAngle.FRONT, CameraViewAngle.REAR, CameraViewAngle.LEFT, CameraViewAngle.RIGHT)
        val overriddenRois = angles.map { angle ->
            CameraMap.DEFAULT.withLegacyOverrides(CameraQuadrant.TOP_LEFT, null to null, null to null)
                .normalizedRoi(CameraFeedMode.QUAD_2X2, angle)
        }
        assertEquals(NormalizedRoi.QUAD_TOP_LEFT, overriddenRois[0]) // FRONT already at TL(0); no swap
        assertEquals(NormalizedRoi.QUAD_BOTTOM_RIGHT, overriddenRois[1]) // REAR stays BR(3)
        assertEquals(NormalizedRoi.QUAD_BOTTOM_LEFT, overriddenRois[2]) // LEFT unchanged at BL(2)
        assertEquals(NormalizedRoi.QUAD_TOP_RIGHT, overriddenRois[3]) // RIGHT unchanged at TR(1)
        assertEquals(4, overriddenRois.toSet().size)

        // SINGLE_FULL always returns [0..1, 0..1] regardless of selected angle or quadrant override.
        for (angle in CameraViewAngle.entries) {
            assertEquals(
                NormalizedRoi.FULL,
                custom.normalizedRoi(CameraFeedMode.SINGLE_FULL, angle),
            )
        }

        // QuadCameraConfig.roiFor maps every SurroundSide cleanly using ZA002 default [0, 3, 2, 1]
        // and falls back to FULL in SINGLE_FULL.
        val quadCfg = QuadCameraConfig(feedMode = CameraFeedMode.QUAD_2X2)
        assertEquals(NormalizedRoi.QUAD_TOP_LEFT, quadCfg.frontRoi())
        assertEquals(NormalizedRoi.QUAD_TOP_LEFT, quadCfg.roiFor(SurroundSide.FRONT))
        assertEquals(NormalizedRoi.QUAD_BOTTOM_RIGHT, quadCfg.roiFor(SurroundSide.REAR))
        assertEquals(NormalizedRoi.QUAD_BOTTOM_LEFT, quadCfg.roiFor(SurroundSide.LEFT))
        assertEquals(NormalizedRoi.QUAD_TOP_RIGHT, quadCfg.roiFor(SurroundSide.RIGHT))

        val singleCfg = QuadCameraConfig(feedMode = CameraFeedMode.SINGLE_FULL)
        for (side in SurroundSide.entries) {
            assertEquals(NormalizedRoi.FULL, singleCfg.roiFor(side))
        }
    }

    @Test
    fun fullFourAngleCustomRemapMaintainsBijectionAndRoundTripsPersistence() {
        // Start from ZA002 default [F=0(TL), R=3(BR), L=2(BL), Ri=1(TR)].
        assertEquals("F=TL R=BR L=BL Ri=TR", CameraMap.DEFAULT.diagnosticOrder())

        val step1 = CameraMap.DEFAULT.withSlot(CameraViewAngle.REAR, 2, 90)
        // REAR takes BL(2); LEFT (previous owner of BL) swaps to BR(3); FRONT(0) and RIGHT(1) stay untouched.
        assertEquals(listOf(0, 2, 3, 1), step1.order())

        val changed = step1.withSlot(CameraViewAngle.RIGHT, 0, 90)
        val step2 = changed.order()
        // RIGHT takes TL(0); FRONT (previous owner of TL) swaps to TR(1); REAR(2) and LEFT(3) stay untouched.
        assertEquals(listOf(1, 2, 3, 0), step2)
        assertTrue(isValidQuadOrder(step2))

        // Persistence encode / decode round-trip and invalid rejection.
        assertEquals("1:2:3:0", encodeQuadOrder(step2))
        assertEquals(step2, parseQuadOrderOrNull("1:2:3:0"))
        assertNull(parseQuadOrderOrNull("0:1:1:3"))
        assertNull(parseQuadOrderOrNull("0:1:2:4"))
        assertNull(parseQuadOrderOrNull("0:1:2"))
        assertNull(parseQuadOrderOrNull(null))

        val cfg = QuadCameraConfig(cameraMap = changed)
        assertEquals(step2, cfg.effectiveQuadOrder())
        assertEquals(NormalizedRoi.QUAD_TOP_RIGHT, cfg.roiFor(SurroundSide.FRONT))
        assertEquals(NormalizedRoi.QUAD_BOTTOM_LEFT, cfg.roiFor(SurroundSide.REAR))
        assertEquals(NormalizedRoi.QUAD_BOTTOM_RIGHT, cfg.roiFor(SurroundSide.LEFT))
        assertEquals(NormalizedRoi.QUAD_TOP_LEFT, cfg.roiFor(SurroundSide.RIGHT))
    }

    @Test
    fun cameraViewAngleNextCyclesInDriverOrder() {
        assertEquals(CameraViewAngle.LEFT, CameraViewAngle.FRONT.nextAngle())
        assertEquals(CameraViewAngle.RIGHT, CameraViewAngle.LEFT.nextAngle())
        assertEquals(CameraViewAngle.REAR, CameraViewAngle.RIGHT.nextAngle())
        assertEquals(CameraViewAngle.ALL_4, CameraViewAngle.REAR.nextAngle())
        assertEquals(CameraViewAngle.FRONT, CameraViewAngle.ALL_4.nextAngle())
    }

    @Test
    fun quadrantCenterCropTransformAlignsCenterCoversViewportAndMatchesCropTransformPixelForPixel() {
        val scenarios = listOf(
            // Wider ROI than viewport (16:9 quad buffer 2560x1440 into 464x354 AR viewport)
            QuadScenario(viewW = 464f, viewH = 354f, bufW = 2560f, bufH = 1440f),
            // 16:9 smaller HAL buffer 1280x720 into 464x354 AR viewport
            QuadScenario(viewW = 464f, viewH = 354f, bufW = 1280f, bufH = 720f),
            // Taller ROI than viewport (4:3 quad buffer 640x480 into wide 600x300 viewport)
            QuadScenario(viewW = 600f, viewH = 300f, bufW = 640f, bufH = 480f),
        )
        val rois = listOf(
            NormalizedRoi.QUAD_TOP_LEFT,
            NormalizedRoi.QUAD_TOP_RIGHT,
            NormalizedRoi.QUAD_BOTTOM_LEFT,
            NormalizedRoi.QUAD_BOTTOM_RIGHT,
            NormalizedRoi.FULL,
        )
        val probePoints = listOf(
            0f to 0f,
            0.5f to 0.5f,
            1f to 1f,
            0.23f to 0.71f,
            0.82f to 0.19f,
        )

        for (s in scenarios) {
            for (roi in rois) {
                val tx = quadrantCenterCropTransform(s.viewW, s.viewH, s.bufW, s.bufH, roi)

                // 1. Center of ROI maps to exact viewport center.
                val (cx, cy) = tx.mapTexturePoint(roi.centerX * s.viewW, roi.centerY * s.viewH)
                assertEquals(s.viewW * 0.5f, cx, 1e-3f)
                assertEquals(s.viewH * 0.5f, cy, 1e-3f)

                // 2. Four ROI corners completely cover (0..viewW, 0..viewH) with no letterboxing.
                val (tlX, tlY) = tx.mapTexturePoint(roi.left * s.viewW, roi.top * s.viewH)
                val (brX, brY) = tx.mapTexturePoint(roi.right * s.viewW, roi.bottom * s.viewH)
                assertTrue("tlX=$tlX must be <= 0", tlX <= 1e-3f)
                assertTrue("tlY=$tlY must be <= 0", tlY <= 1e-3f)
                assertTrue("brX=$brX must be >= viewW=${s.viewW}", brX >= s.viewW - 1e-3f)
                assertTrue("brY=$brY must be >= viewH=${s.viewH}", brY >= s.viewH - 1e-3f)

                // 3. Zero aspect-ratio distortion: rendered ROI aspect equals physical ROI pixel aspect.
                val renderedAspect = (brX - tlX) / (brY - tlY)
                val expectedAspect = (roi.width * s.bufW) / (roi.height * s.bufH)
                assertEquals(expectedAspect, renderedAspect, 1e-3f)

                // 4. CropTransform matches TextureView Matrix pixel-for-pixel across normalized ROI points.
                for ((u, v) in probePoints) {
                    val texU = (roi.left + u * roi.width) * s.viewW
                    val texV = (roi.top + v * roi.height) * s.viewH
                    val (mx, my) = tx.mapTexturePoint(texU, texV)
                    assertEquals(mx, tx.crop.mapNormX(u), 1e-3f)
                    assertEquals(my, tx.crop.mapNormY(v), 1e-3f)
                    assertEquals(mx, tx.crop.mapFrameX(u * CAMERA_DETECT_W, CAMERA_DETECT_W.toFloat()), 1e-3f)
                    assertEquals(my, tx.crop.mapFrameY(v * CAMERA_DETECT_H, CAMERA_DETECT_H.toFloat()), 1e-3f)
                }
            }
        }
    }

    @Test
    fun readIviCameraMapReadsFallbackPathOffMainThread() = runTest {
        val dir = Files.createTempDirectory("ivi-cam-map").toFile()
        try {
            val missingPath = File(dir, "missing.txt").absolutePath
            val fallbackFile = File(dir, "ivi_camera_map.txt").apply {
                writeText("RN6752 view:1:2:3:0\n")
            }
            val found = readIviCameraMap(
                chipProvider = { "RN6752" },
                paths = arrayOf(missingPath, fallbackFile.absolutePath),
            )
            assertEquals("RN6752", found.chip)
            assertEquals(fallbackFile.absolutePath, found.source)
            assertArrayEquals(intArrayOf(1, 2, 3, 0), found.order)

            val fallbackDefault = readIviCameraMap(
                chipProvider = { "UNKNOWN" },
                paths = arrayOf(missingPath, fallbackFile.absolutePath),
            )
            assertEquals("default", fallbackDefault.source)
            assertArrayEquals(DEFAULT_QUAD_ORDER, fallbackDefault.order)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun iviCameraMapDiagnosticsLogsPortOrderWithoutOverridingZa002DefaultQuadOrder() = runTest {
        val dir = Files.createTempDirectory("ivi-cam-diag").toFile()
        try {
            val mapFile = File(dir, "ivi_camera_map.txt").apply {
                writeText("NVP6158C view:0:1:2:3 record:0:1:2:3\n")
            }
            val logsDir = File(dir, "logs").apply { mkdirs() }
            val appLog = AppLog(logsDir)

            // Ensure default user config (no custom override).
            val bridge = CameraPreviewBridge()
            bridge.updateUserConfig(
                feedMode = CameraFeedMode.QUAD_2X2,
                viewAngle = CameraViewAngle.FRONT,
                surroundEnabled = true,
                cameraMap = CameraMap.DEFAULT,
            )

            val diag = logIviCameraMapDiagnostics(
                appLog = appLog,
                bridge = bridge,
                chipProvider = { "NVP6158C" },
                paths = arrayOf(mapFile.absolutePath),
            )
            // Diagnostic parser still reports the file's port order for troubleshooting...
            assertArrayEquals(intArrayOf(0, 1, 2, 3), diag.order)
            // ...but CameraPreviewBridge MUST keep ZA002's verified [0, 3, 2, 1] untouched!
            assertEquals(listOf(0, 3, 2, 1), bridge.quadConfig.effectiveQuadOrder())
            assertEquals(NormalizedRoi.QUAD_TOP_LEFT, bridge.quadConfig.roiFor(SurroundSide.FRONT))
            assertEquals(NormalizedRoi.QUAD_BOTTOM_RIGHT, bridge.quadConfig.roiFor(SurroundSide.REAR))
            assertEquals(NormalizedRoi.QUAD_BOTTOM_LEFT, bridge.quadConfig.roiFor(SurroundSide.LEFT))
            assertEquals(NormalizedRoi.QUAD_TOP_RIGHT, bridge.quadConfig.roiFor(SurroundSide.RIGHT))

            val logged = logsDir.listFiles().orEmpty().joinToString("\n") { it.readText() }
            assertTrue("expected diagnostic hw_diag=0:1:2:3 in log: $logged", logged.contains("hw_diag=0:1:2:3"))
            assertTrue("expected applied=[F=TL R=BR L=BL Ri=TR] in log: $logged", logged.contains("applied=[F=TL R=BR L=BL Ri=TR]"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun defaultQuadRotationsNormalizeEncodeParseCycleAndUnrotateAll4Cleanly() {
        // VF3 ZA002 defaults after 2026-12-14 calibration: LEFT +90° CW, RIGHT +90° CW.
        assertArrayEquals(intArrayOf(270, 90, 270, 90), DEFAULT_QUAD_ROTATIONS)
        assertEquals(listOf(270, 90, 270, 90), DEFAULT_QUAD_ROTATIONS_LIST)

        val cfg = QuadCameraConfig(feedMode = CameraFeedMode.QUAD_2X2, viewAngle = CameraViewAngle.FRONT)
        assertEquals(270, cfg.frontRotationDeg())
        assertEquals(270, cfg.rotationFor(SurroundSide.FRONT))
        assertEquals(90, cfg.rotationFor(SurroundSide.REAR))
        assertEquals(270, cfg.rotationFor(SurroundSide.LEFT))
        assertEquals(90, cfg.rotationFor(SurroundSide.RIGHT))
        assertEquals(270, cfg.viewRotationDeg())
        assertEquals(0, cfg.copy(viewAngle = CameraViewAngle.ALL_4).viewRotationDeg())
        assertEquals(0, cfg.copy(feedMode = CameraFeedMode.SINGLE_FULL).viewRotationDeg())

        // Normalize & cycle 0 -> 90 -> 180 -> 270 -> 0.
        assertEquals(270, normalizeQuadRotation(-90))
        assertEquals(90, normalizeQuadRotation(450))
        assertEquals(90, cycleQuadRotation(0))
        assertEquals(180, cycleQuadRotation(90))
        assertEquals(270, cycleQuadRotation(180))
        assertEquals(0, cycleQuadRotation(270))

        // Remap, encode, decode round-trip & invalid rejection.
        val updated = CameraMap.DEFAULT.withSlot(CameraViewAngle.FRONT, 0, 0).rotations()
        assertEquals(listOf(0, 90, 270, 90), updated)
        assertEquals("0:90:270:90", encodeQuadRotations(updated))
        assertEquals(updated, parseQuadRotationsOrNull("0:90:270:90"))
        assertNull(parseQuadRotationsOrNull("0:45:180:0"))
        assertNull(parseQuadRotationsOrNull("0:90:180"))
        assertNull(parseQuadRotationsOrNull(null))

        // ALL_4 inverse projection: straightened AI box [0..0.2] × [0..0.3] maps back to exact source corner.
        val r0 = unrotateNormalizedRect(0f, 0f, 0.2f, 0.3f, 0)
        assertEquals(0f, r0.left, 1e-4f); assertEquals(0f, r0.top, 1e-4f)
        assertEquals(0.2f, r0.right, 1e-4f); assertEquals(0.3f, r0.bottom, 1e-4f)

        val r90 = unrotateNormalizedRect(0f, 0f, 0.2f, 0.3f, 90)
        // Rotated TL maps back to source Bottom-Left: su=[0..0.3], sv=[0.8..1.0].
        assertEquals(0f, r90.left, 1e-4f); assertEquals(0.8f, r90.top, 1e-4f)
        assertEquals(0.3f, r90.right, 1e-4f); assertEquals(1f, r90.bottom, 1e-4f)

        val r180 = unrotateNormalizedRect(0f, 0f, 0.2f, 0.3f, 180)
        // Rotated TL maps back to source Bottom-Right: su=[0.8..1.0], sv=[0.7..1.0].
        assertEquals(0.8f, r180.left, 1e-4f); assertEquals(0.7f, r180.top, 1e-4f)
        assertEquals(1f, r180.right, 1e-4f); assertEquals(1f, r180.bottom, 1e-4f)

        val r270 = unrotateNormalizedRect(0f, 0f, 0.2f, 0.3f, 270)
        // Rotated TL maps back to source Top-Right: su=[0.7..1.0], sv=[0..0.2].
        assertEquals(0.7f, r270.left, 1e-4f); assertEquals(0f, r270.top, 1e-4f)
        assertEquals(1f, r270.right, 1e-4f); assertEquals(0.2f, r270.bottom, 1e-4f)

        // subRoiInSource composes a rotated sub-box (e.g. FRONT far tile at 270 deg) inside QUAD_TOP_RIGHT.
        val farSub = NormalizedRoi(0.25f, 0.30f, 0.75f, 0.80f)
        val composed = subRoiInSource(NormalizedRoi.QUAD_TOP_RIGHT, farSub, rotationDeg = 270)
        assertEquals(0.60f, composed.left, 1e-4f)
        assertEquals(0.125f, composed.top, 1e-4f)
        assertEquals(0.85f, composed.right, 1e-4f)
        assertEquals(0.375f, composed.bottom, 1e-4f)
    }

    @Test
    fun quadrantCenterCropTransformMatchesCropTransformAcrossAllFourRotations() {
        val scenarios = listOf(
            QuadScenario(viewW = 464f, viewH = 354f, bufW = 2560f, bufH = 1440f),
            QuadScenario(viewW = 464f, viewH = 354f, bufW = 1280f, bufH = 720f),
            QuadScenario(viewW = 600f, viewH = 300f, bufW = 640f, bufH = 480f),
        )
        val rois = listOf(
            NormalizedRoi.QUAD_TOP_LEFT,
            NormalizedRoi.QUAD_TOP_RIGHT,
            NormalizedRoi.QUAD_BOTTOM_LEFT,
            NormalizedRoi.QUAD_BOTTOM_RIGHT,
        )
        val rotations = listOf(0, 90, 180, 270)

        for (s in scenarios) {
            for (roi in rois) {
                for (rot in rotations) {
                    val tx = quadrantCenterCropTransform(s.viewW, s.viewH, s.bufW, s.bufH, roi, rotationDeg = rot)

                    // 1. ROI center always maps to exact viewport center.
                    val (cx, cy) = tx.mapTexturePoint(roi.centerX * s.viewW, roi.centerY * s.viewH)
                    assertEquals(s.viewW * 0.5f, cx, 1e-3f)
                    assertEquals(s.viewH * 0.5f, cy, 1e-3f)

                    // 2. Which source corner (su, sv) maps to rotated (u, v) corners:
                    //    (0,0)=TL, (1,0)=TR, (0,1)=BL, (1,1)=BR.
                    val expectedCorners = when (rot) {
                        90 -> listOf(
                            Triple(0f, 1f, 0f to 0f), // src BL -> rot TL
                            Triple(0f, 0f, 1f to 0f), // src TL -> rot TR
                            Triple(1f, 1f, 0f to 1f), // src BR -> rot BL
                            Triple(1f, 0f, 1f to 1f), // src TR -> rot BR
                        )
                        180 -> listOf(
                            Triple(1f, 1f, 0f to 0f), // src BR -> rot TL
                            Triple(0f, 1f, 1f to 0f), // src BL -> rot TR
                            Triple(1f, 0f, 0f to 1f), // src TR -> rot BL
                            Triple(0f, 0f, 1f to 1f), // src TL -> rot BR
                        )
                        270 -> listOf(
                            Triple(1f, 0f, 0f to 0f), // src TR -> rot TL
                            Triple(1f, 1f, 1f to 0f), // src BR -> rot TR
                            Triple(0f, 0f, 0f to 1f), // src TL -> rot BL
                            Triple(0f, 1f, 1f to 1f), // src BL -> rot BR
                        )
                        else -> listOf(
                            Triple(0f, 0f, 0f to 0f),
                            Triple(1f, 0f, 1f to 0f),
                            Triple(0f, 1f, 0f to 1f),
                            Triple(1f, 1f, 1f to 1f),
                        )
                    }
                    for ((su, sv, rotUv) in expectedCorners) {
                        val (u, v) = rotUv
                        val texX = (roi.left + su * roi.width) * s.viewW
                        val texY = (roi.top + sv * roi.height) * s.viewH
                        val (mx, my) = tx.mapTexturePoint(texX, texY)
                        assertEquals("rot=$rot corner ($su,$sv)->($u,$v) X", tx.crop.mapNormX(u), mx, 1e-3f)
                        assertEquals("rot=$rot corner ($su,$sv)->($u,$v) Y", tx.crop.mapNormY(v), my, 1e-3f)
                    }

                    // 3. Full viewport coverage without letterboxing and exact rotated physical aspect ratio.
                    assertTrue(tx.crop.mapNormX(0f) <= 1e-3f)
                    assertTrue(tx.crop.mapNormY(0f) <= 1e-3f)
                    assertTrue(tx.crop.mapNormX(1f) >= s.viewW - 1e-3f)
                    assertTrue(tx.crop.mapNormY(1f) >= s.viewH - 1e-3f)
                    val quadW = roi.width * s.bufW
                    val quadH = roi.height * s.bufH
                    val expectedAspect = if (rot % 180 != 0) quadH / quadW else quadW / quadH
                    assertEquals(expectedAspect, tx.crop.scaleX / tx.crop.scaleY, 1e-3f)
                }
            }
        }
    }

    @Test
    fun carCenteredTwoPieceLayoutExceedsMinimumTouchTargetsAndCentersVf3Car() {
        // ZA002 CarStatusPane AR viewport above bottom dock: ~464 × 300 dp.
        val w = 464f
        val h = 300f
        val layout = quadTwoPieceLayout(width = w, height = h)
        for (region in layout.regionsInPaintOrder) {
            val r = region.bounds
            assertTrue("left >= 0: $r", r.left >= -1e-3f)
            assertTrue("top >= 0: $r", r.top >= -1e-3f)
            assertTrue("right <= w: $r", r.right <= w + 1e-3f)
            assertTrue("bottom <= h: $r", r.bottom <= h + 1e-3f)
            assertTrue("width >= 48 dp: $r", r.width >= 48f)
            assertTrue("height >= 48 dp: $r", r.height >= 48f)
        }
        assertEquals(w * 0.5f, layout.centerCar.centerX, 1e-2f)
        assertEquals(h * 0.5f, layout.centerCar.centerY, 1e-2f)
        assertTrue(layout.centerCar.width >= 48f)
        assertTrue(layout.centerCar.height >= 48f)
    }

    @Test
    fun shouldExtractCarCenteredQuadPreviewRunsInParkAndDriveAndStopsWhenOffOrReversing() {
        // Active in QUAD_2X2 + ALL_4 + AR even while parked (gear P) or driving (D / N / null).
        for (gear in listOf("P", "D", "N", null)) {
            assertTrue(
                "must extract in ALL_4 + AR for gear=$gear",
                shouldExtractCarCenteredQuadPreview(
                    feedMode = CameraFeedMode.QUAD_2X2,
                    viewAngle = CameraViewAngle.ALL_4,
                    arModeActive = true,
                    gear = gear,
                    screenOff = false,
                ),
            )
        }

        // Disabled in SINGLE_FULL.
        assertFalse(
            shouldExtractCarCenteredQuadPreview(
                feedMode = CameraFeedMode.SINGLE_FULL,
                viewAngle = CameraViewAngle.ALL_4,
                arModeActive = true,
                gear = "D",
                screenOff = false,
            ),
        )

        // Disabled on every single-camera angle.
        for (angle in listOf(CameraViewAngle.FRONT, CameraViewAngle.REAR, CameraViewAngle.LEFT, CameraViewAngle.RIGHT)) {
            assertFalse(
                "must not extract 4-cam preview when viewing $angle",
                shouldExtractCarCenteredQuadPreview(
                    feedMode = CameraFeedMode.QUAD_2X2,
                    viewAngle = angle,
                    arModeActive = true,
                    gear = "D",
                    screenOff = false,
                ),
            )
        }

        // Disabled when Simulation tab is shown / ADAS AR is not active.
        assertFalse(
            shouldExtractCarCenteredQuadPreview(
                feedMode = CameraFeedMode.QUAD_2X2,
                viewAngle = CameraViewAngle.ALL_4,
                arModeActive = false,
                gear = "D",
                screenOff = false,
            ),
        )

        // Disabled when screen is off or vehicle is in reverse gear R.
        assertFalse(
            shouldExtractCarCenteredQuadPreview(
                feedMode = CameraFeedMode.QUAD_2X2,
                viewAngle = CameraViewAngle.ALL_4,
                arModeActive = true,
                gear = "D",
                screenOff = true,
            ),
        )
        assertFalse(
            shouldExtractCarCenteredQuadPreview(
                feedMode = CameraFeedMode.QUAD_2X2,
                viewAngle = CameraViewAngle.ALL_4,
                arModeActive = true,
                gear = "R",
                screenOff = false,
            ),
        )
        // When Full-Screen 360 is open (e.g. auto-360 on reverse gear R), mini-quad MUST keep extracting.
        assertTrue(
            shouldExtractCarCenteredQuadPreview(
                feedMode = CameraFeedMode.QUAD_2X2,
                viewAngle = CameraViewAngle.REAR,
                arModeActive = false,
                gear = "R",
                screenOff = false,
                fullScreen360Open = true,
            ),
        )
    }

    private data class QuadScenario(
        val viewW: Float,
        val viewH: Float,
        val bufW: Float,
        val bufH: Float,
    )
}
