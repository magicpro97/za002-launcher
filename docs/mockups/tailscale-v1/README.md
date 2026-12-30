# ZA002 — Tailscale v1 (approved visual, implementation pending)

Owner Ngô Thế Linh approved the [combined day/night mock](za002-tailscale-v1.png) at 2026-12-30T14:48:35+07:00. The [approval record](approval.json) binds the 208,300-byte image, [HTML source](za002-tailscale-v1.html) and this scope to base `21d300ee719c5c872f828d03b3d4cd11c4f733b4`.

Orca item 69 “ZA002 Launcher: tất cả việc cần thử và sửa trên xe”

- Attachment e2245 — `tailscale-mock-21d300ee.png`
- Question e2246 — “Anh duyệt bản vẽ giao diện Tailscale trong Cài đặt Launcher này chứ?”
- Owner e2248 — “Duyệt bản vẽ này, làm tiếp PR tài liệu rồi code và build bản mới”

## Scope and UX

- 1 row in `LauncherSettingsDialog` right column (`Hệ thống & Kết nối`) for "Tự động bật Tailscale" (default On; toggle touch target `68 × 64 dp`) + "Kết nối ngay" (`156 × 64 dp`, `≥ 16 dp` spacing; manual connect allowed even when auto-connect is Off when conditions are met; never disconnects VPN).
- No HOME layout changes.

The two controls separate a saved preference from a one-time request. [HomeScreen](../../../app/src/main/java/com/magicpro97/za002launcher/ui/HomeScreen.kt#L308) already hosts the [settings dialog](../../../app/src/main/java/com/magicpro97/za002launcher/ui/LauncherSettingsDialog.kt#L108). Both panels illustrate 1600×720 mdpi. Example labels do not establish a live connection.

## Driver state and interruption matrix

| State | Settings and pending actions |
|---|---|
| Confirmed `P`, speed `0`, fresh CAN, not reversing | allow toggle and connect; re-check immediately on tap; button bypasses cooldown with double-tap guard; Back closes. |
| Stopped outside `P` | lock settings, cancel unsent action. |
| Driving | hide control row, do not steal focus. |
| Reverse (`R`) | OEM camera priority; do not cover view or open apps. |
| Missing/stale/conflicting CAN | lock immediately; do not auto-retry when fresh data arrives. |

Apply `DrivingLock` / `DrivingState` throughout the open dialog and at execution. Discard unsent actions on loss of authorization. The cooldown exception never bypasses safety or capability checks.

## Capability and status

Real status labels only: `Chưa cài` · `Đã kết nối VPN` · `Đang ngắt` · `Không có Internet` · `Không xác định`. Enable "Kết nối ngay" only when installed, non-VPN internet is present, confirmed no VPN, and a valid dispatch path exists. Existing VPN does not confirm Tailscale identity. No permission dialogs or prompts.

On API 29 and each supported ROM, verify these conditions independently with authorized read-only evidence. Missing access or ambiguous state disables dispatch. A sent request alone cannot establish success. See [capability-first](../../engineering/capability-first.md).

## Acceptance and evidence

This documentation adds no runtime owner, listener, timer or network operation. Approval covers the illustrated row and interactions only. The [mock-first procedure](../../engineering/review-fix-loop.md#mock-first-ui-change) requires this record to merge before implementation.

- EBS-COR-01 — Test each missing prerequisite, unknown VPN identity, revoked access, repeated taps, manual use with auto-connect off and transitions while settings are open. Verify zero unauthorized dispatches or replay.
- EBS-UX-01/02 — Verify day/night labels, touch bounds, spacing, Back, focus and OEM priority on API 29 and an authorized stationary bench. Physical reach, ROM support and runtime performance remain unverified.
