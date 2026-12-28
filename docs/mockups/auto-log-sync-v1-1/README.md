# Automatic diagnostic-log sync — approved mock v1.1 (interrupted consent only)

[Exact owner-approved visual mock](za002-auto-log-sync-v1-1.png) was explicitly selected by
Ngô Thế Linh on 2026-12-28 at 12:58:37 +07:00. [Approval metadata](approval.json) records
the source question, selected reply, image reference and exact PNG SHA-256. This narrow
supplement leaves the original [v1 mock](../auto-log-sync-v1/README.md) and
[network v5 mock](../network-capability-v5/README.md) immutable. Merge this documentation-only
approval separately before implementation of this new state. It is not implementation, a grant,
permission to access a provider/device, deployment or evidence of remote sync.

## Rare state and UX contract

Settings > Hệ thống & Kết nối > Nhật ký chẩn đoán only. The approved day/night view covers the
rare case when a **durable consent-change transaction was interrupted or its outcome is ambiguous**,
while the previously authorized feature-owned destination/grant remains demonstrably valid.
It is not the common startup, resource wait, network wait, failed upload, picker cancellation
with a known unchanged consent, or missing/revoked grant state. Default OFF and ordinary
startup with intact committed ON authorization are unchanged from v1: the app automatically
admits new eligible work without an extra per-boot tap.

- Display `TẠM DỪNG • Log lưu trên máy`, `Thay đổi quyền chưa hoàn tất`, and honest old-grant
  status. No export while the durable guard is present; do not claim OFF, successful grant
  mutation, or remote cloud receipt while evidence is ambiguous or stale. Existing local
  logging and retention remain unchanged. The mock is a design illustration, not live status.
- Only in this state, provide `Tiếp tục khi đỗ xe` (Resume) and `Tắt & thu hồi` (OFF/revoke),
  separate targets at least 64 dp high with adequate spacing, readable EN/VI labels and
  accessibility semantics in day/night 1600×720 landscape. Before a mutation begins, these
  controls remain actionable when freshly confirmed parked; the guard blocks writers, not
  legitimate recovery/disable controls. Serialize mutations; suppress duplicate activation
  while a transaction is actually in flight.
- Resume requires a fresh explicit parked tap, revalidates the exact previously authorized
  feature-owned destination and actual persisted grant using documented read-only evidence,
  and completes a new durable unambiguous ON decision before releasing its guard. No chooser,
  new grant, new destination or automatic permission request for Resume. If this validation
  fails, use v1 missing-grant/reselect fallback on a separate explicit parked action, never
  silently acquire or assume access. Resume permits future **new** work only under all v1
  eligibility gates; it does not replay a prior ambiguous, denied or interrupted write.
- OFF/revoke requires a fresh explicit parked action. Disable/suspend writers before any
  consent or grant mutation; persist OFF and relinquish only the exact grant URI/modes owned
  by this feature, preserving overlapping or independently owned rights for other features.
  Keep the durable guard until both outcomes are verified. If persistence/revocation is
  ambiguous or incomplete, remain safely paused (including after restart), not falsely OFF.
  Preserve original local logs and user-owned remote files; no delete/overwrite, remote sharing
  change, or broad account/token/permission revocation. No revoked permission can be restored
  by Resume; fall back to v1 when no valid old grant exists.
- No settings/picker/popup, focus steal or new notification while moving, idling, reverse,
  unknown/stale/conflicting park, or under fake-park signals. Existing settings lock/close and
  OEM precedence remain authoritative. No new HOME, activity center or driving layout changes.

## Durable transaction evidence and state matrix

The implementation must establish a fail-closed guard durably **before** changing committed
consent, owned grant modes or destination; serialize against export admission and cancel active
export promptly. Commit an unambiguous final consent/ownership state before clearing the guard.
The guard is discoverable on process restart; unknown, corrupt, failed or ambiguous reads must not
be interpreted as consent. A write failure before establishing a durable guard may not initiate
any grant/consent mutation; keep current-process export suspended and report failure, not OFF or
ON success. Do not promise crash persistence of something that could not be stored. Demonstrate
that later failures after successful guard persistence preserve that guard across restart; if
storage cannot establish an authoritative state at startup, fail closed. Do not clear a guard
merely because a lifecycle event fires or a write/permission call returns without verification.

