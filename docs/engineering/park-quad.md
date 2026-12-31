# Parked calibration evidence

EBS-COR-01 / RES-01. Only take a new frame on existing Camera2 YUV QUAD input, API 29+, with confirmed USB P, zero speed, no reverse and a continuous fresh second. Skip when idle without frames, moving, stale, hot, unsupported or during OEM handoff. No new camera demand, UI, controls, projection, networking or recording changes. Never calibrate from guesses.

Capture once per confirmed park generation per process, including startup in P. Copy at most three bounded planes on the reader thread. One asynchronous IO job, no queue, no image retained. Revalidate generation, freshness, camera and config before publication. Drop an interrupted or failed attempt. No secret, location or audio fields. Existing housekeeping and read/write admission remove expired data. Physical cleanup can lag when Android suspends work. Never serve expired files.

Use authenticated launcher SSH only. Run ls quad then cat quad/<listed-name> with binary output redirection. Extract frame.i420 and metadata.json. View with ffplay -f rawvideo -pixel_format yuv420p -video_size 1280x720 frame.i420 (use actual metadata size). This is raw full mosaic input, not the launcher overlay or ivicar output. Compare stationary matching scenes with OEM DVR when available.

Before release on VF3 compare frame cadence, memory and temperature with baseline, check DVR continuity, reverse priority, startup in P, stale CAN, repark, expiry and interrupted writes over 10 hours. No on-car proof from JVM tests.

The current camera session and effective map must still match at publication. Duplicate plane buffers independently of the downstream detector, at most 3 MiB copied, plus 1,382,400 packed bytes and bounded ZIP buffers. A 2 second settings timeout, normal thermal tier and 32 MiB free-space floor limit optional work. No retry until the next confirmed park. Each bundle is under 1.5 MB with a SHA-256 filename checked on read. The private no-backup folder exposes only the newest three to authenticated ls/cat, with a strict 24 hour read cutoff and daily physical cleanup plus pruning on access. Android may defer the daily job.

Offline check on the archived VF3 m_c DVR frame converted with FFmpeg to yuv420p reproduced all 1,382,400 input bytes via packI420. This verifies packing, not live camera capability, registration or DVR continuity. The host SSH test exercises command dispatch and byte recovery, not a physical SSH connection to the new build.
