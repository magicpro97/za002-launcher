# Camera cadence diagnostics · camdraw-v1

The owner approved the [ten 1600 × 720 day/night views and state matrix](mock.html) in Orca item 69. The attachment in e2635 is preserved byte for byte. The owner answered e2636 with “Duyệt toàn bộ” in e2638 at 2027-01-02T08:15:26.411+07:00. See [approval.json](approval.json) for the digest and scope.

The shared camera view is where texture updates and changes of angle or session can be observed. The approved change adds diagnostic counters to the application log to help investigate stutter across HOME, 360, indicators, reverse and calibration. It adds no image or audio recording, permissions, visible metrics, notifications or controls. The same synthetic views illustrate both states. Approval makes no claim about the cause of stutter, device performance or calibration accuracy.

| State | Existing behavior to preserve |
| --- | --- |
| Parked | Manual front 360 preview requires stable P for at least one second, zero speed, CAN age below 500 ms, valid source and no reverse or indicator. Keep the 200 × 64 dp entry, 133 × 80 dp angle targets and 216 × 64 dp exit. |
| Idling outside P or unstable P | Hide and cancel the trial. Keep normal HOME and camera behavior. |
| Moving or indicating | Cancel the trial and retain the actual view and priority. |
| Reverse or OEM takeover | Cancel immediately and preserve OEM/reverse priority, real rear view, HUD and guides. |
| Stale CAN, missing source, session interruption or lost video | Keep existing warnings and fallback. Do not restart the trial automatically. Keep focus, Back and close behavior. |

This record covers diagnostics only. Implementation requires a separate branch from main after this record merges, independent review and CI. It grants no permission to install on a vehicle.
