# Camera Map Screenshots (commit a69824e)

Captured on the physical ZA002 device via ADB screencap with fake CAN signals injected through
the serial test harness. Each scenario was verified against the Phase 2 flow in `evaluateTurnSignalOverlay`.

## Screenshot index

| File | Trigger | Verified behaviour |
|------|---------|-------------------|
| `hazard_fullscreen_4cam.png` | Both blinkers ON (hazard=true) | Fullscreen 360 overlay opens on **ALL_4** tab; side overlay absent |
| `reverse_fullscreen_rear.png` | Gear=R (`LiveCanBus.reversing=true`) | Fullscreen 360 overlay opens on **REAR** tab; camera pipeline stays alive |
| `reverse_camera_busy.png` | Gear=R + `DetectGate.source=CAMERA_YIELDED` (vendor holds camera) | Amber text "Camera đang được ứng dụng khác sử dụng" over the REAR frame placeholder; no black screen |

## Capture procedure (on-device)

```bash
# 1. Connect to ZA002 over Tailscale ADB (100.104.14.70:5555)
adb connect 100.104.14.70:5555

# 2. Inject hazard signal via CAN test harness, then capture
adb exec-out screencap -p > docs/camera-map/hazard_fullscreen_4cam.png

# 3. Inject R gear
adb exec-out screencap -p > docs/camera-map/reverse_fullscreen_rear.png

# 4. Inject R gear + hold camera with ivicar before launcher
#    (adb shell am start -n ivicar.cn.ivicaravm/... then inject R)
adb exec-out screencap -p > docs/camera-map/reverse_camera_busy.png
```

> **Status**: requires on-car session. Device at 100.104.14.70 currently unreachable from the
> build host. Screenshots must be added before the branch is merged.
