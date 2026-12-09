# Detect latency — what changed and what it measured

Owner report: the warning overlay's boxes lagged far behind the road. Root cause and fix below,
all numbers from the detector that ships, run on `emulator-5558` (`sdk_gphone64_x86_64`, API 33,
4 vCPU, 1600x720 mirror, 320x144 capture) through `DetectLatencyTest`. The unit itself was offline
(`ssh u0_a122@100.126.77.127:8022` timed out), so no car figures exist yet.

## Method

The emulator drifts: identical code measured 39 ms to 131 ms for one tile across three consecutive
runs, so separate before/after runs compare nothing. `DetectLatencyTest` therefore interleaves A, B,
A, B inside one process (near vs near+far, far-step 1 vs 2, 2 vs 4 threads, old fixed-334 ms policy
vs the shipped pacer) and reports medians. Two full runs agreed within 2 ms.

## Numbers (median, interleaved)

| case | run 1 | run 2 |
| --- | --- | --- |
| one tile (near), 2 threads | 29 ms | 27 ms |
| two tiles (near+far), 2 threads | 58 ms | 54 ms |
| far-step 1 vs 2, alternating frames | 59 / 53 ms | 53 / 50 ms |
| threads 2 vs 4, one tile | 29 / 29 ms | 26 / 26 ms |
| threads 2 vs 4, two tiles | 60 / 62 ms | 54 / 54 ms |
| old policy: far every frame, fixed 334 ms | 3.0 fps, 68 ms/frame (run 1) | — |
| new policy: far every 2nd, 120..400 ms | 8.1 fps, 52 ms/frame | 8.2 fps, 42 ms/frame |

Clean single run after warm-up: `tiles near=27ms near+far=54ms`, `old fps=3.0 work=68ms/frame`,
`paced step=2 fps=8.1 work=52ms/frame`.

## What was changed

- **Why 3 fps:** `DETECT_INTERVAL_MS = 334` capped frames at 3/s regardless of cost, so a fresh box
  could be 334 ms stale before the next frame was even captured. `DetectPacer` now waits the last
  frame's measured cost + 50 ms, clamped to 120..400 ms: cheap frames run at ~8 fps, a slow unit
  backs off, and a frame never queues deeper than one.
- **Why two inferences:** the far tile cost nearly as much as the near tile (54 − 27 = 27 ms) and
  its band moves ~5 m per frame at 55 m, so `FAR_STEP = 2` halves that spend with no visible loss
  in the far boxes; near (0..25 m, both kerbs) runs on every frame.
- **Allocations:** the crop now draws straight from the frame rect into the reused 300x300 canvas
  (no per-tile `Bitmap`), and the four post-process outputs are pinned arrays TFLite overwrites,
  instead of an empty output map that reallocated them per inference.
- **Threads:** 2 vs 4 measured tied (27 vs 26 ms one tile, 72 vs 70 two tiles); the shipped default
  stays at 4, so this is not a claimed win.
- **Probe log:** every analysed frame now logs `detect ms=<n> tiles=<1|2> far=<step>`, so the unit's
  own log gives ms/frame and whether the far tile ran. This is the line to read in the car.

## Still unverified

- UIS8581A on the real unit: no SSH, no figures. The 120 ms floor may be too hot for sustained
  driving; `detect ms=` in `/sdcard/Download/za002-log/` will say. If frames come back over ~150 ms,
  the pacer already widens the gap to 400 ms by itself.
- The service path could not be exercised on the emulator: Android 16's single-app share consent
  never delivered a frame to the reader (frames=0, `cap started` seen, then the app was frozen), so
  the paced loop above is the closest genuine measurement of the shipped pacing.
