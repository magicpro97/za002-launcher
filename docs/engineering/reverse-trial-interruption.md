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
