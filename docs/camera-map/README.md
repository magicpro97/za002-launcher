# Camera map verification

## Mapping and migration

`CameraMap.DEFAULT` keeps order `0:3:2:1` and clockwise rotations `270:90:270:90` for front, rear, left and right. `setCameraSlot` swaps occupied slots so all four angles still have distinct positions. An invalid persisted pair falls back to both defaults. DataStore migrates old side values into the single map and removes the old keys; importing old calibration JSON uses the same conversion.

```
$ grep -rn "turnSignalLeftCamIndex\|turnSignalRightCamIndex\|KEY_TURN_LEFT_CAM_INDEX" app/src/main
(no matches; grep exit 1)
$ grep -rn "quadOrder\|quadrant" app/src/main/java | grep -v CameraMap.kt
```

The latter lists map reads/writes, the legacy key reader, serialization, and geometry/documentation for cropping a tile; none of those hits independently maps a direction to a source position.

## JVM regression

`./gradlew lintDebug --quiet && ./gradlew testDebugUnitTest --quiet` passed. Counting the app's XML reports printed `317 tests 0 fail` (base `ed4bb04`: `313 tests 0 fail`). The new `CameraMapConsistencyTest` checks both mapping directions, the five consumer paths across configurations including a legacy import, invalid paired input, and DataStore and JSON round-trips.

## Mapping baseline on the emulator (1600 × 720, 160 dpi)

| Screenshot | Observed |
| --- | --- |
| [Quad defaults](quad.png) | **Trước** top, **Trái** middle left, **Phải** middle right, **Sau** bottom. |
| [Quad after a turn-signal calibration](quad-after-override.png) | In **Hiệu chuẩn cam xi-nhan**, set left from **Cam 2** to **Cam 0**, kept **270°**, and saved. **Trái** moved to the top, **Trước** to middle left; the other two stayed in place. |
| [Camera 360](full360.png) | One tap on the top tile opened **CAMERA 360 · VF3** with **Trái** selected. |

The emulator uses its virtual camera; these screenshots are not car footage. Turn-signal behavior, crop orientation, and OEM handoffs on the physical head unit remain unverified.

## Home 4 Cam cross layout

| Screenshot | Observed |
| --- | --- |
| [Cross layout](quad-cross.png) | Front spans the top; left, car and right share the middle; rear spans the bottom. Tiles meet without gaps or borders. |
| [Live edge trim](quad-cross-inset.png) | **Căn chỉnh ghép cam** stays beside the live pane. **Cam 3 → Mép trái** shows 25% while the rear tile keeps its bounds. In a separate restart check, Cam 0's right trim persisted at 25%; Cam 2 stayed at 0%. |

`QuadCrossLayoutTest` checks exact pixel tiling at even and odd viewport sizes, crop-only changes, and configuration export/import. Lint passed and the app JVM suite reported `319 tests 0 fail`.

This is crop alignment, not a calibrated 360° stitch. Seam alignment on the car is unverified.

## Live seam calibration

In **Camera 360 → 4 Cam**, tap **Căn chỉnh**, then touch a camera tile. Drag with one finger to move
it; pinch or rotate with two fingers to scale or turn it. The other tiles dim while you adjust;
the rail shows the current values. Changes save when you release. **Đặt lại cam này** restores
the selected tile; **Xong** returns to the normal full-screen layout around the VF3 marker.

In Launcher Settings, choose **Căn chỉnh tinh**, expand **Trước / Sau / Trái / Phải**, and drag the
scale, rotation or offset sliders while watching the live preview. Enable ADAS for live video; Home need
not be set to 4 Cam while you tune. **Đặt lại** resets one camera; **Đặt lại tất cả** resets only the new
transforms, not the source crop or camera routing. **Cắt mép cam** still adjusts the source crop. Export
the launcher configuration to back up your calibration.

| Emulator screenshot (1600 × 720) | Observed |
| --- | --- |
| [Home 4 Cam at defaults](quad-affine-default.png) | With identical grid frames on baseline `1257945` and the updated renderer, the 480 × 286 camera composite (x=560–1039, y=254–539) differed by 0 of 137,280 RGB pixels. |
| [Front slider dragged](quad-affine-overlap.png) | The scaled, translated front camera paints over the side-camera seam in the live settings preview while staying inside the preview and behind the center car. |
| [Full-screen 4 Cam overlay — default](full360-quad-calibrate-default.png) | Full-screen Camera 360 in 4 Cam mode: five-tile cross layout (front top, left/car/right middle, rear bottom). The **Căn chỉnh** button appears in the top bar. |
| [Full-screen 4 Cam overlay — after gesture](full360-quad-calibrate-tuned.png) | After tapping Căn chỉnh and applying a two-pointer pinch+rotate gesture on the front tile: `scale>1.5, rotDeg>15°, dx>8%, dy=25%` clamped. 63 % of pixels changed from the default frame; 83,264 of 128,000 seam pixels (y=320–400) changed. Preference round-trip confirmed by instrumentation assertion. |

For the pixel comparison, build the x86_64 debug and instrumentation APKs, install the same test APK
alongside each app APK in turn, and run `QuadTileScreenshotTest` with `-e captureQuadFixture true` on the
emulator. Pull `files/quad-fixed.png` via `adb exec-out run-as com.magicpro97.za002launcher cat files/quad-fixed.png`
and compare the camera composite, not unrelated clock or weather pixels. The grid fixture verifies
rendering, not lens alignment. Seam quality on the physical car is still unverified.
