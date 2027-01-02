# Ground projection backend · base 73291a6f

EBS-COR-01 / RES-01. Diagnose the affine mosaic against independent synchronized synthetic fisheye views. Use one inverse lookup in the CPU reference and GPU fragment stage. No UI binding, no bundled car profile, no new vehicle or camera action. All live states keep the existing renderer. Enabling a visible change requires the separate approved mock, verified per-installation calibration, camera/map binding and physical checks.

API 29+ portable geometry. Coordinates in metres, right and forward from body center, camera height above ground. Angles radians clockwise yaw from forward, pitch down, roll in image plane. Intrinsics refer to raw quadrant pixels before any UI rotation. The map establishes routing and must match. Missing, inconsistent, canceled or out-of-view inputs cannot substitute fabricated ground. Tall objects and moving occluders are not ground. Test central rays, quadrants, cancellation, invalid calibration and independent synthetic landmarks.

Build on an offline worker only, once per immutable profile, no retry, no queue. At most 532 × 720 × 4 bytes for lookup. No per-pixel allocation. Caller owns lookup and output. No production texture allocation or polling. Future runtime integration requires GL highp, unfiltered nearest RGBA lookup, validated OES transform, thermal and memory admission, fallback on mismatch and lifecycle cleanup.

## Offline model check

The existing pane applies tile transforms and blending without calibrated inverse lens projection. This backend remains disconnected from that pane. Site-specific verification must include raw crop and orientation, device identity, lens and pose. A matching map and resolution alone cannot prove identity. Missing calibration leaves current rendering untouched. No body reconstruction here.

Using a synthetic 1280×720 mosaic and independent inverse rays, the 266×360 grid at 45 pixels/m yielded these conditional medians. The earlier reference used encoded coordinate frames excluding blend bands. The new shader used RGBA lookup at native output resolution. Tall/occluded surfaces excluded. Sample sets differ with coverage, so these are diagnostics only.

| Metric | Old | Calibrated |
|---|---|---|
| Ground marking normal error | 3.43 px (1135) | 0.14 px (4413) |
| Marker centroid error | 25.08 px (16) | 0.14 px (24) |
| Duplicate pairs | 4 | 0 |
| Ground residual across cameras at 48 px separation | 112.62 px (518) | 0.49 px (18668) |

A 4 degree left pitch mismatch raised seam p95 from 1.70 to 20.38 px. A radial k1 shift of 0.05 raised it to 26.26 px. Desktop OpenGL with a 2D source and identity transform matched CPU sampling at 95760 pixels including masked regions. This does not validate Android OES, physical installation or seams across raised objects. No deployment or car profile authorized.
