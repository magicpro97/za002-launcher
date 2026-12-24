package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMapping
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.NormalizedRoi

class Camera2YuvTest {

    @Test
    fun selectsRoadCameraOverCabinFrontCamera() {
        assertNull(selectAdasCameraId(emptyList()))
        assertEquals(
            "0",
            selectAdasCameraId(
                listOf(
                    CameraCandidate("1", FACING_FRONT),
                    CameraCandidate("0", FACING_BACK),
                    CameraCandidate("2", FACING_EXTERNAL),
                ),
            ),
        )
        assertEquals(
            "2",
            selectAdasCameraId(
                listOf(
                    CameraCandidate("1", FACING_FRONT),
                    CameraCandidate("2", FACING_EXTERNAL),
                ),
            ),
        )
        assertEquals("1", selectAdasCameraId(listOf(CameraCandidate("1", FACING_FRONT))))
    }

    @Test
    fun picksSmallestCaptureSizeAtLeast320x180() {
        val sizes = listOf(160 to 120, 1280 to 720, 640 to 360, 640 to 480, 320 to 240)
        assertEquals(320 to 240, pickCameraCaptureSize(sizes))
        assertEquals(640 to 360, pickCameraCaptureSize(listOf(1280 to 720, 640 to 360, 160 to 120)))
        assertEquals(160 to 120, pickCameraCaptureSize(listOf(80 to 60, 160 to 120)))
        assertNull(pickCameraCaptureSize(emptyList()))
    }

    @Test
    fun picksSmartQuadCaptureSizeAvoiding2560x1440WhenSmallerAdequateSizeExists() {
        val sizesWith640 = listOf(320 to 240, 640 to 360, 1280 to 720, 2560 to 1440)
        assertEquals(640 to 360, pickCameraCaptureSizeForMode(sizesWith640, CameraFeedMode.QUAD_2X2))
        assertEquals(320 to 240, pickCameraCaptureSizeForMode(sizesWith640, CameraFeedMode.SINGLE_FULL))

        val sizesWith1280 = listOf(320 to 240, 1280 to 720, 2560 to 1440)
        assertEquals(1280 to 720, pickCameraCaptureSizeForMode(sizesWith1280, CameraFeedMode.QUAD_2X2))

        val sizesOnly2560 = listOf(320 to 240, 2560 to 1440)
        assertEquals(2560 to 1440, pickCameraCaptureSizeForMode(sizesOnly2560, CameraFeedMode.QUAD_2X2))
    }

