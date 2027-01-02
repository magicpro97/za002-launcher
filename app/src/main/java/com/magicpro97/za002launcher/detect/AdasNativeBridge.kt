package com.magicpro97.za002launcher.detect

import java.nio.ByteBuffer

/**
 * JNI bridge for CPU-heavy YUV/ADAS pixel kernels on ZA002 (`arm64-v8a`, UIS8581A).
 *
 * Loads `libza002_adas_native.so` on Android and transparently falls back to pure Kotlin when the
 * native library is unavailable (e.g. host JVM unit tests).
 */
internal object AdasNativeBridge {

    val isAvailable: Boolean = try {
        System.loadLibrary("za002_adas_native")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    fun tryYuv420ToRgbAndLuma(
        yBuf: ByteBuffer,
        uBuf: ByteBuffer,
        vBuf: ByteBuffer,
        yRowStride: Int,
        yPixelStride: Int,
        uvRowStride: Int,
        uvPixelStride: Int,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        outArgb: IntArray,
        outLuma: IntArray?,
        roiLeft: Float,
        roiTop: Float,
        roiRight: Float,
        roiBottom: Float,
        rotationDeg: Int,
        flipX: Boolean,
        flipY: Boolean,
    ): Boolean {
        if (!isAvailable || !yBuf.isDirect || !uBuf.isDirect || !vBuf.isDirect) return false
        return nativeYuv420ToRgbAndLumaDirect(
            yBuf = yBuf,
            yLimit = yBuf.limit(),
            uBuf = uBuf,
            uLimit = uBuf.limit(),
            vBuf = vBuf,
            vLimit = vBuf.limit(),
            yRowStride = yRowStride,
            yPixelStride = yPixelStride,
            uvRowStride = uvRowStride,
            uvPixelStride = uvPixelStride,
            srcW = srcW,
            srcH = srcH,
            dstW = dstW,
            dstH = dstH,
            outArgb = outArgb,
            outLuma = outLuma,
            roiLeft = roiLeft,
            roiTop = roiTop,
            roiRight = roiRight,
            roiBottom = roiBottom,
            rotationDeg = rotationDeg,
            flipX = flipX,
            flipY = flipY,
        )
    }

    fun packArgbToQuantizedRgb(
        pixels: IntArray,
        quantLut: ByteArray,
        dstDirectBuffer: ByteBuffer,
        fallbackRgbBytes: ByteArray,
        pixelCount: Int,
    ) {
        if (isAvailable && dstDirectBuffer.isDirect &&
            nativePackArgbToQuantizedRgb(pixels, quantLut, dstDirectBuffer, pixelCount)
        ) {
            dstDirectBuffer.rewind()
            return
        }
        packArgbToQuantizedRgbKotlin(pixels, quantLut, dstDirectBuffer, fallbackRgbBytes, pixelCount)
    }

    internal fun packArgbToQuantizedRgbKotlin(
        pixels: IntArray,
        quantLut: ByteArray,
        dstDirectBuffer: ByteBuffer,
        rgbBytes: ByteArray,
        pixelCount: Int,
    ) {
        var o = 0
        for (i in 0 until pixelCount) {
            val pixel = pixels[i]
            rgbBytes[o++] = quantLut[(pixel ushr 16) and 0xFF]
            rgbBytes[o++] = quantLut[(pixel ushr 8) and 0xFF]
            rgbBytes[o++] = quantLut[pixel and 0xFF]
        }
        dstDirectBuffer.rewind()
        dstDirectBuffer.put(rgbBytes, 0, pixelCount * 3)
        dstDirectBuffer.rewind()
    }

    private external fun nativeYuv420ToRgbAndLumaDirect(
        yBuf: ByteBuffer,
        yLimit: Int,
        uBuf: ByteBuffer,
        uLimit: Int,
        vBuf: ByteBuffer,
        vLimit: Int,
        yRowStride: Int,
        yPixelStride: Int,
        uvRowStride: Int,
        uvPixelStride: Int,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        outArgb: IntArray,
        outLuma: IntArray?,
        roiLeft: Float,
        roiTop: Float,
        roiRight: Float,
        roiBottom: Float,
        rotationDeg: Int,
        flipX: Boolean,
        flipY: Boolean,
    ): Boolean

    private external fun nativePackArgbToQuantizedRgb(
        pixels: IntArray,
        quantLut: ByteArray,
        dstDirectBuffer: ByteBuffer,
        pixelCount: Int,
    ): Boolean
}
