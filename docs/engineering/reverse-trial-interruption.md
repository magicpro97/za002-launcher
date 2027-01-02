# Reverse interruption of a parked preview

## P1 · EBS-COR-01 · HOLD

In an attached FULL360 window, a gear event reset the split layout without directly revoking the trial. Even after coordinator cancellation the old GL specification stayed in the texture until a HUD traversal. A successful swap or an absent trial token does not imply that the enclosing Android window has presented rear pixels.

The coordinator retains OEM handoff, demand and window ownership. The attached view revokes the trial on R, clears editing state, and waits for an explicit internal REAR route before selecting rear and submitting the normal split specification to the existing target without waiting for HUD drawing. It uses the same pane builder and the existing specification equality check. Repeated R calls cannot recreate the trial. There is no new stream, thread, timer, permission, cache or retry. During an eligible manual trial only, the existing speed chip is measured without placement to avoid first composition at R. It is placed only when reverse controls require it. Cancellation removes preparation and preserves existing pressure, source, gear and CAN gates.

The approved park-sync-v1 matrix applies unchanged. Fresh stable P and zero speed permit manual entry. Idle, movement, stale or conflicting state revoke entry. R takes precedence. The existing OEM route may remove the window. Return to P never restores trial without another manual selection.

## Reproduction and limits

The JVM regression publishes R before angle routing from every view and angle. An initial prototype forced the camera angle on gear alone. The regression rejected that behavior. The final test requires the gear event to preserve routing authority and covers both orders. Debug SIM used API 33 x86_64 SwiftShader, four vCPUs, 1600 × 720 overlay and synthetic QUAD. Both builds use the same test APK. The baseline v489 source tree under app/src/main is identical to main 2c2c3549. The final trace buffer was collected for 23 seconds instead of 17.2 seconds to avoid truncating slow starts. Test timing was unchanged. Each test starts a fresh process without prewarming the driver cache explicitly. C uses the app coordinator with a simulated gear and bridge. P posts an explicit rear command on main. Twelve CPU workers run for two seconds starting approximately 40 ms before simulated R. The unchanged first interrupted assertion follows three posts at 70 ms intervals. Stress delays the feeder too.

The test encodes three distinct colors in the rear quadrant. A grey right pane means no marked rear image at the sample. A missing trial tint alone is insufficient. The first matching OnDraw and commit callback bound application work. SurfaceFlinger FrameTimeline matches that window frame by token, without identifying a physical display fence or proving that it contains a particular camera serial. No later read counts as a pass.

## Cold runs, milliseconds relative to simulated R

| Variant | Path | REAR observation | Stop observed | First draw without trial | Commit callback | First read end | SF end | Trial tint |
|---|---|---:|---:|---:|---:|---:|---:|---|
| Base | C1 | 34 | 45 | 487 | 1462 | 1377 | unavailable | gone |
| Base | C2 | 6 | 5 | 380 | 1996 | 1885 | 1806 | gone |
| Base | P1 | 2128 | 12 | 2059 | 2527 | 2199 | 2218 | present |
| Base | P2 | 554 | 19 | 2124 | 2741 | 2368 | 2714 | present |
| Forced prototype | C1 | 8 | 41 | 149 | 2020 | 1833 | 1544 | gone |
| Forced prototype | C2 | 13 | 1653 | 386 | 2011 | 701 | 1663 | present |
| Forced prototype | P1 | 20 | 287 | 67 | 2086 | 2109 | 2076 | gone |
| Forced prototype | P2 | 6 | 191 | 56 | 2089 | 2113 | 2082 | gone |
| Final | C1 | 36 | 1657 | 310 | 1958 | 2153 | 1319 | gone |
| Final | P1 | 295 | 198 | 615 | 2304 | 1686 | 2300 | present |
| Final | P2 | 1203 | 451 | 73 | 2018 | 1856 | 1168 | gone |

Final C2 failed parked eligibility before the trial. It supplies no reverse observation. The final C1 right pane sampled the signal mask color. Both proxy right panes were grey. None showed a marked rear serial at first read. In P2, the no-trial frame preceded the proxy command. The table cannot certify rear presentation. No inference about true stop latency follows from C1's descheduled sampler.

Unmodified CameraGlEngineInstrumentationTest with parkProof on the emulator passed 6/6 on v489. The forced prototype failed at front on the initial boot and at interrupted on the settled comparison. The final build passed five methods and failed parkedTrialOes at night-angle3 before R. The night capture showed the regular front view, not the trial. The cause of this exit is unknown. Keep the eligibility guards and the original assertion.

