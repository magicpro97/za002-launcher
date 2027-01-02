# 3D Surround Wiring, Startup Around-Car Check & 4-Way Blind Spot Restore

## 5 Whys Summary (from `main` @ `be29734b`)

1. **PR #76 (`be29734b`) — 3D Surround & Startup Around-Car Check not visible on car**:
   - PR #76 added 22 new files (`Camera3dBowlRenderer`, `Camera3dOrbitShaders`, `TouchOrbitController`, `GlbMeshLoader`, `StartupAroundCarCheck`, GLB assets) and modified **0** existing runtime files.
   - `CameraGlEngine` had no `ORBIT_3D` layout mode and requested `EGL_DEPTH_SIZE = 0` (no depth buffer for `GL_DEPTH_TEST`).
   - `CameraOverlayHost` had no 2D/3D toggle button or touch-orbit drag forwarding.
   - `CameraCoordinator` never instantiated or ticked `StartupAroundCarCheck`.
2. **PR #75 (`decafb6e`) — Blind spot warning degraded**:
   - `SurroundAdasScheduler` excluded `SurroundSide.LEFT` and `SurroundSide.RIGHT` from `OTHER_SIDES`, `CITY_CYCLE`, `HIGHWAY_CYCLE`, and dropped turn-signal blind-spot boost.
   - As a result, `frame.surround.left` and `frame.surround.right` stayed `WarnLevel.NONE`, so `BLIND_SPOT_LEFT` / `BLIND_SPOT_RIGHT` alerts in `AdasHudLogic` never fired.

## Runtime Wiring Implemented

- **`CameraGlEngine.kt`**:
  - Added `GlLayoutMode.ORBIT_3D` and `GlRenderSpec.ultraCloseAlert`.
  - Enabled `EGL_DEPTH_SIZE = 16` in `eglChooseConfig` for 3D depth testing.
  - Wired `Camera3dBowlRenderer` + `TouchOrbitController` in `draw()`, with lifecycle cleanup in `releaseGl()`.
- **`CameraOverlayHost.kt`**:
  - Attached application context to `CameraGlEngine` for `.glb` asset loading.
  - Added `3D` / `2D` toggle `Button` (`orbit3dButton`) in `FullScreen360OverlayView` (hidden in Reverse and Calibration).
  - Forwarded single-finger drag in `onTouchEvent` to `orbitController.onDrag(dx, dy)` + `requestOrbitRedraw()`.
  - Propagated `<50cm` ultra-close alert state to `GlRenderSpec.ultraCloseAlert`.
- **`CameraCoordinator.kt`**:
  - Wired `StartupAroundCarCheck` into `observe(scope)`: auto-opens 360° surround view on cold boot in `P` or `<= 10 km/h`, auto-dismisses on `> 15 km/h` / timeout / user close, and yields immediately to Reverse (`R`) or `Stock360Handover`.
- **`SurroundAdasScheduler.kt` & `SurroundAdasSchedulerTest.kt`**:
  - Restored 4-way time-sliced scheduling (`FRONT`, `LEFT`, `RIGHT`, `REAR`) with turn-signal blind-spot boost and side overdue limits while preserving PR #75's BEV homography stitch and `<50cm` ultra-close alert.
