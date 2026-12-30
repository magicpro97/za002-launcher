# Automatic diagnostic sync — SAF implementation candidate (HOLD)

Merged owner-approved [settings-only v1 mock](../mockups/auto-log-sync-v1/README.md)
defines the scope. This is a conditional Android API29+ implementation candidate, not
proof of Google Drive provider availability or independent cloud arrival. Default OFF;
one explicit freshly parked folder selection enables automatic background export during
eligible process operation. No manual log-copy step, broad storage permissions, OAuth
credential, hardcoded destination/account/ROM, hidden API, root/shell, background service,
new wake lock or production deployment.

## Trusted diagnostic source and minimum payload

Raw AppLog output and its Downloads mirror are preserved under their existing 64 MiB quota
and retention. **Raw log lines, including crash continuations and externally supplied
free-form messages, never enter the export scanner.** Typed producer methods preserve
their original raw local marker and attach at most one pending typed record to the existing
AppLog IO task (no competing owner, queue or per-line external call). ResourceManager
memory samples/main stalls/responsive, AndroidThermalMonitor tier/fallback and Za002App
memory evictions use typed enum/numeric inputs. A bounded typed journal only captures
trusted markers while the feature has active consent; arbitrary `writeProbe` and crash
paths cannot write to it. Capture is checked again on the IO owner and old queued markers
cannot move into a new consent generation. If the typed slot is occupied, drop that
optional typed copy, never the original raw line. Absence of a marker is not proof the
event never happened.