The sampled stop and callback timestamps can lag the actual events under scheduler contention. Base C1 trace ended before R. All other paired traces confirm 12 workers running within the first 600 ms. In a separate intermediate build with early submit only, both proxy attempts and one coordinator attempt missed the first assertion. A second coordinator attempt failed trial setup before R. All failures were retained.

**Unresolved.** All eight base and forced-prototype first samples lacked a marked rear serial, including the three forced prototype samples without trial tint. On forced prototype C2, RenderThread spent 1,001 ms runnable and only 20 ms executing in the matched draw. The first read ended before its display frame. No token or GL swap can invalidate an already presented Android window retroactively. This is a partial mitigation. The small sample does not establish a reliable improvement or a regression rate. Keep both this change and PR 71 on HOLD.

Before release, verify priority and the complete handoff on an authorized stationary bench with OEM routing, camera source serial through TextureView to the hardware present fence, stale CAN, thermal and memory pressure, repeated transitions and no automatic trial restart. Do not infer physical timing from the emulator. Reverting this isolated change restores the prior behavior.

## Clear-only regression and trace identity

An EGL swap may submit a clear after a trial is revoked. On d1b00d6c the dedicated two-source regression observed an OES presentation (sequence 1) for such a clear. The GL owner now excludes revoked, empty and placeholder-only draws from camera presentations, unique source consumption and camera counters. It removes the target freshness sample after a clear. The next actual draw may consume the last latched source even without a further post. No new producer, sensor access, window, blocking wait or retry was added.

The existing per-window camera sample carries the target lifetime, render specification revision, source serial, OES timestamp and swap bounds. A new target gets a distinct identity. Size or specification changes advance its route revision. Redraws cannot extend the freshness of an already consumed source. A trial publishes cancellation before recording one diagnostic snapshot of observed state and CAN/OES ages. It holds no additional images or frame history.

In local instrumentation, match source post intervals to sensor timestamps and unique swaps. Correlate the TextureView buffer timestamp with a swap interval only when it falls inside that interval on a compatible clock. Associate the view update with the enclosing draw and window FrameTimeline token. Unmatched or skipped callbacks remain unknown. Only the marked pixels in the first sample count as visual proof. None of the software callbacks establishes physical scanout.

## Paired width isolation (1040→1600 vs keep 1600)

Paired interleaved runs on `c004a037` (same `PairedWidthTest` APK, `za002_ref33` API 33 x86_64 SwiftShader, 4 vCPUs, 1600×720 overlay inside 1600×900 mdpi display, `flags=00`, `Launcher3` focused, `data_loss=0` across all 16 Perfetto traces) isolated `resize 1040→1600` (`side=true`) against `keep 1600` (`side=false`) under quiet (`cpu=0`) and 12-worker (`cpu=12`) load with identical reverse signal and three 70 ms source posts:

1. **TextureView invalidation (`keep 1600` vs `resize`):** On `c004a037`, `0/4` `keep 1600` runs (`baseqH1`, `baseqH2`, `baselH1`, `baselH2`) executed `SurfaceTexture.updateTexImage()` during `draw 1`'s `RenderThread::syncFrameState` (`0.06–0.10 ms`, zero `SurfaceTexture` ops), even when `camera-gl` finished `eglSwapBuffers` 5–148 ms earlier. Because `TextureView`'s `OnFrameAvailableListener` runs on the main looper, it cannot set `mUpdateLayer` while `Choreographer#doFrame` is already running `draw 1`. In `baselH1`, `draw 1` composited at +1618.8 ms (103 ms before `captureDisplay`) and presented the new reverse guides over the stale parked-trial image. By contrast, `resize 1040→1600` (`baseqR1`, `baseqR2`, `baselR2`) ran `TextureView.onSizeChanged` during `draw 1`'s layout pass, synchronously marking `mUpdateLayer` so `draw 1` latched the latest GL swap.
2. **CPU contention and first-frame shader compile:** In quiet runs, `draw 1`'s `DrawFrames` took 209–221 ms (including 50–73 ms of SwiftShader `shader_compile` + 105–122 ms `eglSwapBuffersWithDamageKHR`), finishing SF composite at +276–286 ms regardless of resize. Under `cpu=12`, 12 `yes` workers used 2275–2327 ms of CPU in `[R..R+600 ms]`, leaving `camera-gl` runnable for 495–594 ms; whenever `camera-gl` had not completed a swap before `syncFrameState` (`baselR1`, `candlR2`), no `TextureView` invalidation could latch a new buffer.
3. **Serial attribution (`onSurfaceTextureUpdated` off-by-one):** `TextureView.onSurfaceTextureUpdated` fires on the main thread during `draw()` before `RenderThread::syncFrameState` calls `updateTexImage()`, so `texture.timestamp` observed in `draw N` belongs to `draw N-1`'s latch. In `baseqR2`, `draw 1`'s `syncFrameState` (+48.6–53.7 ms) latched source 1 (`swap 74`, composited at +276.4 ms and captured as `FF1437DC` at +281.1 ms), while `tv ts` only reported that timestamp at `draw 3` (+262.6 ms). Route-change redraws of an already-consumed OES serial also swap without rewriting `CameraPresentation` (preserving freshness invariants), so their buffer timestamps can fall outside the first swap interval.