    @Test
    fun cropsSyntheticFourColorQuadYuvFrameIntoExactSingleQuadrantColors() {
        // 8x8 YUV_420_888 quad mosaic (each quadrant is 4x4 luma / 2x2 chroma):
        //   TOP_LEFT     = Red   (Y=76,  U=85,  V=255)
        //   TOP_RIGHT    = Green (Y=150, U=44,  V=21)
        //   BOTTOM_LEFT  = Blue  (Y=29,  U=255, V=107)
        //   BOTTOM_RIGHT = White (Y=255, U=128, V=128)
        val srcW = 8
        val srcH = 8
        val yArr = ByteArray(srcW * srcH)
        val uArr = ByteArray((srcW / 2) * (srcH / 2))
        val vArr = ByteArray((srcW / 2) * (srcH / 2))

        fun fillQuad(col: Int, row: Int, yVal: Int, uVal: Int, vVal: Int) {
            val x0 = col * (srcW / 2)
            val y0 = row * (srcH / 2)
            for (py in y0 until y0 + srcH / 2) {
                for (px in x0 until x0 + srcW / 2) {
                    yArr[py * srcW + px] = yVal.toByte()
                }
            }
            for (cy in (y0 / 2) until (y0 + srcH / 2) / 2) {
                for (cx in (x0 / 2) until (x0 + srcW / 2) / 2) {
                    val idx = cy * (srcW / 2) + cx
                    uArr[idx] = uVal.toByte()
                    vArr[idx] = vVal.toByte()
                }
            }
        }

        fillQuad(0, 0, yVal = 76, uVal = 85, vVal = 255)    // TOP_LEFT: Red
        fillQuad(1, 0, yVal = 150, uVal = 44, vVal = 21)    // TOP_RIGHT: Green
        fillQuad(0, 1, yVal = 29, uVal = 255, vVal = 107)   // BOTTOM_LEFT: Blue
        fillQuad(1, 1, yVal = 255, uVal = 128, vVal = 128)  // BOTTOM_RIGHT: White

        val yBuf = ByteBuffer.wrap(yArr)
        val uBuf = ByteBuffer.wrap(uArr)
        val vBuf = ByteBuffer.wrap(vArr)

        val dstW = 4
        val dstH = 4
        val argb = IntArray(dstW * dstH)
        val luma = IntArray(dstW * dstH)

        fun cropQuad(roi: NormalizedRoi) {
            yuv420ToRgbAndLuma(
                yBuf = yBuf, uBuf = uBuf, vBuf = vBuf,
                yRowStride = srcW, yPixelStride = 1,
                uvRowStride = srcW / 2, uvPixelStride = 1,
                srcW = srcW, srcH = srcH,
                dstW = dstW, dstH = dstH,
                outArgb = argb, outLuma = luma,
                roiLeft = roi.left, roiTop = roi.top,
                roiRight = roi.right, roiBottom = roi.bottom,
            )
        }

        // TOP_LEFT -> pure Red
        cropQuad(NormalizedRoi.QUAD_TOP_LEFT)
        for (i in argb.indices) {
            val r = (argb[i] ushr 16) and 0xFF
            val g = (argb[i] ushr 8) and 0xFF
            val b = argb[i] and 0xFF
            assertEquals(76, luma[i])
            assertTrue("Expected RED in TOP_LEFT, got ($r,$g,$b)", r >= 240 && g <= 15 && b <= 15)
        }

        // TOP_RIGHT -> pure Green
        cropQuad(NormalizedRoi.QUAD_TOP_RIGHT)
        for (i in argb.indices) {
            val r = (argb[i] ushr 16) and 0xFF
            val g = (argb[i] ushr 8) and 0xFF
            val b = argb[i] and 0xFF
            assertEquals(150, luma[i])
            assertTrue("Expected GREEN in TOP_RIGHT, got ($r,$g,$b)", r <= 15 && g >= 240 && b <= 15)
        }

        // BOTTOM_LEFT -> pure Blue
        cropQuad(NormalizedRoi.QUAD_BOTTOM_LEFT)
        for (i in argb.indices) {
            val r = (argb[i] ushr 16) and 0xFF
            val g = (argb[i] ushr 8) and 0xFF
            val b = argb[i] and 0xFF
            assertEquals(29, luma[i])
            assertTrue("Expected BLUE in BOTTOM_LEFT, got ($r,$g,$b)", r <= 15 && g <= 15 && b >= 240)
        }

        // BOTTOM_RIGHT -> pure White
        cropQuad(NormalizedRoi.QUAD_BOTTOM_RIGHT)
        for (i in argb.indices) {
            val r = (argb[i] ushr 16) and 0xFF
            val g = (argb[i] ushr 8) and 0xFF
            val b = argb[i] and 0xFF
            assertEquals(255, luma[i])
            assertTrue("Expected WHITE in BOTTOM_RIGHT, got ($r,$g,$b)", r == 255 && g == 255 && b == 255)
        }
    }

    @Test
    fun convertsNeutralYuvToGreyscaleRgbAndPreservesLuma() {
        val srcW = 4
        val srcH = 4
        val y = ByteBuffer.wrap(ByteArray(srcW * srcH) { 120.toByte() })
        val u = ByteBuffer.wrap(ByteArray((srcW / 2) * (srcH / 2)) { 128.toByte() })
        val v = ByteBuffer.wrap(ByteArray((srcW / 2) * (srcH / 2)) { 128.toByte() })
        val argb = IntArray(4)
        val luma = IntArray(4)

        yuv420ToRgbAndLuma(
            yBuf = y, uBuf = u, vBuf = v,
            yRowStride = srcW, yPixelStride = 1,
            uvRowStride = srcW / 2, uvPixelStride = 1,
            srcW = srcW, srcH = srcH,
            dstW = 2, dstH = 2,
            outArgb = argb, outLuma = luma,
        )

        for (i in 0 until 4) {
            assertEquals(120, luma[i])
            val r = (argb[i] ushr 16) and 0xFF
            val g = (argb[i] ushr 8) and 0xFF
            val b = argb[i] and 0xFF
            assertTrue("Expected neutral gray ~120, got $r,$g,$b", r == 120 && g == 120 && b == 120)
        }
    }

