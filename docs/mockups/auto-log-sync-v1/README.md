# Automatic diagnostic-log sync — approved mock v1

[Exact owner-approved visual mock](za002-auto-log-sync-v1.png) was explicitly selected by
Ngô Thế Linh on 2026-12-28 at 12:15:40 +07:00. [Approval metadata](approval.json) records
the original question, selected reply, image reference and exact PNG SHA-256. This is UI/design
approval only; merge this documentation-only record before implementing on a separate branch.
The existing [network v5 mock](../network-capability-v5/README.md) is unchanged. No actual
provider grant, account, remote upload, install, deployment or device operation is authorized
by this record.

## UI and user intent

- Settings > Hệ thống & Kết nối > Nhật ký chẩn đoán only, day/night 1600×720 landscape.
  Keep default OFF (TẮT), local logs continue normally. No HOME/header/Activity Center changes,
  no driving screen, unsolicited popup, notification, focus steal, or authorization UI while
  moving. Existing locked-settings behavior and OEM reverse/camera priority remain authoritative.
- Freshly confirmed real park permits one explicit opt-in and user-selected private destination
  (Bật & chọn thư mục). Cancelling selection leaves OFF, or the existing paused state, not
  silently enabled. A valid grant enables the explicitly authorized recurring feature; ON
  (BẬT) is consent, not proof of sync. Show actual queue count, provider-acceptance status and
  time only when established. The mock's one package and 08:15 are examples, not data.
- Show TẠM DỪNG and local-only behavior when provider/access is unavailable; reselect only
  on explicit parked action. No fake success, automatic permission prompt, or switch to another
  account, destination or network. Provider acceptance (Đã lưu vào trình cung cấp) is distinct
  from independent cloud confirmation (Drive chưa xác nhận độc lập); do not label a provider
  cache or acknowledged local write as successful cloud arrival.
- Tắt & thu hồi quyền is an explicit parked action: disable before cancelling work/releasing
  the feature's persisted grant, clear its local pending state, and retain source logs under
  existing retention/quota. Never change Drive sharing, delete remote files, or revoke other
  features' authorization. Any incomplete revoke must leave export disabled and report honestly.
  Preserve accessibility semantics, large project touch targets, contrast and readable EN/VI
  at supported font scales without clipping. No other UI changes are approved.

## Source evidence and capability scope

Observed at main `83644667b686726692d127a2d5d335a0ad31700f` under
`app/src/main/java/com/magicpro97/za002launcher/`:

- `ui/LauncherSettingsDialog.kt` (lines 108–123, 819 onward) gates the existing settings
  dialog on PARKED and has a system section. It is the relevant integration point; it does not
  establish this new sync UI or grants.
- `data/AppLog.kt` (lines 20–22, 51–60, 82–115) uses 4 MiB segments, 30-day retention and
  local/mirrored logging; raw logs can contain coordinates, free-form result text and crash
  messages/stack traces. Existing logging is **not** a cloud-safe export payload. Its urgent
  mirror allowlist is a timing policy, not a privacy allowlist. `data/LogMirror.kt` (lines
  19–103) is a MediaStore Downloads mirror, not a Drive client; `work/HousekeepingWorker.kt`
  (lines 100–111) prunes existing owned local logs and mirror. The project log quota is 64 MiB.
- `data/driving/DrivingLock.kt`, `domain/DrivingState.kt` (lines 3–27) provide fresh real CAN
  park policy (5 s freshness threshold), and `ResourceManager.kt` (lines 50–101) exposes memory
  pressure; `thermal/AndroidThermalMonitor.kt` exposes thermal tier. Reuse established owners
  and stable recovery; do not add competing monitors. `AndroidManifest.xml` has
  `ACCESS_NETWORK_STATE` (line 19); this is not proof a network is unmetered or connected.

