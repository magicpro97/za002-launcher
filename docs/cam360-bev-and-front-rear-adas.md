# Camera 360° BEV Homography Stitching + FRONT/REAR-Only ADAS & `<50cm` Ultra-Close Alert

## 1. Release Plan (Split into 2 Clean PRs)

Based on the real VinFast VF3 in-car photo (`uploaded_media_1798874482762.jpg`) on `main` (`96178ad`), the 4 owner requirements are split into 2 focused, independently verifiable PRs:

- **PR 1 (This PR — `feat/cam360-bev-stitch-front-rear-adas`)**:
  1. **BEV 360° Homography Stitching**: Upgrade `uPxToQuad[0..3]` in `CameraGlShaders.kt` from affine to true 3×3 projective homography (`h.xy / max(h.z, 1e-5)`), and add `BevTileHomography` (`BevStitchCalibration.kt`) calibrated so the 4 yellow parking stall lines (`FRONT`, `LEFT`, `RIGHT`, `REAR`) rectify into a closed rectangle around the VF3 graphic.
  2. **FRONT + REAR-Only ADAS Detection + `<50cm` Ultra-Close Alert**: Remove `LEFT` and `RIGHT` from `SurroundAdasScheduler` (cutting side-camera CPU/NPU load on UIS8581A) while boosting `FRONT`/`REAR` cadence (`66.7%/33.3%` city, `75%/25%` highway), and add `ULTRA_CLOSE_M = 0.5f` (`<50cm`) formatting and stationary-obstacle emergency alert escalation.
- **PR 2 (Planned Follow-Up — `feat/cam360-3d-orbit-and-startup-check`)**:
  3. **3D Touch-Orbit View**: Add a 3D bowl-mesh GLES pass (`Camera3dBowlMesh` + `TouchOrbitController` with yaw/pitch drag + inertia + snap-to-top-down) projecting the 4 dewarped cameras onto an open hemisphere around the VF3 model.
  4. **Startup Around-Car Check**: Auto-launch the 360° surround view on launcher cold boot / screen-on when in `P` or low speed (`<= 10 km/h`) for a configurable window (e.g. 12 s or until gear `D` > 15 km/h), emphasizing `<50cm` ultra-close alerts while strictly yielding immediately to reverse gear `R` / OEM 360 handover (`Stock360Handover`).

---

## 2. Geometric Analysis & BEV Calibration

From the in-car parking stall photo:
- **FRONT**: Forward camera pitch caused left/right yellow stall lines to converge upward (`/` and `\`). Applying `BevTileHomography(topWidthScale = 0.62f, bottomWidthScale = 1.08f, shiftY = -0.02f)` rectifies them into vertical parallel lines meeting the side wings at `frontSplitY`.
- **LEFT / RIGHT**: Side stall lines tilted outward (`LEFT` counter-clockwise, `RIGHT` clockwise). Applying `rotDeg = +8.5f` (`LEFT`) and `rotDeg = -6.5f` (`RIGHT`) with mild keystone (`0.94f -> 1.04f`) aligns them parallel to the VF3 flanks.
- **REAR**: Mild keystone (`1.06f -> 0.90f`) aligns the rear horizontal yellow line with the bottom diagonals.
- **GPU Cost**: Zero extra texture fetches, zero extra uniforms; perspective division happens in `sampleSlot()` before `dewarpUv()` and the 0.5-texel quadrant clamp.

### Visual Comparison (Before / After BEV + `<50cm` Simulation)

![Before/After BEV Homography & <50cm Alert](cam360-bev-before-after.png)

---

## 3. Shift-Left Verification & On-Car Checklist

### Automated Checks (Host / CI)
- `:app:testDebugUnitTest` (includes `BevStitchCalibrationTest`, `CameraGlMathTest`, `SurroundAdasSchedulerTest`, `FisheyeDewarpTest`)
- `:app:lintDebug`

### Deferred On-Car Gates (Tracked as GitHub Issues)
1. **On-Car BEV Yellow-Line Seam Verification**: Park VF3 centered in a rectangular yellow stall; verify all 4 yellow segments connect cleanly across `frontSplitY` and bottom diagonals in Home 4-Cam, Fullscreen 360, and Mini-Quad.
2. **On-Car CPU/Thermal & FRONT/REAR-Only ADAS Verification**: Confirm `LEFT`/`RIGHT` cameras are never scheduled in `ScreenCaptureService` logs, and measure CPU/thermal delta on UIS8581A.
3. **On-Car `<50cm` Ultra-Close Alert & Reverse Handover Verification**: Place test obstacle at `0.35 m` ahead/behind while parked; confirm `<50cm` banner + beep fire and immediately yield to OEM 360 on gear `R`.