    @Test
    fun centerCropTransformMapsCentreAndFillsViewportWithoutLetterboxing() {
        // 320x180 (16:9) into 480x380 (1.26:1): scales by height (380/180 = 2.111), crops sides evenly.
        val tx = centerCropTransform(320f, 180f, 480f, 380f)
        assertEquals(380f / 180f, tx.scale, 0.001f)
        assertEquals(240f, tx.mapX(160f), 0.01f)
        assertEquals(190f, tx.mapY(90f), 0.01f)
        assertEquals(0f, tx.mapY(0f), 0.01f)
        assertEquals(380f, tx.mapY(180f), 0.01f)
        assertTrue(tx.mapX(0f) < 0f && tx.mapX(320f) > 480f)
    }

    @Test
    fun reverseGearGuardNeverMisclassifiesNullUnknownOrDriveGears() {
        assertTrue(isReverseGear("R"))
        assertTrue(isReverseGear("r"))
        assertTrue(isReverseGear(" R "))
        assertFalse(isReverseGear(null))
        assertFalse(isReverseGear(""))
        assertFalse(isReverseGear("?"))
        assertFalse(isReverseGear("-1"))
        assertFalse(isReverseGear("P"))
        assertFalse(isReverseGear("N"))
        assertFalse(isReverseGear("D"))
        assertFalse(isReverseGear("S"))
    }

    @Test
    fun cameraErrorClassificationYieldsOnlyOnInUseAndReportsErrorOtherwise() {
        // CameraDevice.StateCallback error codes
        assertEquals(AdasSource.CAMERA_YIELDED, classifyCameraDeviceError(CAMERA_DEV_ERROR_IN_USE).first)
        assertEquals(AdasSource.CAMERA_YIELDED, classifyCameraDeviceError(CAMERA_DEV_ERROR_MAX_CAMERAS_IN_USE).first)
        assertEquals(AdasSource.CAMERA_ERROR, classifyCameraDeviceError(CAMERA_DEV_ERROR_DISABLED).first)
        assertEquals(AdasSource.CAMERA_ERROR, classifyCameraDeviceError(CAMERA_DEV_ERROR_DEVICE).first)
        assertEquals(AdasSource.CAMERA_ERROR, classifyCameraDeviceError(CAMERA_DEV_ERROR_SERVICE).first)
        assertEquals(AdasSource.CAMERA_ERROR, classifyCameraDeviceError(99).first)

        // CameraAccessException reason codes
        assertEquals(AdasSource.CAMERA_YIELDED, classifyCameraAccessError(CAMERA_ACCESS_IN_USE).first)
        assertEquals(AdasSource.CAMERA_YIELDED, classifyCameraAccessError(CAMERA_ACCESS_MAX_IN_USE).first)
        assertEquals(AdasSource.CAMERA_ERROR, classifyCameraAccessError(CAMERA_ACCESS_DISABLED).first)
        assertEquals(AdasSource.CAMERA_ERROR, classifyCameraAccessError(CAMERA_ACCESS_DISCONNECTED).first)
        assertEquals(AdasSource.CAMERA_ERROR, classifyCameraAccessError(CAMERA_ACCESS_ERROR).first)
    }

    @Test
    fun negotiationPlanStepsDownHalSizesAndFallsBackFromDualToSingleSurface() {
        val halSizes = listOf(320 to 240, 640 to 480, 1280 to 720, 2560 to 1440)
        val plan = buildCameraNegotiationPlan(halSizes, CameraFeedMode.QUAD_2X2, hasPreviewSurface = true)

        // First half: dual-surface starting from preferred (>= 640x360: 640x480), stepping down to 320x240,
        // then trying larger native mosaic sizes (1280x720, 2560x1440).
        // Second half: identical size order in single-surface (ImageReader-only) fallback mode.
        assertEquals(8, plan.size)
        assertEquals(CameraSessionAttempt(640, 480, dualSurface = true), plan[0])
        assertEquals(CameraSessionAttempt(320, 240, dualSurface = true), plan[1])
        assertEquals(CameraSessionAttempt(1280, 720, dualSurface = true), plan[2])
        assertEquals(CameraSessionAttempt(2560, 1440, dualSurface = true), plan[3])
        assertEquals(CameraSessionAttempt(640, 480, dualSurface = false), plan[4])
        assertEquals(CameraSessionAttempt(320, 240, dualSurface = false), plan[5])
        assertEquals(CameraSessionAttempt(1280, 720, dualSurface = false), plan[6])
        assertEquals(CameraSessionAttempt(2560, 1440, dualSurface = false), plan[7])

        // Without preview surface, goes directly to single-surface attempts.
        val headlessPlan = buildCameraNegotiationPlan(halSizes, CameraFeedMode.QUAD_2X2, hasPreviewSurface = false)
        assertEquals(4, headlessPlan.size)
        assertTrue(headlessPlan.all { !it.dualSurface })

        // Empty HAL list still provides safe fallback attempts (640x360 then 320x180).
        val emptyPlan = buildCameraNegotiationPlan(emptyList(), CameraFeedMode.QUAD_2X2, hasPreviewSurface = true)
        assertEquals(
            listOf(
                CameraSessionAttempt(640, 360, true),
                CameraSessionAttempt(320, 180, true),
                CameraSessionAttempt(640, 360, false),
                CameraSessionAttempt(320, 180, false),
            ),
            emptyPlan,
        )
    }