| State / transition | Controls and actual status | New export admission |
|---|---|---|
| Default OFF, no ambiguous consent | v1 OFF; explicit parked opt-in | Zero |
| Ordinary restart with committed ON, unchanged valid owned grant, no guard | v1 ON; no resume tap | Automatic fresh eligible work under v1 conditions only |
| Consent mutation requested while parked | Controls actionable at admission; serialize mutation, suspend writers before change | Zero while establishing/holding guard |
| Guard durably present; interrupted mutation/restart; old grant still valid | v1.1 paused, explicit parked Resume or OFF/revoke | Zero |
| Guard present; old grant unknown, denied, missing/revoked, ownership ambiguous | v1 paused/reselect fallback, no claim old grant valid; explicit parked action only | Zero |
| Resume tap while freshly parked; exact old grant valid; final ON durably verified | v1 ON only after guard safely cleared; no new picker | New work only if all v1 eligibility still true; no old pending write replay |
| Resume fails, park becomes stale or grant changes during recovery | Stay paused; no queued tap or false success | Zero |
| OFF/revoke requested; both durable OFF and own-mode release confirmed | v1 OFF, safely clear guard; retain local and remote files | Zero |
| OFF write or owned grant release fails/is ambiguous; restart | Guard persists, honest paused/incomplete status; no false OFF | Zero |
| Driving/idling/reverse/stale/conflicting/unknown/fake park; settings open | Existing restricted UI; cancel unfinished action if possible; no grant prompt | Zero new calls, cancel active work; no deferred action |
| Prior export interrupted or provider write outcome ambiguous | v1 failure/unconfirmed status, independent of consent guard | No replay or automatic retry of that write, including after Resume |

Use documented Android [persisted URI access](https://developer.android.com/training/data-storage/shared/documents-files#persist-permissions)
and public `ContentResolver.persistedUriPermissions` / `releasePersistableUriPermission` contracts.
A URI/grant existing in the process does not establish feature ownership: distinguish exact modes
this feature acquired from prior/shared modes, fail closed on ambiguous ownership and never release
another feature's rights. Android grants are app-scoped, not proof that revoking a mode can be
isolated without explicit ownership tracking. No active discovery writes, hidden API, privilege
bypass, extra permission request, direct provider authentication or new network adapter is approved.
The complete v1 privacy allowlist, resource caps, provider acknowledgment versus independent cloud
confirmation, fresh-park/access/network/pressure gates and no-retry rule remain unchanged.

## Evidence and acceptance (not yet performed)

SOURCE at main `df7f70a1074e4b54c3c7d84d9523882518878e66` includes approved v1 docs, not a
consent-sync runtime implementation. Existing `app/src/main/java/com/magicpro97/za002launcher/`
`ui/LauncherSettingsDialog.kt` gates settings on actual `DrivingState.PARKED` (lines 108–123),
`domain/DrivingState.kt` checks current real park freshness (lines 3–27) and `data/driving/DrivingLock.kt`
provides actual CAN state; `data/AppLog.kt` and `data/LogMirror.kt` are existing local diagnostics,
not cloud proof. The earlier v1 source, privacy and resource evidence remains applicable. These
observations and the visual mock define test contracts, not measured behavior.

Before implementation acceptance, cover EBS-COR-01 / EBS-ARCH-01 / EBS-RES-01 / EBS-UX-01/02/03 /
EBS-PERF-01 / EBS-SOAK-01 using deterministic tests of restart with normal committed consent,
interruption at every guard/consent/grant/finalization boundary, failure of durable guard creation,
OFF persistence and grant release both failed or individually failed, unknown/revoked/changed/shared
grant modes, no writer during guard (including concurrent worker admission), repeated taps, fresh
park loss before/during Resume or OFF, fake park, ambiguity/no queued retry, zero remote deletion,
local source retention and cancellation/late provider completion. Reuse v1 lifecycle/resource owners
and test bounds, actual Compose accessibility/contrast/hit targets, EN/VI and reverse/lock transitions,
Android CI, matched performance/ownership measurements and applicable physical/10+ hour soak.
Independent provider and cloud evidence are separately required for any real sync claim. No source
or mock approval weakens [capability-first](../../engineering/capability-first.md),
[EBS-1](../../engineering/evidence-based-review.md),
[quality gates](../../engineering/quality-gate.md), independent exact-head review or CI.
No Android, provider, cloud, actual UX/performance or physical measurement claimed here; HOLD remains.
