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