    @Test
    fun yuv420ToRgbAndLumaRotatesAllFourOrientationsAccuratelyInSinglePass() {
        // Synthetic 16x12 YUV_420_888 mosaic where the TOP_RIGHT quadrant (x=8..15, y=0..5)
        // is divided into 4 distinct colored sub-quadrants (each 4x3 luma / 2x2-aligned chroma):
        //   sub-TL = Red   (Y=76,  U=85,  V=255)
        //   sub-TR = Green (Y=150, U=44,  V=21)
        //   sub-BL = Blue  (Y=29,  U=255, V=107)
        //   sub-BR = White (Y=255, U=128, V=128)
        val srcW = 16
        val srcH = 16
        val yArr = ByteArray(srcW * srcH)
        val uArr = ByteArray((srcW / 2) * (srcH / 2)) { 128.toByte() }
        val vArr = ByteArray((srcW / 2) * (srcH / 2)) { 128.toByte() }

        fun fillRect(x0: Int, y0: Int, w: Int, h: Int, yVal: Int, uVal: Int, vVal: Int) {
            for (py in y0 until y0 + h) {
                for (px in x0 until x0 + w) {
                    yArr[py * srcW + px] = yVal.toByte()
                }
            }
            for (cy in (y0 / 2) until (y0 + h) / 2) {
                for (cx in (x0 / 2) until (x0 + w) / 2) {
                    val idx = cy * (srcW / 2) + cx
                    uArr[idx] = uVal.toByte()
                    vArr[idx] = vVal.toByte()
                }
            }
        }

        // Populate TOP_RIGHT ROI (x=8..15, y=0..7) with 4 distinct 4x4 colored corners:
        fillRect(8, 0, 4, 4, yVal = 76, uVal = 85, vVal = 255)    // src TL = Red
        fillRect(12, 0, 4, 4, yVal = 150, uVal = 44, vVal = 21)   // src TR = Green
        fillRect(8, 4, 4, 4, yVal = 29, uVal = 255, vVal = 107)   // src BL = Blue
        fillRect(12, 4, 4, 4, yVal = 255, uVal = 128, vVal = 128) // src BR = White

        val yBuf = ByteBuffer.wrap(yArr)
        val uBuf = ByteBuffer.wrap(uArr)
        val vBuf = ByteBuffer.wrap(vArr)

        // Use non-square destination (dstW=8, dstH=4) to catch any swapped width/height axis bugs.
        val dstW = 8
        val dstH = 4
        val argb = IntArray(dstW * dstH)
        val luma = IntArray(dstW * dstH)

        fun assertColor(pixelIdx: Int, expectedName: String, expectedLuma: Int) {
            assertEquals("luma mismatch for $expectedName", expectedLuma, luma[pixelIdx])
            val r = (argb[pixelIdx] ushr 16) and 0xFF
            val g = (argb[pixelIdx] ushr 8) and 0xFF
            val b = argb[pixelIdx] and 0xFF
            when (expectedName) {
                "RED" -> assertTrue("Expected RED, got ($r,$g,$b)", r >= 240 && g <= 15 && b <= 15)
                "GREEN" -> assertTrue("Expected GREEN, got ($r,$g,$b)", r <= 15 && g >= 240 && b <= 15)
                "BLUE" -> assertTrue("Expected BLUE, got ($r,$g,$b)", r <= 15 && g <= 15 && b >= 240)
                "WHITE" -> assertTrue("Expected WHITE, got ($r,$g,$b)", r == 255 && g == 255 && b == 255)
            }
        }

        fun runRot(rot: Int) {
            yuv420ToRgbAndLuma(
                yBuf = yBuf, uBuf = uBuf, vBuf = vBuf,
                yRowStride = srcW, yPixelStride = 1,
                uvRowStride = srcW / 2, uvPixelStride = 1,
                srcW = srcW, srcH = srcH,
                dstW = dstW, dstH = dstH,
                outArgb = argb, outLuma = luma,
                roiLeft = 0.5f, roiTop = 0f, roiRight = 1f, roiBottom = 0.5f,
                rotationDeg = rot,
            )
        }

        val tlIdx = 0
        val trIdx = dstW - 1
        val blIdx = (dstH - 1) * dstW
        val brIdx = (dstH - 1) * dstW + (dstW - 1)

        // 0°: TL=RED, TR=GREEN, BL=BLUE, BR=WHITE
        runRot(0)
        assertColor(tlIdx, "RED", 76)
        assertColor(trIdx, "GREEN", 150)
        assertColor(blIdx, "BLUE", 29)
        assertColor(brIdx, "WHITE", 255)

        // 90° CW: TL=BLUE (src BL), TR=RED (src TL), BL=WHITE (src BR), BR=GREEN (src TR)
        runRot(90)
        assertColor(tlIdx, "BLUE", 29)
        assertColor(trIdx, "RED", 76)
        assertColor(blIdx, "WHITE", 255)
        assertColor(brIdx, "GREEN", 150)

        // 180°: TL=WHITE (src BR), TR=BLUE (src BL), BL=GREEN (src TR), BR=RED (src TL)
        runRot(180)
        assertColor(tlIdx, "WHITE", 255)
        assertColor(trIdx, "BLUE", 29)
        assertColor(blIdx, "GREEN", 150)
        assertColor(brIdx, "RED", 76)

        // 270° CW (90° CCW): TL=GREEN (src TR), TR=WHITE (src BR), BL=RED (src TL), BR=BLUE (src BL)
        runRot(270)
        assertColor(tlIdx, "GREEN", 150)
        assertColor(trIdx, "WHITE", 255)
        assertColor(blIdx, "RED", 76)
        assertColor(brIdx, "BLUE", 29)
    }

