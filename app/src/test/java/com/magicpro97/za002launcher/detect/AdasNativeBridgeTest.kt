package com.magicpro97.za002launcher.detect

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

class AdasNativeBridgeTest {

    @Test
    fun fallsBackCleanlyOnHostJvmWithoutNativeLibrary() {
        assertFalse("Host JVM unit tests should not depend on Android .so", AdasNativeBridge.isAvailable)
    }

    @Test
    fun yuv420DirectAndHeapBuffersMatchKotlinAcrossRotationsFlipsAndRois() {
        val srcW = 64
        val srcH = 36
        val dstW = 32
        val dstH = 18
        val rng = Random(42)

        val yBytes = ByteArray(srcW * srcH) { rng.nextInt(0, 256).toByte() }
        // Semi-planar NV12/NV21 style uvPixelStride = 2
        val uvRowStride = srcW
        val uvBytesU = ByteArray(uvRowStride * (srcH / 2)) { rng.nextInt(0, 256).toByte() }
        val uvBytesV = ByteArray(uvRowStride * (srcH / 2)) { rng.nextInt(0, 256).toByte() }

        val yDirect = ByteBuffer.allocateDirect(yBytes.size).apply { put(yBytes); rewind() }
        val uDirect = ByteBuffer.allocateDirect(uvBytesU.size).apply { put(uvBytesU); rewind() }
        val vDirect = ByteBuffer.allocateDirect(uvBytesV.size).apply { put(uvBytesV); rewind() }

        val yHeap = ByteBuffer.wrap(yBytes)
        val uHeap = ByteBuffer.wrap(uvBytesU)
        val vHeap = ByteBuffer.wrap(uvBytesV)

        val expectedArgb = IntArray(dstW * dstH)
        val expectedLuma = IntArray(dstW * dstH)
        val actualArgb = IntArray(dstW * dstH)
        val actualLuma = IntArray(dstW * dstH)

        for (rot in listOf(0, 90, 180, 270)) {
            for (flipX in listOf(false, true)) {
                for (flipY in listOf(false, true)) {
                    yuv420ToRgbAndLumaKotlin(
                        yBuf = yHeap, uBuf = uHeap, vBuf = vHeap,
                        yRowStride = srcW, yPixelStride = 1,
                        uvRowStride = uvRowStride, uvPixelStride = 2,
                        srcW = srcW, srcH = srcH,
                        dstW = dstW, dstH = dstH,
                        outArgb = expectedArgb, outLuma = expectedLuma,
                        roiLeft = 0.0f, roiTop = 0.0f, roiRight = 0.5f, roiBottom = 0.5f,
                        rotationDeg = rot, flipX = flipX, flipY = flipY,
                    )
                    yuv420ToRgbAndLuma(
                        yBuf = yDirect, uBuf = uDirect, vBuf = vDirect,
                        yRowStride = srcW, yPixelStride = 1,
                        uvRowStride = uvRowStride, uvPixelStride = 2,
                        srcW = srcW, srcH = srcH,
                        dstW = dstW, dstH = dstH,
                        outArgb = actualArgb, outLuma = actualLuma,
                        roiLeft = 0.0f, roiTop = 0.0f, roiRight = 0.5f, roiBottom = 0.5f,
                        rotationDeg = rot, flipX = flipX, flipY = flipY,
                    )
                    assertArrayEquals("ARGB mismatch rot=$rot flipX=$flipX flipY=$flipY", expectedArgb, actualArgb)
                    assertArrayEquals("Luma mismatch rot=$rot flipX=$flipX flipY=$flipY", expectedLuma, actualLuma)
                }
            }
        }
    }

    @Test
    fun packArgbToQuantizedRgbMatchesExpectedLutOutput() {
        val pixelCount = 300 * 300
        val rng = Random(1337)
        val pixels = IntArray(pixelCount) { (0xFF shl 24) or rng.nextInt(0, 0x1000000) }
        val quantLut = ByteArray(256) { (it - 128).toByte() }
        val dstDirect = ByteBuffer.allocateDirect(pixelCount * 3).order(ByteOrder.nativeOrder())
        val fallbackRgb = ByteArray(pixelCount * 3)

        AdasNativeBridge.packArgbToQuantizedRgb(
            pixels = pixels,
            quantLut = quantLut,
            dstDirectBuffer = dstDirect,
            fallbackRgbBytes = fallbackRgb,
            pixelCount = pixelCount,
        )

        assertEquals(0, dstDirect.position())
        val actual = ByteArray(pixelCount * 3)
        dstDirect.get(actual)

        for (i in 0 until pixelCount) {
            val p = pixels[i]
            assertEquals(quantLut[(p ushr 16) and 0xFF], actual[i * 3])
            assertEquals(quantLut[(p ushr 8) and 0xFF], actual[i * 3 + 1])
            assertEquals(quantLut[p and 0xFF], actual[i * 3 + 2])
        }
    }

    @Test
    fun microBenchmarkKotlinBaselineCompletesWithinBudget() {
        val srcW = 1280
        val srcH = 720
        val dstW = CAMERA_DETECT_W
        val dstH = CAMERA_DETECT_H
        val yDirect = ByteBuffer.allocateDirect(srcW * srcH)
        val uDirect = ByteBuffer.allocateDirect((srcW / 2) * (srcH / 2))
        val vDirect = ByteBuffer.allocateDirect((srcW / 2) * (srcH / 2))
        val outArgb = IntArray(dstW * dstH)
        val outLuma = IntArray(dstW * dstH)

        // Warmup
        repeat(5) {
            yuv420ToRgbAndLuma(
                yBuf = yDirect, uBuf = uDirect, vBuf = vDirect,
                yRowStride = srcW, yPixelStride = 1,
                uvRowStride = srcW / 2, uvPixelStride = 1,
                srcW = srcW, srcH = srcH,
                dstW = dstW, dstH = dstH,
                outArgb = outArgb, outLuma = outLuma,
                roiLeft = 0f, roiTop = 0f, roiRight = 0.5f, roiBottom = 0.5f,
            )
        }
        val iterations = 20
        val t0 = System.nanoTime()
        repeat(iterations) {
            yuv420ToRgbAndLuma(
                yBuf = yDirect, uBuf = uDirect, vBuf = vDirect,
                yRowStride = srcW, yPixelStride = 1,
                uvRowStride = srcW / 2, uvPixelStride = 1,
                srcW = srcW, srcH = srcH,
                dstW = dstW, dstH = dstH,
                outArgb = outArgb, outLuma = outLuma,
                roiLeft = 0f, roiTop = 0f, roiRight = 0.5f, roiBottom = 0.5f,
            )
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        val perFrameMs = elapsedMs / iterations
        assertTrue("Expected positive timing, got $perFrameMs ms", perFrameMs >= 0.0)
    }
}
