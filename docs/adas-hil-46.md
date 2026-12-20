# Item 46 · Reading the four-camera heartbeat

Each 10 s `ssd` window reports frames/far tiles, peak finite CAR or TRUCK score
in truncated percent, then finite outputs / supported classes / score passes /
after cross-tile NMS / geometry passes. Drops count the first failing check in
SMALL/LARGE/EDGE/CURB order. These counts precede tracking. `reject` samples
the highest-scoring rejected car or truck after NMS. `kept` samples the
highest-scoring survivor of any class. Neither sample represents every frame.

`live=N:#IDmMISSES=CLASSpercent@x,y,WxH` samples the first two of N tracks
at heartbeat time, including held tracks, even with no new inference (`-`).
IDs are local to each camera. Coordinates are rounded pixels in the upright
320×180 analysis frame. Filtering uses unrounded values after undoing padding
and scale. `detect objs` sums the latest four track lists. `ids` counts only
FRONT IDs issued. Secondary cameras confirm on one hit at ≥34%, hold for
2.8 s on misses and clear stale lists after 5.6 s.

## 2026-12-20 · b7a95f7

From 14:17:23 through 14:19:03 UTC (11 heartbeats), FRONT had 263 score
passes, 206 after NMS, 203 small, one large and two kept. LEFT had zero
score passes. RIGHT kept six, all in windows with vehicle peaks ≤20%.
Only person or bicycle/motorcycle could pass 50% there. REAR lost four
small and seven large. At 14:17:33, 14:18:23 and 14:19:03, objs=1 coincided
with RIGHT passes. A pair of RIGHT passes within the 14:17:43 window and
zero objects at its end are compatible with expiry. Exact classes, positions
and expiry times cannot be recovered. At 14:22:03 LEFT reached 51% and
the sole score pass failed LARGE.

The active map F0/0°, rear1/0°, L2/270°, R3/90° matches the quadrant
contents in Dec 19 OEM footage. Camera2 sampling and heartbeat use the same
CameraMap. The side ROI covers x=6–94%, y=0–80% after rotation and resampling
to 320×180. The 282×144 crop is letterboxed to 300². Low vehicle peaks
occur before geometry. A close vehicle can also exceed 55% of the full frame.

Offline check with bundled SSD on Dec 19 normal TS frames 0, 15 and 30
(OpenCV RGB resize, same near crops, rotations, black padding and uint8 LUT,
LiteRT CPU, approximate Android sampling). At 18-40-37 the visible FRONT
car scored ~63–68%, first box ~76×48. At 13-44-34 the LEFT view with
ego shadow yielded a near-full-frame car at ~43–49%, below threshold.
Neither clip reproduces the reported false alert. Keep policy unchanged.
For the next run, pair UTC times and camera with video of a shadow alone
and a passing vehicle, including 10 s either side. Compare reject, kept
and live with the visible object before tuning thresholds.