### Minimal local fix and paired verification

Without forcing any window resize or changing OEM/R priority, `CameraTargetTextureView.setRenderSpec` now refreshes its existing `TextureLayer` on route/trial/reverse/layout transitions (`shouldRefreshTextureLayer`, verified by `CameraGlTextureViewTest`) by toggling and immediately restoring `isOpaque`, and `CameraGlEngine.redraw` skips `draw(target)` when a trial is already revoked before clearing to `bgArgb` (retaining the post-draw revocation check and clear-exclusion freshness contract).

| Run | Mode | CPU | `draw 1` `syncFrameState` | `draw 1` latched | `draw 1` SF end (ms) | `captureDisplay` (ms) | First tint | First right pixel |
|---|---|---:|---:|---|---:|---|---|---|
| `baseqH1` | keep 1600 | 0 | 0.07 ms | no | 277.9 | 260.7..264.0 | present | stale `070c17` |
| `baseqH2` | keep 1600 | 0 | 0.06 ms | no | 285.2 | 265.6..267.7 | present | stale `070c17` |
| `baseqR1` | 1040→1600 | 0 | 29.51 ms | yes | 280.6 | 288.1..290.2 | gone | serial 1 (`ff1437dc`) |
| `baseqR2` | 1040→1600 | 0 | 5.14 ms | yes | 276.4 | 281.1..284.2 | gone | serial 1 (`ff1437dc`) |
| `baselH1` | keep 1600 | 12 | 0.10 ms | no | 1618.8 | 1722.1..1731.2 | gone | stale `070c17` |
| `baselH2` | keep 1600 | 12 | 0.09 ms | no | 1302.8 | 1296.2..1297.9 | gone | stale `070c17` |
| `baselR1` | 1040→1600 | 12 | 0.33 ms | no | 1274.2 | 1826.6..1829.5 | gone | unmarked `ff666666` |
| `baselR2` | 1040→1600 | 12 | 79.78 ms | yes | 2155.7 | 2167.5..2171.1 | gone | unmarked rear (`ff5e6062`) |
| `candqH1` | keep 1600 | 0 | 1.71 ms | yes | 342.2 | 355.7..358.6 | gone | cleared `070c17` |
| `candqH2` | keep 1600 | 0 | 1.87 ms | yes | 291.9 | 275.5..277.2 | present | stale `070c17` |
| `candqR1` | 1040→1600 | 0 | 5.49 ms | yes | 310.4 | 311.2..313.7 | gone | serial 1 (`ff1437dc`) |
| `candqR2` | 1040→1600 | 0 | 8.46 ms | yes | 282.0 | 289.1..293.0 | gone | serial 1 (`ff1437dc`) |
| `candlH1` | keep 1600 | 12 | 40.32 ms | yes | 1852.3 | 2001.0..2003.5 | gone | cleared `070c17` |
| `candlH2` | keep 1600 | 12 | 29.20 ms | yes | 1571.4 | 1782.0..1783.8 | gone | serial 1 (`ff1437dc`) |
| `candlR1` | 1040→1600 | 12 | 1.10 ms | yes | 2191.2 | 2171.9..2174.4 | present | stale `070c17` |
| `candlR2` | 1040→1600 | 12 | 0.27 ms | no | 2144.9 | 2151.1..2153.7 | gone | unmarked `ff666666` |

On the candidate, `4/4` `keep 1600` runs latched in `draw 1` (`candlH2` presented rear serial 1 on the first read under 12-worker load; `candqH1` and `candlH1` presented the cleanly cleared revoked buffer instead of the stale parked-trial image; `candqH2` latched source 1 in `draw 1` before `captureDisplay` landed 14.7 ms ahead of SF composite). Unmodified `CameraGlEngineInstrumentationTest` with `parkProof=true` passed 7/7.

**Limits.** Toggling `isOpaque` relies on AOSP `TextureView.setOpaque` calling `updateLayerAndInvalidate` (API 14–36); if a ROM omits that side effect it degrades safely to prior behavior without crashing or altering opacity. This fix does not remove SwiftShader first-frame shader compilation (~200 ms) or 12-worker CPU starvation, and emulator traces do not prove ZA002 API 29 Mali/OEM routing, hardware present fences, or physical scanout. Keep PR 73 and PR 71 on HOLD pending physical stationary bench verification.