    // --- Display-pixel–aware size selection (Task B) ---

    @Test
    fun displayBasedSizePicksCapCappedValueForQuad() {
        val sizes = listOf(640 to 360, 1280 to 720, 1920 to 1080)
        // 1600×720 display: 2-piece front strip = 1600×(0.36×720)=1600×259 → need 3200×518 → capped at 1280×720
        val (chosen, tileW, tileH) = pickCameraCaptureSizeForDisplayMode(sizes, CameraFeedMode.QUAD_2X2, 1600, 720)
        assertEquals(1280 to 720, chosen)
        assertTrue("tileW should be ~1600 (full display width)", tileW >= 1500)
        assertTrue("tileH should be ~259 (2-piece front height)", tileH in 240..280)
    }

    @Test
    fun quadPreviewTargetMaxDimSelects384Or512AndNeverUpscalesLowResHal() {
        // 1280×720 -> 640×360 native quadrant
        assertEquals(384, quadPreviewTargetMaxDim(1280, 720, fullScreen360Open = false))
        assertEquals(384, quadPreviewTargetMaxDim(1280, 720, fullScreen360Open = true, fullScreen360Angle = CameraViewAngle.REAR))
        assertEquals(512, quadPreviewTargetMaxDim(1280, 720, fullScreen360Open = true, fullScreen360Angle = CameraViewAngle.ALL_4))
        // Low-res 640×360 HAL -> 320×180 native quadrant -> capped at 320 (never upscales!)
        assertEquals(320, quadPreviewTargetMaxDim(640, 360, fullScreen360Open = true, fullScreen360Angle = CameraViewAngle.ALL_4))
        assertEquals(320, quadPreviewTargetMaxDim(640, 360, fullScreen360Open = false))

        // computePreviewBufferSize also clamps scale <= 1.0f directly.
        val lowHal = computePreviewBufferSize(640, 360, CameraMapping(NormalizedRoi.QUAD_TOP_LEFT, 0), 512)
        assertEquals(320 to 180, lowHal)
        val lowHalPortrait = computePreviewBufferSize(640, 360, CameraMapping(NormalizedRoi.QUAD_TOP_LEFT, 270), 512)
        assertEquals(180 to 320, lowHalPortrait)
    }

