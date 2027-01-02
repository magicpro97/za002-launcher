# Camera stage measurements

Goal: distinguish capture callbacks, OES, GL swaps and TextureView updates
during visible camera windows. No recording, control or calibration change.
P, idle, moving, signal and R retain existing behavior. Stale, unavailable,
hidden and interrupted sources never gain permission from diagnostics.

The Camera2 callback and GL thread own separate single-writer counters per
session. Each visible view reads cumulative histograms independently at its
first update and the existing 30 s tick, switch or close. No new job, timer,
retry, IO or per-frame allocation. Fixed bins and bounded target count.
Measure process CPU only at boundaries. Reuse thermal tier and bounded
AppLog. No extra background demand in reduced or suspended modes.
Check dropped callbacks, redraws, overlapping targets, session replacement
and idle gaps. Short video replays cannot certify physical hardware.

## Reading camdraw

session is Camera2 configuration start in elapsed realtime ns. The test
surface uses its stream start. screen adds /trial only to the requested
experimental view. R retains the existing label. tier is the policy tier at
flush. cpuMs is process-wide CPU time across cores over the window and
includes unrelated app work. elapsedMs is monotonic duration in milliseconds
to three decimals. short=true marks windows under one second, including
brief reverse views. Keep these for transition diagnostics only. Exclude
them from throughput and CPU comparisons. For longer stable windows divide
cpuMs by elapsedMs for core equivalents, never by rounded seconds.

capture counts onCaptureStarted callbacks, oes counts advancing timestamps
after updateTexImage. Both describe the whole session and can overlap
across targets. unique counts successful swaps with a new source serial,
including fallback. redraw counts other frame-backed swaps. Neither proves
physical scanout. fps remains TextureView updates. winFps includes window
draws without a new image. glFps counts successful frame-backed swaps
including redraws. Both glFps and maxSwapMs read the session and target
bound at the first TextureView update. The peak covers EGL swap duration
since the last flush of that target within the session, including startup
before the first view callback. If B swaps before A's watchdog closes A,
A still reads only its own counts and peak. Opening B does not reset its
peak. The engine-wide presentation counters are not used for these logs.
P95 fields use nearest rank on millisecond bins, floored, 128+ for overflow
and na without samples. swapP95 measures duration, other P95s measure gaps.
Missing Camera2 callbacks in synthetic replay are expected.

A view starts counting after the first TextureView update. No first image
means no summary. Read cursors are independent, with no producer locks.
A concurrent event near a boundary may fall on either side. Gaps are
assigned at their ending event and can span a switch or idle period.
Session changes replace the counters, so old callbacks cannot enter the
next session. Counts cannot establish exact losses or identify the cause
of a stall. The five GL targets plus two input histograms use 12 × 130
longs per session. Each view uses 11 × 130 longs for snapshots and TV.
No frames, sound, addresses or identifiers are included. Compare identical
replays and stationary hardware traces before making performance claims.
