# Parked multi-scene preview

Design at base 0c7b3758, [approved states and controls](../mockups/park-sync-v1/mock.md).
Goal is visual comparison of one experimental QUAD estimate. No ranging, verification,
persistent selection, vehicle control, historical underbody or changes to the main camera.
All four live layouts share the same left pass. Real use requires the existing independently
verified session binding. There is no trusted installation provider in this change, so
normal operation retains the legacy fallback.

Only the manually opened front split at 1600 × 720 mdpi may enter. Require Camera2
realtime timestamps, live full uncropped OES 1280 × 720 and the exact trial tile map.
Unknown capability or stale data disables the trial on API 29+ regardless of device name.
Keep USB park continuity and a separate quiet interval so a brief indicator or hazard
cannot be lost to conflation. Recheck at input, preparation, drawing and expiry.

Each OES latch validates its own timestamp before rendering. A regression,
duplicate, unsupported frame, future timestamp or age of 500 ms or more
revokes the trial. A GL-owned generation also invalidates in-progress lookup
work across rapid recovery. Only a new manual entry can resume. A redraw
without a latch reads the same timestamp and never extends its deadline.
The camera presentation epoch, normal frame counters and fallback stay separate.

One attached view owns one cancellable lookup on Default, no retries or queue.
One 266 × 360 RGBA table (383040 bytes) and one corresponding GL texture during
preview. The existing GL thread owns upload and cleanup. No new camera demand,
frame producer, polling loop, retention of recordings or permissions. Stop on loss
of eligibility, resource pressure, teardown, source change or failure. Resume only by
new deliberate action. Existing reverse/OEM handling has priority. Verify boundaries
with host tests and exercise all four views day/night and interruption on a stationary
bench. Physical accuracy, GL driver behavior, latency, thermal and soak remain unproven.

## Reproduction and limits

The experimental coefficients use an offline fit of 12 painted lines and four paired
points across two QUAD scenes and a DVR frame. Relative units only. On seven other
hand-selected points the median/max disagreement on the 600 × 900 diagnostic grid
was 32.3/44.3 px. Three paint corners degraded versus the single-scene fit. Eleven
parameters reached bounds. Neither the synthetic emulator chart nor this fit proves
distances or per-vehicle compatibility. No raw field captures are included.

Run ParkPreviewTest, Stock360HandoverTest and the existing camera tests. For the
dedicated mdpi emulator, put a synthetic 1280 × 720 QUAD in debug files/quad.png
and run CameraGlEngineInstrumentationTest#parkedTrialOes with parkProof=true.
Allow space for the emulator status and navigation bars outside the 1600 × 720
overlay. The fixture feeds Camera2-style OES via a Surface and simulated CAN, selects
all four angles, lets the 500 ms deadline expire, checks repark, exits by touch and
simulates MCU reverse followed by coordinator routing. It writes sync-*.png to debug
files only. The emulator checks cancellation before routing, then checks red and
green guide bars in the rear pane and their removal on return. This does not
exercise OEM routing or measure handoff latency. No screenshots are generated
in the production path.

Verified all-layout coverage must be declared by an independent session provider.
Legacy front-only bindings retain reverse fallback. The trial has no GroundSession,
cannot create a verified binding, and is unavailable in the embedded fallback view.
Close the preview to restore the previous view. Revert this PR in a higher-version
build to remove it. Never install a local test APK over an owner build.