Portable scope is the supported Android API29+ HOME app on differing ROM/provider combinations,
not one car or a preselected cloud account. Follow [capability-first](../../engineering/capability-first.md).
Use documented public [Storage Access Framework tree selection](https://developer.android.com/training/data-storage/shared/documents-files#grant-access-directory)
(`ACTION_OPEN_DOCUMENT_TREE`; observe returned grant flags, persist legitimate read/write tree
permission with `takePersistableUriPermission` where offered). API30+ restricts some tree roots;
no workaround. Drive appears only if installed provider exposes a compatible selectable/writable
tree; a provider name, installed Drive app or folder picker availability is not proof. On
initialization/appropriate lifecycle or access event, read-only discover handler, actual persisted
grant, valid tree and documented document creation/write capabilities. Unknown/denied capability
fails closed. Do not create test files or perform probe writes, infer destination from ROM, obtain
unrequested privilege, use hidden API, shell or broad filesystem access. A grant and provider
flags establish prerequisites, not guaranteed remote success. Re-check before authorized export.

A separate direct Drive REST adapter is only a future conditional path if legitimately configured
with a supported OAuth client, user consent and least-privilege
[`drive.file`](https://developers.google.com/workspace/drive/api/guides/api-specific-auth) access
for user-selected app-authorized files. No broad Drive scope, embedded keys, personal folder/account
IDs, tokens or new dependencies in public source; separate review of OAuth configuration, storage,
revocation and any permission/dependency before enabling it. No authorization is sought or claimed
here. Neither adapter is required if unsupported: preserve existing local logs and safe fallback.

## State, authorization and resource contract (required design/test targets)

| State | UI and authorization | Export behavior |
|---|---|---|
| Default OFF / selection cancelled | Parked settings shows OFF, no selected destination | Zero discovery writes or export; local logging unchanged |
| Real fresh P + zero speed, no reverse; resource and network stable, grant valid, opt-in ON | ON; actual destination/status only | One bounded batch admitted after current preflight; only allowlisted diagnostics |
| Idling, moving, reverse/OEM preview, stale/conflicting/unknown park, or fake park | Existing settings lock/close; no permission UI | Zero new writer calls; promptly cancel active export, no later queued tap |
| Network absent, metered, unvalidated/unknown or lost | No new popup; waiting/paused in parked settings | No start; cancel on transition; no switch to cellular or other destination |
| Resource REDUCED/SUSPENDED, unknown/unstable or low disk, essential demand | No distraction; local logging and OEM priority | Optional sync yields, zero new export; cancel promptly; normal stable recovery before new eligibility |
| Grant missing/revoked, provider unsupported, auth expired/denied, changed account/destination | TẠM DỪNG; explicit parked reselect only | Zero new writes, invalidate pending work and cached success; no privilege escalation or auto-consent |
| Write fails, is partial, ambiguous, interrupted or cloud unconfirmed | Honest failure/unknown or provider-only acceptance | No automatic retry of failed write; never consume source or delete/overwrite user files; no invented remote success |
| Explicit OFF/revoke while parked, process/lifecycle teardown | OFF immediately; report incomplete revocation honestly | Cancel and release owned work/handles, no restart without valid opt-in and fresh eligibility |

Recurring export is the feature explicitly enabled by the owner, not a queued one-shot control or
an active discovery probe. It may admit one fresh bounded batch only on eligible events after
current authorization and resource/park checks. Do not retain a denied action or retry a failed
write automatically. On lifecycle, access, park, resource or network loss, stop admission and
cooperatively cancel/close in-flight resources; recheck between records and before every new
provider operation. An already-running external provider/Binder call may not be interruptible;
record that limit and never pretend an accepted/partially accepted remote write was rolled back.
Fake signals/backends are preview/test only, no real export.

Specify one lifecycle-owned optional IO job, one in-flight payload and one bounded pending package,
no per-log-line network call, no new always-on service, wake lock, foreground service notification,
continuous polling or redundant listeners. Consume existing pressure/thermal/park signals and a
bounded network lifecycle/event observation using validated unmetered network capability; release
registration and handles on disable/cancel/revoke. No disk/network/Binder work on main, no holding
local log/quota lock across provider IO, no contention with critical paths. NORMAL stable recovery
must use existing staged recovery; REDUCED/SUSPENDED admit zero uploads. Preserve app-owned log
quota/retention and never purge source because it was exported. Snapshot only complete records
under bounded ownership; never use an open mutable log as a raw upload stream.

Initial **proposed design ceilings**, not measured device limits or revised project thresholds:
cap one package at 256 KiB serialized and at most 1,024 allowlisted records; maximum one pending
package and one active job (no accumulating backlog), stream via at most 16 KiB application copy
buffer, no more than one new batch per 15-minute monotonic eligibility window, bounded 30 s
cooperative job deadline. A provider that cannot honor cancellation/deadlines must not lead to
parallel replacement jobs; hold further admission until ownership ends. Set finite bounds on
scan/record length/checkpoint and owned temporary storage before coding, fit within existing quota,
and drop/coalesce only export candidates on overflow, not raw source logs. No burst catch-up or
wake-up solely to check eligibility. Establish tighter limits if baseline evidence requires it;
if these design ceilings cannot be enforced with public contracts, HOLD and redesign rather than
silently relax them.

## Privacy, verification and failure evidence

Create a typed, versioned positive allowlist of bounded categorical diagnostics (e.g. event kind,
terminal outcome, resource tier, coarse latency/count) only; reject unknown kinds/fields, free text,
raw log lines, raw crash messages or stacks, coordinates/position/address, vehicle/device/account
identifiers, precise location/timestamp trails, SSIDs/BSSIDs, phone/subscription IDs, document URIs,
keys, credentials and tokens. No raw logs, recordings, filenames derived from private identifiers,
remote account IDs or source diagnostics in public fixtures/repository. Prefer relative/coarse timing
when needed; send the minimum necessary. Do not merely redact strings after packaging. Verify schema
and privacy on serialized bytes, including mixed malformed records and multiline injection. Keep
sensitive grants and any credentials within legitimate app-private storage; logging of sync itself is
bounded, categorical and excluded from recursive export.

Use only a user-selected writable destination, create new app-owned package files; never overwrite
or delete existing remote files based on names or change sharing. On ambiguous completion or name
collision do not blindly resend/duplicate/overwrite; report unconfirmed. Provider-write acceptance
requires actual successful documented operation/close; independent confirmed remote arrival needs
separately authorized provider/cloud evidence for that file. A provider may stage or sync later,
so it cannot guarantee its own upload happens only while the car is parked; the launcher must not
claim it controls provider-internal work. No cloud confirmation claim or automatic provider probing.

Before implementation acceptance, test EBS-COR-01 / EBS-ARCH-01 / EBS-RES-01 / EBS-UX-01/02/03 /
EBS-PERF-01 / EBS-SOAK-01. Test policy independently with fake writer: all state matrix transitions
including repeated revoke/reselect, process death, grant result while park is lost, zero writes with
fake/unknown/restricted park, provider/permission/API variation and missing write support, resource
downgrade mid-transfer, cancellation/late completion, no retry or duplicate, bounded queue/bytes,
low disk, source retention and existing file preservation, schema rejection and no sensitive bytes.
Validate API29 and newer restriction differences on appropriate controlled fixtures, Android unit,
lint/build/instrumentation compilation, actual Compose day/night hit targets, contrast, focus/back,
font scale and localized semantics, motion/reverse transition with settings and picker open.
Measure matched baseline/candidate release PSS/native/graphics, CPU, main jank/p95/p99, GC, thread/FD,
storage/network bytes, cancellation latency and critical camera/HOME behavior; run the applicable
10+ hour bench/controlled replay soak. Separately obtain actual authorized provider and independent
cloud arrival evidence before asserting Drive support or cloud success. No device/account/contact
was tested for this record. Source observations and mock approval are not Android, provider, UX,
performance or physical evidence. All applicable [quality gates](../../engineering/quality-gate.md)
and exact-head independent review/green CI remain required; implementation/physical HOLD remains.
