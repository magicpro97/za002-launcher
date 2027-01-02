#include <jni.h>
#include <cstdint>
#include <algorithm>

#if defined(__ARM_NEON) || defined(__aarch64__)
#include <arm_neon.h>
#define ZA002_HAS_NEON 1
#else
#define ZA002_HAS_NEON 0
#endif

namespace {

constexpr int kMaxStackDim = 1024;

inline int clampInt(int v, int lo, int hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline int32_t yuvPixelToArgb(int32_t yVal, int32_t uVal, int32_t vVal) {
    const int32_t r = clampInt(yVal + ((1436 * vVal) >> 10), 0, 255);
    const int32_t g = clampInt(yVal - ((352 * uVal + 731 * vVal) >> 10), 0, 255);
    const int32_t b = clampInt(yVal + ((1815 * uVal) >> 10), 0, 255);
    return static_cast<int32_t>(0xFF000000u | (static_cast<uint32_t>(r) << 16) |
                                (static_cast<uint32_t>(g) << 8) | static_cast<uint32_t>(b));
}

#if ZA002_HAS_NEON
// Bit-exact NEON BT.601 conversion for 4 pixels at a time:
// matches Kotlin:
//   r = (yVal + ((1436 * vVal) >> 10)).coerceIn(0, 255)
//   g = (yVal - ((352 * uVal + 731 * vVal) >> 10)).coerceIn(0, 255)
//   b = (yVal + ((1815 * uVal) >> 10)).coerceIn(0, 255)
inline void yuv4ToArgbNeon(
    const int32_t yArr[4],
    const int32_t uArr[4],
    const int32_t vArr[4],
    int32_t* outArgb,
    int32_t* outLuma
) {
    const int32x4_t yv = vld1q_s32(yArr);
    const int32x4_t uv = vld1q_s32(uArr);
    const int32x4_t vv = vld1q_s32(vArr);

    const int32x4_t zero = vdupq_n_s32(0);
    const int32x4_t max255 = vdupq_n_s32(255);

    const int32x4_t rRaw = vaddq_s32(yv, vshrq_n_s32(vmulq_n_s32(vv, 1436), 10));
    const int32x4_t gTerm = vaddq_s32(vmulq_n_s32(uv, 352), vmulq_n_s32(vv, 731));
    const int32x4_t gRaw = vsubq_s32(yv, vshrq_n_s32(gTerm, 10));
    const int32x4_t bRaw = vaddq_s32(yv, vshrq_n_s32(vmulq_n_s32(uv, 1815), 10));

    const uint32x4_t r = vreinterpretq_u32_s32(vminq_s32(vmaxq_s32(rRaw, zero), max255));
    const uint32x4_t g = vreinterpretq_u32_s32(vminq_s32(vmaxq_s32(gRaw, zero), max255));
    const uint32x4_t b = vreinterpretq_u32_s32(vminq_s32(vmaxq_s32(bRaw, zero), max255));

    const uint32x4_t alpha = vdupq_n_u32(0xFF000000u);
    const uint32x4_t argb = vorrq_u32(
        vorrq_u32(alpha, vshlq_n_u32(r, 16)),
        vorrq_u32(vshlq_n_u32(g, 8), b)
    );
    vst1q_s32(outArgb, vreinterpretq_s32_u32(argb));
    if (outLuma != nullptr) {
        vst1q_s32(outLuma, yv);
    }
}
#endif

void convertYuv420ToRgbAndLuma(
    const uint8_t* yPtr, int yLimit,
    const uint8_t* uPtr, int uLimit,
    const uint8_t* vPtr, int vLimit,
    int yRowStride, int yPixelStride,
    int uvRowStride, int uvPixelStride,
    int srcW, int srcH,
    int dstW, int dstH,
    int32_t* outArgb,
    int32_t* outLuma,
    float roiLeft, float roiTop, float roiRight, float roiBottom,
    int rotationDeg, bool flipX, bool flipY
) {
    if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) return;

    const float rLeft = std::clamp(roiLeft, 0.0f, 1.0f);
    const float rTop = std::clamp(roiTop, 0.0f, 1.0f);
    const float rRight = std::clamp(roiRight, 0.0f, 1.0f);
    const float rBottom = std::clamp(roiBottom, 0.0f, 1.0f);

    const int cropX = clampInt(static_cast<int>(rLeft * srcW), 0, srcW - 1);
    const int cropY = clampInt(static_cast<int>(rTop * srcH), 0, srcH - 1);
    const int cropEndX = clampInt(static_cast<int>(rRight * srcW), cropX + 1, srcW);
    const int cropEndY = clampInt(static_cast<int>(rBottom * srcH), cropY + 1, srcH);
    const int maxSx = cropEndX - 1;
    const int maxSy = cropEndY - 1;
    const int cropW = cropEndX - cropX;
    const int cropH = cropEndY - cropY;

    // Normalize rotation to 0 / 90 / 180 / 270
    int rot = ((rotationDeg % 360) + 360) % 360;
    if (rot != 90 && rot != 180 && rot != 270) rot = 0;

    // Precompute inner-loop source offsets on stack (zero heap alloc for dstW <= 1024).
    int yInnerOffStack[kMaxStackDim];
    int uvInnerOffStack[kMaxStackDim];
    const bool useStackLut = (dstW <= kMaxStackDim);

    if (rot == 0 || rot == 180) {
        if (useStackLut) {
            for (int dx = 0; dx < dstW; ++dx) {
                const int fx = flipX ? (dstW - 1 - dx) : dx;
                const int num = (rot == 180) ? (dstW - 1 - fx) : fx;
                const int sx = clampInt(cropX + (num * cropW) / dstW, cropX, maxSx);
                yInnerOffStack[dx] = sx * yPixelStride;
                uvInnerOffStack[dx] = (sx >> 1) * uvPixelStride;
            }
        }
        int dstIdx = 0;
        for (int dy = 0; dy < dstH; ++dy) {
            const int fy = flipY ? (dstH - 1 - dy) : dy;
            const int numY = (rot == 180) ? (dstH - 1 - fy) : fy;
            const int sy = clampInt(cropY + (numY * cropH) / dstH, cropY, maxSy);
            const int yRowOff = sy * yRowStride;
            const int uvRowOff = (sy >> 1) * uvRowStride;

            int dx = 0;
#if ZA002_HAS_NEON
            if (useStackLut) {
                alignas(16) int32_t yArr[4];
                alignas(16) int32_t uArr[4];
                alignas(16) int32_t vArr[4];
                for (; dx + 3 < dstW; dx += 4) {
                    for (int k = 0; k < 4; ++k) {
                        const int yOff = yRowOff + yInnerOffStack[dx + k];
                        const int uvOff = uvRowOff + uvInnerOffStack[dx + k];
                        yArr[k] = (yOff >= 0 && yOff < yLimit) ? static_cast<int32_t>(yPtr[yOff]) : 0;
                        uArr[k] = ((uvOff >= 0 && uvOff < uLimit) ? static_cast<int32_t>(uPtr[uvOff]) : 128) - 128;
                        vArr[k] = ((uvOff >= 0 && uvOff < vLimit) ? static_cast<int32_t>(vPtr[uvOff]) : 128) - 128;
                    }
                    yuv4ToArgbNeon(
                        yArr, uArr, vArr,
                        outArgb + dstIdx,
                        outLuma != nullptr ? (outLuma + dstIdx) : nullptr
                    );
                    dstIdx += 4;
                }
            }
#endif
            for (; dx < dstW; ++dx) {
                int yOff;
                int uvOff;
                if (useStackLut) {
                    yOff = yRowOff + yInnerOffStack[dx];
                    uvOff = uvRowOff + uvInnerOffStack[dx];
                } else {
                    const int fx = flipX ? (dstW - 1 - dx) : dx;
                    const int num = (rot == 180) ? (dstW - 1 - fx) : fx;
                    const int sx = clampInt(cropX + (num * cropW) / dstW, cropX, maxSx);
                    yOff = yRowOff + sx * yPixelStride;
                    uvOff = uvRowOff + (sx >> 1) * uvPixelStride;
                }
                const int32_t yVal = (yOff >= 0 && yOff < yLimit) ? static_cast<int32_t>(yPtr[yOff]) : 0;
                const int32_t uVal = ((uvOff >= 0 && uvOff < uLimit) ? static_cast<int32_t>(uPtr[uvOff]) : 128) - 128;
                const int32_t vVal = ((uvOff >= 0 && uvOff < vLimit) ? static_cast<int32_t>(vPtr[uvOff]) : 128) - 128;
                outArgb[dstIdx] = yuvPixelToArgb(yVal, uVal, vVal);
                if (outLuma != nullptr) outLuma[dstIdx] = yVal;
                ++dstIdx;
            }
        }
    } else {
        // 90 or 270 degrees CW
        if (useStackLut) {
            for (int dx = 0; dx < dstW; ++dx) {
                const int fx = flipX ? (dstW - 1 - dx) : dx;
                const int num = (rot == 90) ? (dstW - 1 - fx) : fx;
                const int sy = clampInt(cropY + (num * cropH) / dstW, cropY, maxSy);
                yInnerOffStack[dx] = sy * yRowStride;
                uvInnerOffStack[dx] = (sy >> 1) * uvRowStride;
            }
        }
        int dstIdx = 0;
        for (int dy = 0; dy < dstH; ++dy) {
            const int fy = flipY ? (dstH - 1 - dy) : dy;
            const int numX = (rot == 270) ? (dstH - 1 - fy) : fy;
            const int sx = clampInt(cropX + (numX * cropW) / dstH, cropX, maxSx);
            const int yColOff = sx * yPixelStride;
            const int uvColOff = (sx >> 1) * uvPixelStride;

            int dx = 0;
#if ZA002_HAS_NEON
            if (useStackLut) {
                alignas(16) int32_t yArr[4];
                alignas(16) int32_t uArr[4];
                alignas(16) int32_t vArr[4];
                for (; dx + 3 < dstW; dx += 4) {
                    for (int k = 0; k < 4; ++k) {
                        const int yOff = yInnerOffStack[dx + k] + yColOff;
                        const int uvOff = uvInnerOffStack[dx + k] + uvColOff;
                        yArr[k] = (yOff >= 0 && yOff < yLimit) ? static_cast<int32_t>(yPtr[yOff]) : 0;
                        uArr[k] = ((uvOff >= 0 && uvOff < uLimit) ? static_cast<int32_t>(uPtr[uvOff]) : 128) - 128;
                        vArr[k] = ((uvOff >= 0 && uvOff < vLimit) ? static_cast<int32_t>(vPtr[uvOff]) : 128) - 128;
                    }
                    yuv4ToArgbNeon(
                        yArr, uArr, vArr,
                        outArgb + dstIdx,
                        outLuma != nullptr ? (outLuma + dstIdx) : nullptr
                    );
                    dstIdx += 4;
                }
            }
#endif
            for (; dx < dstW; ++dx) {
                int yOff;
                int uvOff;
                if (useStackLut) {
                    yOff = yInnerOffStack[dx] + yColOff;
                    uvOff = uvInnerOffStack[dx] + uvColOff;
                } else {
                    const int fx = flipX ? (dstW - 1 - dx) : dx;
                    const int num = (rot == 90) ? (dstW - 1 - fx) : fx;
                    const int sy = clampInt(cropY + (num * cropH) / dstW, cropY, maxSy);
                    yOff = sy * yRowStride + yColOff;
                    uvOff = (sy >> 1) * uvRowStride + uvColOff;
                }
                const int32_t yVal = (yOff >= 0 && yOff < yLimit) ? static_cast<int32_t>(yPtr[yOff]) : 0;
                const int32_t uVal = ((uvOff >= 0 && uvOff < uLimit) ? static_cast<int32_t>(uPtr[uvOff]) : 128) - 128;
                const int32_t vVal = ((uvOff >= 0 && uvOff < vLimit) ? static_cast<int32_t>(vPtr[uvOff]) : 128) - 128;
                outArgb[dstIdx] = yuvPixelToArgb(yVal, uVal, vVal);
                if (outLuma != nullptr) outLuma[dstIdx] = yVal;
                ++dstIdx;
            }
        }
    }
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_magicpro97_za002launcher_detect_AdasNativeBridge_nativeYuv420ToRgbAndLumaDirect(
    JNIEnv* env,
    jobject /* thiz */,
    jobject yBuf, jint yLimit,
    jobject uBuf, jint uLimit,
    jobject vBuf, jint vLimit,
    jint yRowStride, jint yPixelStride,
    jint uvRowStride, jint uvPixelStride,
    jint srcW, jint srcH,
    jint dstW, jint dstH,
    jintArray outArgbArr,
    jintArray outLumaArr,
    jfloat roiLeft, jfloat roiTop, jfloat roiRight, jfloat roiBottom,
    jint rotationDeg, jboolean flipX, jboolean flipY
) {
    const auto* yPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(yBuf));
    const auto* uPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(uBuf));
    const auto* vPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(vBuf));
    if (yPtr == nullptr || uPtr == nullptr || vPtr == nullptr) return JNI_FALSE;

    const jint required = dstW * dstH;
    if (required <= 0 || env->GetArrayLength(outArgbArr) < required) return JNI_FALSE;
    if (outLumaArr != nullptr && env->GetArrayLength(outLumaArr) < required) return JNI_FALSE;

    auto* outArgb = static_cast<int32_t*>(env->GetPrimitiveArrayCritical(outArgbArr, nullptr));
    if (outArgb == nullptr) return JNI_FALSE;

    int32_t* outLuma = nullptr;
    if (outLumaArr != nullptr) {
        outLuma = static_cast<int32_t*>(env->GetPrimitiveArrayCritical(outLumaArr, nullptr));
        if (outLuma == nullptr) {
            env->ReleasePrimitiveArrayCritical(outArgbArr, outArgb, JNI_ABORT);
            return JNI_FALSE;
        }
    }

    convertYuv420ToRgbAndLuma(
        yPtr, yLimit,
        uPtr, uLimit,
        vPtr, vLimit,
        yRowStride, yPixelStride,
        uvRowStride, uvPixelStride,
        srcW, srcH,
        dstW, dstH,
        outArgb,
        outLuma,
        roiLeft, roiTop, roiRight, roiBottom,
        rotationDeg, flipX == JNI_TRUE, flipY == JNI_TRUE
    );

    if (outLuma != nullptr) {
        env->ReleasePrimitiveArrayCritical(outLumaArr, outLuma, 0);
    }
    env->ReleasePrimitiveArrayCritical(outArgbArr, outArgb, 0);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_magicpro97_za002launcher_detect_AdasNativeBridge_nativePackArgbToQuantizedRgb(
    JNIEnv* env,
    jobject /* thiz */,
    jintArray pixelsArr,
    jbyteArray quantLutArr,
    jobject dstDirectBuffer,
    jint pixelCount
) {
    if (pixelCount <= 0) return JNI_TRUE;
    auto* dst = static_cast<int8_t*>(env->GetDirectBufferAddress(dstDirectBuffer));
    if (dst == nullptr) return JNI_FALSE;
    if (env->GetDirectBufferCapacity(dstDirectBuffer) < static_cast<jlong>(pixelCount) * 3) return JNI_FALSE;
    if (env->GetArrayLength(pixelsArr) < pixelCount || env->GetArrayLength(quantLutArr) < 256) return JNI_FALSE;

    int8_t lut[256];
    env->GetByteArrayRegion(quantLutArr, 0, 256, lut);
    if (env->ExceptionCheck()) return JNI_FALSE;

    const auto* pixels = static_cast<const uint32_t*>(env->GetPrimitiveArrayCritical(pixelsArr, nullptr));
    if (pixels == nullptr) return JNI_FALSE;

    int i = 0;
    int o = 0;
    for (; i + 3 < pixelCount; i += 4) {
        const uint32_t p0 = pixels[i];
        const uint32_t p1 = pixels[i + 1];
        const uint32_t p2 = pixels[i + 2];
        const uint32_t p3 = pixels[i + 3];

        dst[o] = lut[(p0 >> 16) & 0xFFu];
        dst[o + 1] = lut[(p0 >> 8) & 0xFFu];
        dst[o + 2] = lut[p0 & 0xFFu];

        dst[o + 3] = lut[(p1 >> 16) & 0xFFu];
        dst[o + 4] = lut[(p1 >> 8) & 0xFFu];
        dst[o + 5] = lut[p1 & 0xFFu];

        dst[o + 6] = lut[(p2 >> 16) & 0xFFu];
        dst[o + 7] = lut[(p2 >> 8) & 0xFFu];
        dst[o + 8] = lut[p2 & 0xFFu];

        dst[o + 9] = lut[(p3 >> 16) & 0xFFu];
        dst[o + 10] = lut[(p3 >> 8) & 0xFFu];
        dst[o + 11] = lut[p3 & 0xFFu];
        o += 12;
    }
    for (; i < pixelCount; ++i) {
        const uint32_t p = pixels[i];
        dst[o++] = lut[(p >> 16) & 0xFFu];
        dst[o++] = lut[(p >> 8) & 0xFFu];
        dst[o++] = lut[p & 0xFFu];
    }

    env->ReleasePrimitiveArrayCritical(pixelsArr, const_cast<uint32_t*>(pixels), JNI_ABORT);
    return JNI_TRUE;
}