Main now contains the independently reviewed network controls (#14). The
existing `networkCapability` audit and `networkCommand` terminal observation
are connected through the typed composition bridge, mapping fixed enums and
booleans only. Raw local diagnostic text is preserved; no raw parser, control
policy, network probe, permission or UI change. The post-consent typed capture
may miss a startup observation if restoration is not yet complete; it is not
replayed. Absence is not evidence of unsupported hardware or a successful/failed
network operation. The bridge and privacy regression are the already-tested
test-integration design, scoped to existing network producers only; updater
probe diagnostics remain separate.

Canonical ASCII JSONL is a positive allowlist with exact field order, known enums/booleans
and bounded numeric metrics. Source epoch minute replaces precise timestamp; uptime and
exception classes are omitted. Every trusted record includes its actual producer
BuildConfig versionCode/versionName and full Git checkout revision, supplied by the
application build/capture owner. Revalidate exact canonical schema/digest on restored
outbox and before provider write. Addresses, coordinates, arbitrary strings, stack traces,
SSIDs, tokens, phone/subscription/device/account IDs, raw recordings and source file names
are not exported. Time-series diagnostics may still be sensitive; use only the owner's
explicitly authorized private destination and never public CI.

A new consent/reselection creates a new opaque local capture generation and only its new
typed files are eligible; no pre-consent/old raw history or other generation backlog is
automatically exported. Ordinary process restart with unchanged durable consent can
continue the same typed generation/cursor, preserving producer-version provenance even
after a new app build. Package header separately labels immutable actual **exporter**
build version/revision, schema, opaque nonpersonal chunk ID, record count and canonical
payload digest. Provider readback checks the complete serialized package, not filename.

## Local bounds and immutable outbox

Typed journal uses a separate cap of 2 MiB / 16 files / 256 KiB each, same retention
rule, on AppLog's existing writer; existing housekeeping can prune bounded journal
metadata without touching raw logs. No overwrite based on export success; no new raw
log quota or unbounded typed queue. The source enumerates at most 256 entries, 128
distinct valid segments, only current consent generation. Local segment tokens are
opaque random UUID-style identifiers persisted alongside inode/device, bounded immutable
prefix digest and observed length evidence; none leave the device. A recreated/truncated
or uncertain file receives a fresh generation. File name alone is not stable identity.
Ordering is numeric date/segment rather than lexicographic suffix. Clock rollback or an
older-only ambiguous listing does not silently replay historical segments.

Each scan uses a captured segment length, at most 256 KiB read, 2 KiB line buffer,
4 KiB scratch and at most 64 records of 2 KiB ASCII plus newline. Live partial lines
are retried from the last complete cursor; sealed incomplete tails dropped; oversize
lines drained across bounded windows without parsing suffix. Source owns no external
I/O locks; path identity/length before and after scan are checked, a changed source
fails closed. A pruned/replaced prior segment can advance to a later/new generation
with a local dropped-coverage gap, never reconstruct missing data or consume raw logs.

One app-private atomic state/outbox file capped at 512 KiB (bounded backup/transient
copy); one immutable pending package, one active IO job, no accumulating queue.
Chunk ID is SHA256 of versioned synthetic segment generation + cursor range/discard state
+ canonical payload; equal records from distinct ranges retain independent IDs. Persist
exact plan, exporter metadata and destination generation before external operation.
A persisted **attempted** marker precedes the first create; process death/interrupted/
ambiguous completion never triggers another automatic create. Advance only verified
same-generation current cursor and matching ID+payload digest receipt after full provider
readback. Empty local scan may advance without external acknowledgement. Explicit OFF
or new eligible consent retires an attempted immutable range only as a recorded
**dropped export gap**, not a successful upload; if retirement cannot be proven/persisted
keep tombstone and stay disabled. New capture generation does not replay old packages,
even if a provider listing is eventually consistent. Local raw logs remain under original
retention. Header+payload stays <=256 KiB; at most 16 KiB transfer buffer.

## Consent transaction, SAF and cancellation

Use [public Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files#grant-access-directory)
`ACTION_OPEN_DOCUMENT_TREE` only on explicit real fresh park action and readable supported
handler. Existing parked settings lock, real DrivingLock fresh P+zero (5 s threshold), reverse,
OEM stock handover and camera coverage guard selection/result/transfer independently of
UI fake state. Observe returned read/write+persistent flags, check no prior app-level
persisted grant for the selected URI, persist disabled acquisition intent before taking
the exact grant, and store its exact owned modes and opaque destination generation.
An interrupted acquisition with uncertain ownership is paused/disabled; never borrow
or revoke a pre-existing/shared grant. OFF releases only the intersection of this
feature's acquired modes and current held modes. The platform has app-level grants,
so future features must coordinate ownership instead of independently borrowing a
grant this feature owns. A failed/incomplete revoke is not reported as confirmed OFF.

Opening and viewing the parked diagnostics subpanel is read-only; no durable mutation guard,
new permission, or mandatory resume after ordinary process restart. An explicit OFF, Resume,
or accepted new selection stops local export admission immediately and must durably persist a
uniquely identified settings-mutation guard **before** any durable consent or owned grant change. If persistence fails, export pauses locally and the requested mutation is not confirmed/applied.
If no guard could be persisted at all, a subsequent restart can only use the last known committed
consent; do not claim durable OFF. A surviving incomplete replacement marker or unreadable state
vetoes restart; uncertain grant ownership is not borrowed or broadly revoked. Explicit file fd.sync,
atomic same-directory replacement, directory fsync before/after replacement, bounded exact
readback must all succeed before state is acknowledged. Recovery markers are not silently deleted
after failure; directory sync support is mandatory for this optional feature. The Android directory sync
uses documented public [Os.open/fstat/fsync/close](https://developer.android.com/reference/android/system/Os)
and [OsConstants.S_ISDIR](https://developer.android.com/reference/android/system/OsConstants#S_ISDIR(int)),
not the unavailable SDK flag O_DIRECTORY. Open O_RDONLY, verify the actual descriptor mode is a
directory, then fsync and close; any failure prevents acknowledging the state. An emulator-only
app-private fixture checks actual directory sync and rejects a regular file; physical filesystem
durability is still unverified. Only a positively completed consent/revoke transaction may clear the exact guard after prior work is
quiescent and valid consent remains. A process restart with an unfinished guard
fails closed, including when both OFF state save and OS revoke failed and the previous
durable enabled+grant values survive. Ordinary restart with no unfinished guard,
valid owned consent and no attempted package may automatically resume; no unreliable
process-shutdown callback is assumed. An interrupted transaction requires explicit
parked reconfirmation. The [approved v1.1 mock](../mockups/auto-log-sync-v1-1/README.md)
allows Resume and adjacent separate OFF/revoke (64dp targets) only for interrupted consent and
positively revalidated previously owned writable grant. Resume rechecks the same URI,
generation, modes, fresh real parked state, quiescence and current writable evidence,
retires any attempted package as a dropped gap, and durably commits ON before releasing
the settings guard on positive settings exit. No chooser, new grant, or replay. The panel
remains paused until guard clearance; missing or unverifiable grants use explicit v1
reselection instead. Ordinary restart still resumes automatically; no manual copying. UI can show incomplete revocation
if storage or OS grant operation failed; impossible failure combinations are never
claimed successful. External SAF picker is OS-owned: launched only while freshly
parked, cooperative selection guard permanently invalidates the result on observed loss,
no new prompt or persisted grant while unsafe. Cannot guarantee OS picker closes itself
on motion after launch, or retract already running external provider calls; actual
picker/OEM precedence and safe stationary UX remain HOLD.

Read-only provider capability checks: actual persisted grant, valid tree directory MIME
and FLAG_DIR_SUPPORTS_CREATE; unknown/denied unsupported means paused, no dummy test write.
SAF Drive capability depends on the installed provider and permitted features, not
package presence, label, ROM or network. Android API30+ restricted roots are not bypassed.
No configured direct Drive REST OAuth/drive.file adapter here; this is separately
reviewable only if provider is unavailable and user authorizes legitimate configuration.

One process IO owner subscribes only while opted in, consumes existing coarse park
transitions and the existing ResourceManager successful sample event (every ~30 s) plus
memory/thermal/essential and default-network capability events. A validated unmetered direct Wi-Fi default
network, real fresh park, resource NORMAL stable ≥60 s, fresh memory sample, public thermal
status below moderate, OEM/preview clear, owned grant, exact generation, disk ≥16 MiB and
no mutation guard are checked before admission and each provider operation. One eligible
batch per ≥15-min monotonic window; last admitted elapsed time persisted, conservative
fresh interval on monotonic reset. One cooperative 30 s deadline and active park-expiry
deadline; cancellation on unsafe transitions, no polling, new network service, automatic
retry of an attempted write or parallel replacement while an old call blocks. Provider
directory listing limited to 256 entries, create only a new app-owned deterministic name;
if name collision/renamed/unknown result, pause without overwrite/delete. Use documented
create, write+close and bounded readback with cancellation checks between ≤16 KiB parts.
Already-started synchronous Binder/provider I/O may not be interruptible; visible partial
document or close may retain bytes and cannot be rolled back by this launcher. Provider
readback/close success is **provider acceptance**, not independent Drive arrival; provider
may stage/upload later, no assertion that launcher controls provider-internal network.
Nothing changes destination sharing or deletes user remote files. No actual account grant,
provider operation, cloud transfer, install or deployment was performed during development.

## Evidence and remaining gates

SOURCE EBS-COR-01 / EBS-ARCH-01 / EBS-RES-01 / EBS-UX-01: independently JVM-testable
allowlist, typed trust/provenance, bounded scan/oversize/rotation/cursor/receipt, admission
and monotonic pacing, existing-grant ownership, fake provider/result and attempted replay,
durable settings-mutation guard double-save/revoke-failure restart and late generation
receipt tests. Real AppLog synchronous fixture tests reject raw/crash injected continuation
and before-consent record; fake-signals controlled emulator-only Compose fixture checks
settings target and disabled/paused revoke semantics without actual provider wiring.
Local host gate separate from Android evidence: Gradle distribution cannot download in
local environment; JVM, Android lint/build/instrumentation compilation and actual emulator
fixture not run locally. Source tests require fresh exact-head CI and independent review.
Physical actual provider availability/permissions, independent private Drive arrival,
actual day/night and supported font/locale bounds, source baseline/candidate memory/CPU,
jank, thermal/FD/storage/network, cancellation, essential workload and 10+ hour soak
remain HOLD per [quality gate](quality-gate.md). Do not mistake build/host tests,
provider acknowledgement or mock approval for release or physical authorization.


### Blocking platform operations

OFF commits the guard and invalidates enabled/generation before waiting for any canceled export.
Queries and descriptor opens pass an Android CancellationSignal, and cancellation dispatch is
off the UI owner; the existing single export worker is never replaced while that worker or
its cancellation task is incomplete. A 30 s cooperative deadline and 1 s quiescence wait do
not guarantee a hard limit on provider Binder, createDocument, stream, fsync or grant calls.
If quiescence cannot be established, OFF remains durably disabled but grant revocation is
explicitly incomplete; another parked OFF action may finish cleanup, not a background retry.
No new policy starts while old work is not quiescent. A late ambiguous prior attempted range
is retired as a dropped gap, never replayed or reported as provider acceptance.


### Advisory provider validation and local readiness

Startup publishes the bounded local store state and enables parked settings before any
provider query. The panel reacts to local readiness and current parked eligibility, not
a one-shot composition race. The prior valid durable ON decision automatically starts
only after an advisory writable check returns positively and its exact local snapshot
still matches: no startup writer after an intervening OFF/mutation. Advisory reads use a
single lane with a 1 s result budget; a blocked read may remain blocked, its late result
is discarded, and no replacement or new provider task is admitted until it returns.
Selection/Resume timeouts leave the guard and retained destination paused, release the
UI action mutex, and permit a parked OFF to durably disable immediately without waiting
for the provider. Grant revocation still requires quiescence and fresh park; it may remain
explicitly incomplete. Retained unverified/paused destination is distinct from no folder.
Fresh park and ownership are rechecked after local durable prepare and immediately before
old-grant release, after final consent persistence, and before clearing the guard.


### No-cellular transport contract

The [approved v1 state matrix](../mockups/auto-log-sync-v1/README.md) forbids a switch
to cellular. Therefore an unmetered tariff alone is insufficient: the public Android
[NetworkCapabilities](https://developer.android.com/reference/android/net/NetworkCapabilities)
must positively report INTERNET, VALIDATED, NOT_METERED, NOT_VPN and TRANSPORT_WIFI,
with no competing public cellular, VPN, Ethernet, Bluetooth, Wi-Fi Aware, LoWPAN,
USB (API31+), Thread (API34+, also U extension 7) or satellite
(API35+ **or U extension 12 on Android 14/API34**) transport. Unknown/denied or
contradictory evidence is not eligible. The API29 path uses supported transport flags;
newer constants use public SDK/extension gates. The documented
[SdkExtensions.getExtensionVersion](https://developer.android.com/reference/android/os/ext/SdkExtensions)
direct check runs only on applicable Android 14+ and respects
[SDK extension lint checks](https://developer.android.com/guide/sdk-extensions).
A supported satellite flag must be observed absent; an unknown/failed extension query
or supported flag probe vetoes the decision. Hidden/future transport types are not inferred.
The same predicate handles admission and default-network capability changes; a
Wi-Fi-to-cellular change invalidates the active attempt and cancels existing work,
even when cellular is unmetered. The current default network is sampled again at
each existing provider boundary and checked for a concurrent default change; no
polling, active probing, network binding, routing change or cellular fallback.
A late provider response cannot confirm an invalidated attempt; the durable attempt
is not replayed. This checks the app-visible default network only: SAF providers
may perform independent transfers/routing beyond app control, so provider/cloud
path and physical behavior remain unverified.

## Optional IO qualification and integration follow-up

The effective ADAS tier historically defaults to NORMAL before the camera service owns
a thermal monitor, and is reset on destruction. A failed sysfs fallback can also
retain NORMAL. This is not affirmative thermal evidence for diagnostic provider work.
The existing monitor now publishes a separate, owner-fenced optional evidence
snapshot without altering ADAS tier calculation, camera demand or warning behavior.
No additional monitor, sensor polling, job, or permission is introduced. Require
registered affirmative HAL status or successful complete fresh sysfs fallback;
HAL NONE alone, unregistered/failed fallback, stale or closed owner are unavailable.
Use an existing tick (1 s) with optional evidence age ≤3 s and fallback age ≤15 s
(10 s existing poll); these are conservative freshness design bounds, not measured
hardware characteristics. Existing 60 s resource stability must restart after a
qualification gap. Owner replacement invalidates prior callbacks. An active batch
reuses its existing expiry loop to cancel on stale thermal evidence or park loss.
Provider boundary rechecks remain required; a provider blocked in IPC may not return
immediately. Normal operation when the camera thermal owner is absent remains
local-only, as does a device with no usable thermal observation. No user copying.

Port the existing tested integration's shared nonqueued optional provider token and
persisted grant transaction guard, including cancellation quiescence, no pacing
consumption before matching durable admission, and OFF-before-cleanup. Standalone
log sync reserves unknown for any prior updater ledger directory (including old
probe APK residue); only a definite absent directory allows grant mutation. The
future updater integration must bind an exact fail-closed updater ledger reader
to this same owner. No auto-revoke, raw log export, or new UI scope.

Test-first adds owner replacement, stale/invalid/unknown thermal and continuity
fixtures; execution locally could not reach JVM compilation because Gradle 9.9.3
distribution is uncached and offline bootstrap fails. Shared lane/grant and admission
regressions are retained from the integration candidate; final exact-head Android
CI and independent review required. Physical tests are not claimed: compare parked
on-car HOME/navigation/media startup and PSS, thermal-owner absence/recovery and
provider wait/cancellation without disrupting camera; verify v1/v1.1 day/night
Settings, stale driving-state transitions and OFF; 10+ hour mixed stationary workload,
PSS/FD/thread/ANR and reconnect recovery. File defects as GitHub issues.

Independent review correction: a batch captures the exact thermal owner and
continuous-normal epoch plus the watcher stability start at launch. At actual
admission and each provider boundary those identities and at least 60 s elapsed
stable qualification must still match; owner replacement or a gap (even at the
same monotonic millisecond) invalidates queued work. The existing expiry loop
honors both the absolute 15 s age of the last successful fallback read and the
3 s monitor-tick age, not the sum. A direct HAL read must corroborate the source
(HAL LIGHT vs NONE with qualified sysfs), so delayed listener transitions cannot
convert a provisional HAL NONE into evidence. The shared log claim loader now
distinguishes definitive missing ledger/pending paths from access denial, malformed
entries and read errors; the latter are UNKNOWN and veto changes by another owner.
Regression fixtures cover replacement between launch and worker admission, equal
timestamp loss/recovery, absolute fallback age, source mismatch, and inaccessible
ledger/pending paths. No new physical evidence or scope.

A direct HAL read that is missing, throws, or contradicts the qualified source
also invalidates the watcher stability start immediately. Even if the HAL
recovers before a listener sees the change, the current admission is revoked
and the next export needs a new 60 s window from existing events; no extra
polling or periodic work is added. Regression covers mismatch and recovery with
unchanged cached snapshot.

Shared-ownership review also tightened the durable diagnostic ledger write path.
Read and write require an inspected non-symlink, real local parent directory;
only a known regular, bounded committed file or definitive missing file is
accepted. Pending-path presence/denial is an interrupted state, not permission to
overwrite it. A new pending entry must be atomically created with CREATE_NEW,
WRITE and NOFOLLOW_LINKS, written in bounded chunks, forced to disk, and checked
as a regular exact-size file before atomic replacement. The existing directory
fsync and exact readback remain mandatory. No preexisting pending or nonregular
entry is truncated, followed, removed or automatically repaired. A failed owned
write leaves the pending veto in place; OFF remains locally disabled and
interrupted consent is not represented as a confirmed save or grant change.
Tests cover regular pending, directory, denial, symlink target and parent (where
supported), fault injection, and an emulator-only public filesystem save/replace
fixture; physical execution remains unverified.


## Current-main integration

The verified #14 main tree (exact base f223c731) already contains approved
network v5, engine candidate unavailable text, main-only signer/Drive workflow
and monotonic version metadata. This candidate preserves those source and policy
paths; the build adds only full source provenance, the parked v1/v1.1 settings
entry is inserted beside the existing settings, and the categorical network
bridge binds existing read-only audit/terminal observations under the existing
consent gate. No #19 branch is merged or production updater enabled.
