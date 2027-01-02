# ZA002 CPU Optimization: NDK C++ JNI Kernels for YUV/ADAS Pipeline

Target hardware: **ZA002 (Spreadtrum/UNISOC UIS8581A, 8x Cortex-A55, `arm64-v8a`)**.

## 1. Hot-Path CPU Audit (Kotlin Baseline)

Two inner pixel loops in the YUV/ADAS pipeline were identified as the primary CPU/JIT bottlenecks:

| Hot Path | File & Function | Per-Frame Workload | Bottleneck |
|---|---|---|---|
| **YUV_420_888 -> ARGB + Luma** | `app/src/main/java/com/magicpro97/za002launcher/detect/Camera2Yuv.kt` (`yuv420ToRgbAndLuma`) called from `ScreenCaptureService.kt` (analysis 320x180, far tile 300x300, fallback mosaic 640x360) and `renderTurnCameraYuv` | 57,600 px (analysis) + 90,000 px (far tile) + up to 230,400 px (fallback mosaic) | 3x bounds-checked `ByteBuffer.get(offset)` per pixel, integer division (`cropW / dstW`, `cropH / dstH`) inside the inner loop, scalar BT.601 math + 3x `coerceIn(0, 255)` |
| **ARGB -> Quantized RGB Packing** | `app/src/main/java/com/magicpro97/za002launcher/detect/FrameDetector.kt` (`detectTileFromSource`) | 90,000 px -> 270,000 bytes per inference tile (1-3 tiles/frame) | Kotlin LUT loop into intermediate `rgbBytes` followed by `inputBuffer.put(rgbBytes)` (extra full-buffer copy + bounds checks) |

OpenGL ES (`detect/gl/*`) and Kotlin ADAS domain logic (`domain/adas/*`, `Lane.kt`, `Tracker.kt`) remain unchanged.

## 2. JNI Architecture & Bit-Exact Design

- **CMake / NDK module**: [CMakeLists.txt](../app/src/main/cpp/CMakeLists.txt), [adas_native_jni.cpp](../app/src/main/cpp/adas_native_jni.cpp)
  - Builds `libza002_adas_native.so` with C++17, `-O3 -fvisibility=hidden -fno-exceptions -fno-rtti`.
  - Default ABI filter: `arm64-v8a` (matches release APK; override with `-PabiFilters=arm64-v8a,x86_64` for emulator builds).
- **Zero-allocation & NEON optimizations**:
  - `nativeYuv420ToRgbAndLumaDirect`: reads `DirectByteBuffer` planes via `GetDirectBufferAddress` and pins `outArgb`/`outLuma` via `GetPrimitiveArrayCritical`. Precomputes inner-loop source offsets on the stack (`kMaxStackDim = 1024`, zero heap allocation, zero per-pixel division). Uses ARM64 NEON (`yuv4ToArgbNeon`) with exact integer BT.601 arithmetic (`>> 10` arithmetic shift) producing **bit-exact** output compared to `yuv420ToRgbAndLumaKotlin`.
  - `nativePackArgbToQuantizedRgb`: copies the 256-byte `quantLut` onto the stack and writes quantized RGB bytes directly into TFLite's `DirectByteBuffer` (unrolled 4 pixels/iter), eliminating the intermediate `rgbBytes` copy.
- **JVM Fallback**: [AdasNativeBridge.kt](../app/src/main/java/com/magicpro97/za002launcher/detect/AdasNativeBridge.kt)
  - Loads `za002_adas_native` in a guarded `try/catch (UnsatisfiedLinkError)`.
  - On host JVM unit tests (or if a caller passes non-direct heap `ByteBuffer`s), it transparently falls back to pure Kotlin (`yuv420ToRgbAndLumaKotlin` / `packArgbToQuantizedRgbKotlin`).

## 3. Building & Testing

```bash
# Unit tests (pure JVM, no .so required)
./gradlew :app:testDebugUnitTest

# Lint + Debug APK (compiles arm64-v8a libza002_adas_native.so via CMake 3.22.1 + Android NDK)
./gradlew :app:lintDebug :app:assembleDebug

# Emulator-installable build (arm64-v8a + x86_64)
./gradlew :app:assembleDebug -PabiFilters=arm64-v8a,x86_64
```

Prerequisites: Android NDK and CMake `3.22.1` installed in Android SDK (`$ANDROID_HOME/ndk` and `$ANDROID_HOME/cmake/3.22.1`).