    @Test
    fun focusedCropTransformShiftsTurnSignalCropTowardRearWithoutBlackGaps() {
        // 360×202 upright landscape side cam rendered into 464×604 portrait turn-signal pane.
        val center = centerCropTransform(360f, 202f, 464f, 604f)
        val (leftU, leftV) = defaultQuadSourceFocus(CameraViewAngle.LEFT, 360f, 202f)
        val leftTx = focusedCropTransform(360f, 202f, 464f, 604f, leftU, leftV)
        val (rightU, rightV) = defaultQuadSourceFocus(CameraViewAngle.RIGHT, 360f, 202f)
        val rightTx = focusedCropTransform(360f, 202f, 464f, 604f, rightU, rightV)

        // LEFT rear is at u=0 -> offsetX shifts right (less negative) exposing more left/rear pixels.
        assertTrue("LEFT offsetX ${leftTx.offsetX} > center ${center.offsetX}", leftTx.offsetX > center.offsetX + 40f)
        // RIGHT rear is at u=1 -> offsetX shifts left (more negative) exposing more right/rear pixels.
        assertTrue("RIGHT offsetX ${rightTx.offsetX} < center ${center.offsetX}", rightTx.offsetX < center.offsetX - 40f)
        // Neither leaves black borders on either edge.
        for (tx in listOf(leftTx, rightTx)) {
            assertTrue(tx.mapX(0f) <= 1e-3f)
            assertTrue(tx.mapX(360f) >= 464f - 1e-3f)
            assertEquals(0f, tx.mapY(0f), 1e-3f)
            assertEquals(604f, tx.mapY(202f), 1e-3f)
        }
    }

    @Test
    fun displayBasedSizePicksDisplaySizeForSingleFull() {
        val sizes = listOf(640 to 360, 1280 to 720, 1920 to 1080)
        val (chosen, tileW, tileH) = pickCameraCaptureSizeForDisplayMode(sizes, CameraFeedMode.SINGLE_FULL, 1600, 720)
        // For SINGLE_FULL, min = displayW×displayH capped at 1920×1080: min=1600×720 → picks 1920×1080 (smallest ≥1600×720)
        assertEquals(1920 to 1080, chosen)
        assertEquals(1600, tileW)
        assertEquals(720, tileH)
    }

    @Test
    fun displayBasedSizeFallsBackToLargestWhenHalHasNoSufficientSize() {
        // HAL only has 640×360: smaller than the needed 1280×720 for QUAD on 1600×720 display.
        val sizes = listOf(640 to 360)
        val (chosen, _, _) = pickCameraCaptureSizeForDisplayMode(sizes, CameraFeedMode.QUAD_2X2, 1600, 720)
        // Should still return 640×360 (largest available) rather than null
        assertEquals(640 to 360, chosen)
    }

    @Test
    fun displayBasedSizeFallsBackToAdasThresholdWhenDisplayIsZero() {
        val sizes = listOf(320 to 180, 640 to 360, 1280 to 720)
        val (chosen, _, _) = pickCameraCaptureSizeForDisplayMode(sizes, CameraFeedMode.QUAD_2X2, 0, 0)
        // Falls back to legacy ADAS: QUAD_2X2 needs ≥640×360
        assertEquals(640 to 360, chosen)
    }

    @Test
    fun displayBasedSizeQuadVsSingleDifferAtSameHalList() {
        val sizes = listOf(640 to 360, 1280 to 720, 1920 to 1080)
        val (quad, _, _) = pickCameraCaptureSizeForDisplayMode(sizes, CameraFeedMode.QUAD_2X2, 1600, 720)
        val (single, _, _) = pickCameraCaptureSizeForDisplayMode(sizes, CameraFeedMode.SINGLE_FULL, 1600, 720)
        // Single needs ≥1600×720 → 1920×1080; Quad capped at 1280×720 → 1280×720
        assertEquals(1280 to 720, quad)
        assertEquals(1920 to 1080, single)
    }
}
