# Unified Fisheye Dewarp (`Vf3FisheyeLens` + `dewarpUv`)

## Overview

ZA002 Launcher now rectifies (dewarps) all 4 OEM fisheye cameras (`FRONT`, `REAR`, `LEFT`, `RIGHT`) uniformly across every camera view mode using a single shared lens model and a single GPU shader code path:

- **Single Source of Truth**: `Vf3FisheyeLens` in `app/src/main/java/com/magicpro97/za002launcher/detect/FisheyeDewarp.kt` holds the OEM 720p OpenCV equidistant fisheye intrinsics (`FX = 363.5836`, `FY = 360.069`, `CX = 648.0`, `CY = 375.0`, `K1 = -0.06014845`, `K2 = 0.01594891`) and virtual rectilinear focal length (`RECT_FOCAL_PX = 260.0`).
- **Shared by ADAS & GPU Rendering**:
  - `Vf3Fisheye.kt` (ADAS near-field distance & BEV lane projection) reuses `Vf3FisheyeLens` constants and `distort(theta)`.
  - `CameraGlEngine.kt` uploads `uDewarpEnabled = 1`, `uDewarpIntrinsic`, and `uDewarpRect` uniforms from `Vf3FisheyeLens`.
  - `CameraGlShaders.kt` applies `dewarpUv(uvQuad)` inside `sampleSlot(int idx, highp vec2 px)` right before the half-texel quadrant clamp (`clamp(uvQuad, uHalfTexelQuad, 1.0 - uHalfTexelQuad)`).

## Coverage Across View Modes

Because every render mode in `CameraGlShaders.fragment` samples through `sampleSlot`, dewarping applies identically to:

1. **Mode 0 (Single-Cam)**: Home single-cam, Fullscreen 360 right column, Turn-Signal side camera overlay, Turn-Signal calibration dialog.
2. **Mode 1 (2-Piece Feathered 4-Cam)**: Home 4-cam, Fullscreen 360 4-cam, Fullscreen 360 mini-quad.
3. **Mode 2 (4-Cam Calibration Sharp)**: Settings 4-cam calibration preview and Fullscreen 360 mini-quad calibration.
4. **Mode 3 (Rear FIT / Reverse Gear)**: Fullscreen reverse camera with `RearFit` and `ReverseGuidelineMath` overlays intact.

## Performance & Safety Properties

- **GPU-only, zero extra texture fetches**: 1 `length`, 1 `atan`, and 4 multiplies per fragment; no LUT textures, no extra draw calls, no CPU frame copies.
- **Zero quadrant bleed / zero black corners**: `RECT_FOCAL_PX = 260.0` maps 100% of `[0..1] x [0..1]` strictly inside the valid fisheye sensor area, followed by the existing 0.5-texel quadrant clamp.
- **Before/After visual reference**: [fisheye-dewarp-before-after.png](fisheye-dewarp-before-after.png).
