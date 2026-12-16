# Camera Map Screenshots

Emulator screenshots captured with fake CAN signals (pending on-car verification).

| File | Trigger | Expected |
|------|---------|----------|
| `hazard_fullscreen_4cam.png` | Both blinkers ON (hazard) | Fullscreen 360 on ALL_4 tab |
| `reverse_fullscreen_rear.png` | Gear=R | Fullscreen 360 on REAR tab |
| `reverse_camera_busy.png` | Gear=R + ERROR_CAMERA_IN_USE | Explicit "Camera đang được ứng dụng khác sử dụng" message |

> Screenshots require a physical device or a connected emulator with fake CAN signals.
> To be captured during on-car commissioning.
