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

**Corrected 2026-12-27:** the map names the right quadrants, but its 270° and 90° only lay the side pictures along
the body on screen. The camera delivers them upright, like the DVR. `QuadCameraConfig.analysisMapping` now feeds the
detector 0°; the `upright=1` runs below are what the car needed.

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

## Item 46 · continuous replay

Use FFmpeg to decode each VF3 stream to raw 1280×720 yuv420p with
`-fps_mode passthrough -pix_fmt yuv420p -f rawvideo`. Place 13.yuv and
18.yuv in Android/data/com.magicpro97.za002launcher/files under /sdcard.
Run VideoReplayTest with instrumentation argument vf3=1. Repeat with
upright=1 for zero rotation on the DVR sides. Copy files/result after each run.
The default matches the logged F0/0 B1/0 L2/270 R3/90. The all pass runs
each view on every frame. Paced simulates 240 ms compute and 30 km/h.
Idle simulates the already-active 1200 ms zero-speed interval. Both use
the scheduler without turn signals. Timestamps advance by video PTS steps
of 40 ms. No static skip, thermal suspension, reverse handoff or CAN replay.

The 35 m band uses 82 analysis pixels. The old 21 analysis pixel minimum
required 76.8 model pixels on this tile. It now requires 21 model pixels
(5.74 analysis pixels). Near needs 19.74 analysis pixels. The /f or /n
suffix on samples gives far or near and model dimensions after clipping.
For native upright F0 the far centre moves from y=100 to y=60. Small far
hits retain distance levels but skip TTC extrapolation. Full-frame and
hood rejection remain. Camera2 samples the configured quadrant into the upright analysis
bitmap once. L2 at 0/270 and R3 at 0/90 without flips use three overlapping
near tiles at x=[19,199), [70,250) and [121,301), y=[0,108). This retains the DVR
zoom scale while covering both ends of the road strip. Other slots keep the
fallback crop. Three side tiles report includeFar=false. Check inference
latency, pacer and missed encounters on the head unit with the owner map.
The diagnostic tiles/includeFar fields describe the last inference only.
Use the FRONT frames/far counters for the whole window.

The two local truncated streams have 96 and 98 decoded frames. At 35 m
the daytime FRONT baseline rejected 305 of 313 post-NMS candidates as
SMALL. Correcting units alone introduced glare alerts. With the crop and
geometry changes 42 frames have hits and 82 have tracks, with no orange/red
daytime FRONT levels. At idle only two FRONT ticks fit and neither confirms
a daytime track. The nighttime front vehicle tracks on all 98 frames both
before and after. These clips cannot establish the cause of every live miss.

Run VideoReplayTest with instrumentation arguments -e vf3 1 -e upright 1
on the upright DVR streams. On every LEFT and RIGHT tick in the all-frame
pass it also constructs a portrait quadrant by inverse rotation of the
320x180 grid of 2x2 I420 blocks. The block layout preserves the YUV
sampler's top-left sample phase. QuadCameraConfig and Camera2Yuv must
recover identical ARGB pixels and FrameDetector must return identical
warnings using the vehicle slots. This synthetic check does not measure
the real sensor's rescaling, driver orientation, or scheduler latency.
