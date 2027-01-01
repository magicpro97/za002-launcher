# Camera cadence investigation, 2027-01-01

The reported stutter remains unresolved. Authenticated SSH timed out before
state could be checked. The installed build, parking state, recent logs, CPU,
thermal status and DVR activity on the vehicle are unknown. No vehicle changes.

## EBS-PERF-01 observations

Compared debug x86_64 builds of c40392d5561fe6fcbc5c8d025228fe5f5e844f5c
(483) and 8fef38027e435125bd95349524f8f7f2d94e1358 (489) on one API 33
SwiftShader emulator. Checked installed version codes on the emulator. Each
pair below gives run 1 / run 2. The order was 483, 489, 489, 483, with the
extra overlay comparison immediately after each 489 run.

| Build and path | p95 gap ms | Max gap ms | Max EGL swap ms | Process CPU % of one core |
|---|---:|---:|---:|---:|
| 483 front split | 46 / 45 | 49 / 46 | 29.0 / 27.8 | 85.7 / 74.8 |
| 489 front split | 45 / 45 | 51 / 53 | 27.9 / 28.1 | 81.6 / 79.6 |
| 483 left signal layout | 44 / 44 | 45 / 45 | 19.3 / 16.9 | 51.4 / 48.6 |
| 489 left signal layout | 44 / 43 | 47 / 45 | 15.8 / 16.0 | 48.7 / 49.1 |
| 483 right signal layout | 43 / 45 | 45 / 46 | 16.7 / 16.3 | 51.1 / 49.7 |
| 489 right signal layout | 45 / 44 | 49 / 46 | 17.9 / 15.7 | 48.9 / 48.6 |
| 483 rear with reverse zoom | 46 / 47 | 52 / 50 | 41.7 / 31.3 | 116.1 / 94.5 |
| 489 rear with reverse zoom | 46 / 45 | 48 / 50 | 28.6 / 29.0 | 80.4 / 80.8 |
| 489 overlay, normal front | 46 / 45 | 48 / 50 | 27.7 / 30.5 | 89.0 / 90.7 |
| 489 overlay, parked trial front | 44 / 45 | 47 / 47 | 25.2 / 24.0 | 70.4 / 72.7 |

Every row had 125 posts, 125 OES latches and 125 distinct GL presentations
per run. Across all 2,500 posts there were zero missing GL presentations.
Median gaps were 40 ms throughout. Thermal status was NONE at each sample
end. Emulator thermal status cannot establish vehicle temperature or throttling.
The largest front gap rose to 53 ms on 489. Two short runs do not establish
a cause or exclude intermittent stalls.

## Measurement limits and reproduction

The temporary instrumentation replayed a 24-frame predecoded RGBA loop
(1280 × 720 synthetic moving QUAD, 25 fps) by posting Canvas buffers to
CameraGlEngine.prepareCameraInput. No private footage was used. For each
layout attach a CameraTargetTextureView with FULL360_SPLIT and the production
rectangles, 1600 × 720 front/rear or 1040 × 720 turnPanes, with no verified
binding. Warm 30 frames. Schedule one buffer per 40 ms slot for 5 s using
elapsedRealtime. Compare latchedFrames and CameraPresentation.sequence
deltas with the sent count. Sample presentation via the view's SurfaceTexture
every ~2 ms, keep only adjacent sequence numbers, and take nearest-rank p95
of the 124 atMs differences. Read takeMaxSwapNs before and after. CPU is
100 times process CPU time divided by elapsed time, including the test feeder.

The extra 489 comparison used the full overlay with simulated parked CAN,
then manual trial entry, checking the trial banner before and after measurement.
It excludes initial lookup and texture upload latency. The other rows isolate
the layout, excluding trigger and HUD work. EGL swap completion does not
measure display scanout. This replay excludes Camera2 HAL, detection,
simultaneous DVR encoding and storage, and long-run device contention.

## Next evidence

The version diff leaves DVR code unchanged. That does not exclude shared
resource pressure. The experimental lookup is only requested on manual entry.
No runtime change is justified by these samples. For an authorized stationary
bench session, first confirm fresh P, zero speed and no reverse. Identify
the actual build and complaint window, then correlate existing camdraw
screen, glFps, fps, gaps60/100, maxSwapMs and tier with camera starts,
source interruptions, DVR activity and CPU/thermal evidence. Keep normal
360, manual trial, signal and R windows separate. Use existing traces or
HIL inputs for signal and R. Collect timestamped frame intervals for p95
when available. Aggregate gap counters alone cannot reconstruct it.
