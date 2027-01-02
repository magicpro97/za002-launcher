# Parked calibration evidence

## Paired launcher reference

Goal (EBS-COR-01, RES-01): reproduce the launcher's surround layer from the exact archived pixels even when the UI is closed. Do not read the screen, open another camera, change controls, infer vehicle geometry or upload images. No new Android capability or permission. Only existing eligible parked captures can run the CPU pass. Reject stale, reverse, moving, unconfirmed, thermally constrained and canceled work before publication. No extra job, retry or timer.

Store surround.bmp (266×360, BGR24, 288054 bytes) in the same private ZIP using the existing 2 MiB temporary allowance. Reconstruct at half linear resolution using the 532×720 split layout, active slots and saved calibration on the existing IO job. Check cancellation every 16 rows. The reference uses nearest source samples, limited-range BT.601 and the launcher's feather masks, without the UI car or HUD. It is not an OEM top-down view or a screenshot. Old bundles remain readable. Verify placement and seams offline, compare latency, PSS and thermal load on a parked device before release.

EBS-COR-01 / RES-01. Only take a new frame on existing Camera2 YUV QUAD input, API 29+, with confirmed USB P, zero speed, no reverse and a continuous fresh second. Skip when idle without frames, moving, stale, hot, unsupported or during OEM handoff. No new camera demand, UI, controls, projection, networking or recording changes. Never calibrate from guesses.

Publish at most once per confirmed park generation per process, including startup in P. Copy at most three bounded planes on the reader thread. One asynchronous IO job, no queue, no image retained. Revalidate generation, freshness, camera and config before publication. Drop an interrupted or failed attempt. No secret, location or audio fields. Existing housekeeping and read/write admission remove expired data. Physical cleanup can lag when Android suspends work. Never serve expired files.

Use authenticated launcher SSH only. Run ls quad then cat quad/<listed-name> with binary output redirection. Extract frame.i420 and metadata.json. View with ffplay -f rawvideo -pixel_format yuv420p -video_size 1280x720 frame.i420 (use actual metadata size). This is raw full mosaic input, not the launcher overlay or ivicar output. Compare stationary matching scenes with OEM DVR when available.

Before release on VF3 compare frame cadence, memory and temperature with baseline, check DVR continuity, reverse priority, startup in P, stale CAN, repark, expiry and interrupted writes over 10 hours. No on-car proof from JVM tests.

The current camera session and effective map must still match at publication. Duplicate plane buffers independently of the downstream detector, at most 3 MiB copied, plus 1,382,400 packed bytes and bounded ZIP buffers. A 2 second settings timeout, normal thermal tier and 32 MiB free-space floor limit optional work. A canceled or failed attempt may retry once after at least one second. A published bundle closes that parking generation. Each bundle is under 1.8 MB with a SHA-256 filename checked on read. The private no-backup folder exposes only the newest three to authenticated ls/cat, with a strict 24 hour read cutoff and daily physical cleanup plus pruning on access. Android may defer the daily job.

Offline check on the archived VF3 m_c DVR frame converted with FFmpeg to yuv420p reproduced all 1,382,400 input bytes via packI420. This verifies packing, not live camera capability, registration or DVR continuity. The host SSH test exercises command dispatch and byte recovery, not a physical SSH connection to the new build.

## Review corrections for PR 58

EBS-COR-01. Vf3UsbCan stamps USB observations with elapsedRealtime. Accept only Camera2 SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME. Missing or unknown timestamp source disables this optional capture. The image timestamp must be positive, from the configured session, no later than drain, less than 500 ms old and at least one second into the current continuous P interval. DrivingLock resets that interval on unconfirmed P, motion or a CAN gap of 500 ms or more. Thus newer CAN observed before drain cannot qualify an earlier exposure. Reject before claiming, recheck session and continuous park at commit. A bounded retry handles cancellation. The physical ZA002 timestamp capability remains unverified.

EBS-RES-01. Require 32 MiB free plus 2 MiB before opening the temporary archive, including I420, BMP, metadata, ZIP framing and allocation rounding. Recheck the free floor after close before rename. A failed reservation leaves no new file. Host regressions include exposure at 980 ms drained at 1010 ms, previous session, unknown clock, fresh CAN after gap, canceled publication and a 32 MiB + 4 KiB filesystem.
