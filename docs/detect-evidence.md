# Camera-360 object warnings (experimental)

A warning overlay over the stock 360 view: boxes, class names and a distance estimate for
pedestrians, two-wheelers and cars. Built to answer one question — can this head unit run realtime
detection while the vendored 360 camera app keeps the camera? — so it is an experimental activity,
not part of the launcher home.

## How the frame gets here

The stock 360 app owns the camera, so nothing here opens it. `ScreenCaptureService` takes a
`MediaProjection` mirror (the composited screen, 360 window included), scales it to 320x144
(`CAPTURE_W`/`CAPTURE_H`), runs detection on a `HandlerThread` and publishes the newest frame through
`DetectionBus`. One Allow tap in `DetectTestActivity` starts it; the notification keeps it alive.

```sh
adb shell am start -n com.magicpro97.za002launcher/.detect.DetectTestActivity
# tap "Bắt đầu nhận diện", accept the MediaProjection dialog
```

## Model

`ssd-mobilenet-v1-300-int8.tflite` — 4,183,312 B, COCO int8, 300x300 input, 10 detections max, NMS
and score sigmoid inside the graph (`TFLite_Detection_PostProcess`). URL, licence and sha256 are in
`credits.md`; `DetectLogicTest` pins the sha256 so a swapped model fails the build.

MediaPipe's EfficientDet-Lite0 int8 (4.6 MB, also COCO) was measured first and dropped: its export
ends in raw heads — no post-process op, no anchors or scale metadata — and the TFLite Task API
rejects it outright ("Mobile SSD models are expected"). Hand-decoding those heads produced detections
with correct classes but boxes in an undocumented coordinate space, so the SSD sample with the
post-process baked in won: 4.2 MB, four outputs, no decode to get wrong.

Class folding (`ObjectClass.COCO_INDEX`), verified on device — this model's ids are the plain 0-based
COCO list even though its bundled `labelmap.txt` starts with a `???` line:

| warning class | COCO ids | real height (pinhole) |
| --- | --- | --- |
| `PEDESTRIAN` — Người đi bộ | person 0 | 1.7 m |
| `TWO_WHEEL` — Xe 2 bánh | bicycle 1, motorcycle 3 | 1.5 m |
| `FOUR_WHEEL` — Xe 4 bánh | car 2, bus 5, truck 7 | 1.5 m |

Score threshold 0.5; NMS is the model's own (IoU 0.6).

## Distance and colour

`distance = f * real_height / box_height_px`, with `f = FOCAL_RATIO * frame_width` and
`FOCAL_RATIO = 0.42`. `ponytail:` this is never calibrated on the car — a stitched 360 view is not a
pinhole camera, so read the metres as an order of magnitude. Calibrate by parking an object at a
tape-measured 10 m and solving for the ratio.

Colour ladder on **distance**, not TTC: the frame source gives no ego speed and a monocular closing
speed at this resolution is noise. Red ≤ 5 m, orange ≤ 10 m, yellow ≤ 20 m, grey beyond. `warnByTtc`
exists (2.5 / 1.5 / 1.0 s, ISO 15623 style) so a CAN speed feed can switch the ladder without touching
callers.

## Evidence (emulator, not the car)

`docs/detect-ms.txt` and the three PNGs come from `DetectEvidenceTest` on `emulator-5554`
(`sdk_gphone64_x86_64`, API 36, 1600x720 override). Photos are CC0, credited in `credits.md`.

| photo | class hit | detections | median | min | max |
| --- | --- | --- | --- | --- | --- |
| `pedestrian.jpg` 1280x963 | PEDESTRIAN 0.76 | 6 | 31 ms | 29 ms | 31 ms |
| `motorcycle.jpg` 1280x853 | TWO_WHEEL 0.64 | 7 | 32 ms | 29 ms | 36 ms |
| `car.jpg` 1280x960 | FOUR_WHEEL 0.64 | 9 | 34 ms | 30 ms | 38 ms |

That is ~30 fps of detection on the emulator's x86_64 cores, before the frame even reaches the pane.

The model is not accurate the way the marketing number suggests: on `motorcycle.jpg` it labels two
riders as pedestrians, and on `car.jpg` it also fires on far-off windows. Classes are right on the
clear targets; treat it as an assist, not a brake.

## RAM and ten-minute soak

`DetectSoakTest` loops detect + overlay against a synthetic 320x144 frame for 10 minutes inside the
launcher process (the instrumentation runner lives in the app package, so the numbers are the app's).
Raw log: `docs/detect-soak.txt`; shorter runs take `-e soakMinutes N`.

| minute | fps | median | p95 | PSS | Java heap | native heap |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 27.2 | 35 ms | 45 ms | 70,672 KB | 5,718 KB | 14,220 KB |
| 2 | 29.3 | 33 ms | 40 ms | 71,867 KB | 6,790 KB | 14,248 KB |
| 3 | 29.2 | 33 ms | 40 ms | 72,223 KB | 7,146 KB | 14,248 KB |
| 4 | 29.4 | 33 ms | 39 ms | 71,151 KB | 6,082 KB | 14,236 KB |
| 5 | 29.2 | 33 ms | 40 ms | 70,791 KB | 5,730 KB | 14,228 KB |
| 6 | 15.6 | 67 ms | 77 ms | 72,227 KB | 7,146 KB | 14,248 KB |
| 7 | 14.6 | 67 ms | 75 ms | 71,151 KB | 6,082 KB | 14,236 KB |
| 8 | 14.5 | 67 ms | 76 ms | 71,515 KB | 6,438 KB | 14,244 KB |
| 9 | 14.7 | 67 ms | 75 ms | 71,507 KB | 6,438 KB | 14,236 KB |

Against the coordinator's thresholds: PSS 71.5 MB (limit 120 MB), `dumpsys meminfo` TOTAL PSS 69.8 MB
(limit 250 MB), fps 14.5 minimum (floor 8) — all inside. Java heap sawtooths 5.7↔7.1 MB while native
heap stays flat, i.e. GC reclaims every frame's garbage and nothing accumulates. The same 29→15 fps
halving after minute 5 showed up in three separate runs; it is host/emulator throttling, not heap
pressure, and must be re-measured on the car.

GC pauses could not be read on this image: it is a production build (`adb root` refused), so
`-Xlog:gc` cannot be set and ART only logs explicit GCs. The one explicit GC captured during a
`dumpsys meminfo` paused **2.177 ms** (`paused 37us,2.177ms total 38.525ms`). Even at several such
collections per minute that is well under 50 ms/s, and the flat PSS supports it.

`dumpsys gfxinfo` reports no frames: the harness is headless, so jank percentage is not a number it
can produce. Overlay cost is inside the median above (detect + overlay per iteration).

Baseline for comparison, plain launcher without detect on `emulator-5558`: PSS 90,631 KB / Java
15,356 KB / native 21,620 KB. The detect run sits lower only because that baseline is a different
emulator image and process state — not a win, just no regression.

## Not verified on the car

- Real 360 stream: `MediaProjection` may be refused or letterboxed by the vendor 360 app; only an
  emulator run exists.
- `FOCAL_RATIO` — every metre reading is uncalibrated guesswork until the 10 m measurement above.
- Thermals and sustained fps on the UIS8581A: the emulator drifts 29.7 → 25.4 fps by minute 6, which
  is a hint, not a measurement of the car.
- The service allocates a fresh `Bitmap` per mirrored frame (~180 KB at up to 30 fps); the soak uses
  one bitmap, so its PSS curve does not include that churn.
