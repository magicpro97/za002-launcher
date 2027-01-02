# Authorized private updater — draft, HOLD

Base main ed6cfe638a7fec1d6d4493a429c2309d5ff7891f has the owner-approved
[Settings v1](../mockups/auto-update-v1/README.md) and
[HOME v2](../mockups/auto-update-home-v2/README.md) records. They remain immutable.
This draft adds independently testable policy, a private read-only SAF adapter, durable
consent/attempt ledger and a conditional process IO owner. **The owner-approved
public publisher verification pin is configured in the current build. No actual
authorized stable feed, private-key correspondence or production publication has
been independently established.** The automatic update remains OFF by default;
no provider query, update check, transfer, or installer launch without the
separate gates below. A capability-only bootstrap is available independently of
update trust; legacy probe-only consent does not become download authority.
The normal Android per-calling-package REQUEST_INSTALL_PACKAGES declaration and
non-exported FileProvider are compiled only for a future explicitly authorized handoff;
no permission dialog is opened or authority assumed. No actual cloud, package installation, secret,
device, release or publication is part of this draft.

## Trust and resource contract

A canonical ASCII ordered signed manifest, detached ECDSA SHA-256 signature, pinned public
key provision (owner-approved public build pin below), fixed stable channel/schema/package/API29/target31/
arm64 metadata, positive monotonically newer versionCode and releaseSequence, SHA-256
and bounded payload size, actual installed single signer digest, revision/tree/CI run,
signed apkVerification=apksigner-api29 attestation,
expiry (valid now and ≤30 days), immutable hash-derived object name and strict 32KiB
metadata/256-byte signature bounds. The authority signing the release record is responsible
for independently approved stable CI promotion and globally allocated monotonic versions;
the current Git commit count is not an authoritative release sequence. Manifest syntax and
signature do not independently consult GitHub or prove release policy. No arbitrary URL,
account/folder identifier, OAuth token or private key in source. The later owner-approved public verification pin is documented below.

Read-only SAF selected tree, exact three names, bounded ≤128 child entries per open,
duplicate/unknown rejection, public persisted read grant and CancellationSignal descriptor
open. Provider internal routing cannot be guaranteed. Require the current Android default network to have both INTERNET and
VALIDATED (including mobile and metered connections), fresh real non-fake parked state, OEM/camera priority, fresh NORMAL sampled
memory/thermal, disk runway and opt-in. Only existing successful ResourceManager 30-second
sample and coarse lifecycle/state/network events drive a daily check with one bounded network recovery. No new scheduled
timer/service, wake lock or polling. One nonqueued worker, existing sample event exposes
freshness, at most one optional candidate, 128MiB stage cap, 16KiB streaming buffer and at
most 101 distinct integer progress buckets. No per-chunk full UI recomposition or expensive
Binder snapshot: fast event/cancellation gate every chunk, full gate at source opens,
progress buckets and final verification. One cooperative 120s deadline and one park
freshness deadline; a blocking SAF/Binder/stream operation may outlive a deadline.
Cancel through public SDK signal where supported; do not replace until quiescent. Future
integration with the separate log-sync candidate requires a shared optional IO lease and
matched resource measurement, not two independent admitted transfers.

App-private consent/attempt ledger uses temporary file, fd.sync, same-directory atomic
replacement, public descriptor directory-type check/fsync, and exact readback. Pending or
corrupt restart state is not consent. Persist mutation guard before grant mutation; if
guard cannot be stored, do not claim durable ON/OFF. Preserve shared prior grants; own
only newly acquired read mode and retain uncertain guard after interrupted acquisition.
OFF immediate local veto and durable guard/disabled before quiescence wait; incomplete
permission cleanup remains paused. One durable check stamp before read; one candidate
digest/version/sequence high-water before APK open, reject A/B/A or older object. Exact
same candidate may be retried at a later daily or recovery admission only if an
explicit transient read/guard failure was recorded durably; integrity rejection, unknown
crash or ambiguous outcome remains nonretryable. Same boot checks monotonic plus wall
interval; known newer boot counter uses plausible persisted wall interval rather than
starving on prior elapsed uptime. Unknown boot count conservatively requires both.
No catch-up. Wall clock is plausible, not independently authenticated.
Temporary or malformed records never enter current installed app. No APK staging,
content download or install authority change when trust/verifier is unavailable. A
separately explicit parked selection may acquire the approved exclusive persisted
read-only tree grant; never require or borrow a grant automatically.

## Validated Internet and upgrade from versionCode 464

The [approved settings disclosure](../mockups/auto-update-internet/approval.json)
applies to existing ON vehicles and new opt-ins. Mobile data and metered hotspots
may incur charges. OFF stays OFF. Captive portals without validation, missing
capabilities and lost connectivity block the updater. Discovery, SAF opens,
transfer, READY and installer checks use the same network policy. The separate
diagnostic log upload policy is unchanged. Actual provider access, data saver,
carrier restrictions and an authorized, signed stable feed remain external
dependencies. An installed 464 APK retains the old Wi-Fi requirement until an
eligible upgrade via its old path or a separately authorized newer same-signer
installation. No remote change to a running 464 binary is possible here.

The app has no updater WorkManager job. Its process owner reads schema 5 and
drops the old daily timestamp only for usable, owned, publisher-bound consent
without a READY proof or unresolved handoff. The first successful transaction
writes schema 6. Preserve the grant, generation, publisher binding and candidate
and accepted high-water marks. Schema 4 stays probe-only. A guarded, corrupt
or interrupted ledger never authorizes a new read.

A default network loss, replacement or validation loss resets the 60-second
stable interval and cancels optional work. A trusted check interrupted before
or during source reads can persist one pending recovery per daily window.
The original daily stamp remains in force. The same transaction records any
retryable candidate. Only after fresh validated connectivity, continuous stable
resources and all other gates pass on an existing event does the owner spend
the pending recovery durably **before** another listing. A failed save, OFF,
stale generation or busy lease cannot start a transfer. Flapping cannot add
more attempts. A new daily admission renews the budget. A provider error alone,
disk write or sync failure, timeout or integrity rejection grants no early
recovery. Transient local failures retain the existing next-day policy.

A worker captures the default network generation before checking admission.
If A is replaced by validated B during an Android capability query, the
late A result may stop A but cannot invalidate B or restart B's stability
window. Callback samples also publish only to their original generation.
If the worker detects a loss before any callback and no callback follows,
only a pending recovery can revalidate an offline cache on existing eligible
resource events. A failed sample leaves the gate closed.
The same owner keeps one current generation and no history, timer or extra
network listener. Capability reads remain on its IO lane outside locks.
The regression interleaves B's validation inside A's sample, then delivers
only resource events. It checks no read at 59,999 ms and one durably admitted
recovery at 60,000 ms, with no second read on the next event.

A partial SAF transfer restarts from byte zero. At most two admitted transfers
per daily window can each stage up to 128 MiB, with one 16 KiB copy buffer
and a cooperative 120-second deadline per check. A verified READY stage is
restored locally. No extra timer, network monitor or installation retry.
The JVM fixtures cover the schedule and stream boundaries. Physical carrier
behavior, actual upgrade, display and soak evidence remain outstanding.

## Verification and current configuration boundary

The typed download/stage pipeline checks exact length and SHA-256 incrementally and
requires both archive metadata corroboration and the FullUpdatePackageVerifier boundary
before any successful stage result. Android PackageManager archive metadata alone is
**not full cryptographic signature verification**. The verifier explicitly
rejects when a valid public publisher key is unavailable at runtime. The
current portable attestation implementation and owner-approved public build pin
allow verification of a future actual stable record: the approved publisher
must attest that apksigner verification of the exact artifact for min SDK29
passed, with verified signer digest, tested revision/tree/run and exact SHA/size
bound by its independent signature. This cryptographically links downloaded
bytes to publisher verification, not local verification of the APK's signature
scheme by itself. The private key's correspondence, actual signed manifest,
authorized provider and independent stable publication remain unverified;
an explicit parked key-bound consent and all runtime gates are still required.
No installer capability is fabricated.

A durable signed ready proof (same consent generation, metadata and detached signature)
is distinct from actual installed release. Re-read exact local staged hash, re-verify
manifest trust/provenance, actual installed identity, expiry, archive metadata and full
verifier before promotion after restart and before every explicit install request.
Persist PREPARED exact handoff proof (verified-at credible wall epoch and prior installed
identity), then durably DISPATCHING before any possible external launch. PREPARED proves
no OS call; DISPATCHING deliberately admits uncertainty if process dies before/after the
external launch. RETURNED means actual external Activity callback, not install success.
Never replay unresolved DISPATCHING. A known no-call failure marks RETURNED durably only
when no launch occurred. On parked recovery, verify the historical signed proof against
its persisted prehandoff verified time and compare actual installed version/signer;
current expired or invalid wall clock cannot hide an already completed installation.
Old expiry proof is not authority for a fresh installation. Known PREPARED or RETURNED
without installed change can clear handoff; if no current valid proof, remove only own
stage. Unknown DISPATCHING without observed installation or callback retains file and
blocks retry. Recovery is bounded local readback on parked startup/settings, no new popup
or automatic install retry. OFF
invalidates local admission before cleanup; if external installer may hold the candidate
do not remove it before confirmed return/readback. Unknown grant ownership is not borrowed
or broadly revoked: recoverable settings OFF clears internal consent safely, preserves
uncertain shared OS grant. Required exclusive read release is freshly parked; lost park
keeps durable guard/URI modes and incomplete status rather than false OFF. A corrupt or
pending ledger can be explicitly locally disabled while parked: persist the unknown-ledger
veto, retain any unknown grant and staged bytes, never reset high-water to usable defaults.
No provider mutation or claim of revocation in that state. No silent restart or downgrade/delete/clear installed data.

Settings v1 uses the approved current-version/automatic-state left card, source/status
right card, parked footer, and explicit OFF/recovery even for guarded disabled state.
Temporary Internet/park/resource loss waits rather than prompting for a new source.
HOME v2 mounts the fixed 64dp slot at x1290..1354 only if the existing right-header
bounds and left/right controls measure a safe fit in the current locale/font metrics;
the original row stays unchanged, x1282/x1362 edges enforced. No slot/focus/popup when
unconfigured or unsafe. Static integer downloaded arc is noninteractive; 100% is neutral
verification until all signed/full verification and installed/installer/park gates pass.
Only the fully verified green READY glyph accepts a tap; direct ordinary ACTION_INSTALL_PACKAGE
confirmation resolves to an enabled exported Android system installer component, with
per-calling-package canRequestPackageInstalls evidence and temporary read grant for the
exact private ready APK via non-exported dedicated FileProvider. No automatic permission
dialog, root/ADB, silent install flags or installer ownership change. If launcher lacks
unknown-source permission, user may manually use normal Android settings while parked;
a permission granted to Drive/Files does not grant the launcher. API29 has no API31
setRequireUserAction; ordinary platform confirmation is the path, not an assumed privileged
installer. Reverify candidate immediately on IO, persist handoff phase, re-read installed identity,
current installer permission/component and full live Wi-Fi/resource/park evidence after
that potentially slow fsync. Final short-lived resolved intent evidence plus current
HOME Activity RESUMED/window focus/attached view, measured geometry, same candidate
generation and fresh local park recheck before direct user-tapped handoff. No claim of
atomicity across external OS transition. OS may continue after handoff;
no promise of motion-after-commit abort, rollback, or in-place compatibility without actual
installed evidence.

Official SDK references: [PackageManager](https://developer.android.com/reference/android/content/pm/PackageManager),
[PackageInstaller.SessionParams](https://developer.android.com/reference/android/content/pm/PackageInstaller.SessionParams),
[SAF persisted access](https://developer.android.com/training/data-storage/shared/documents-files#persist-permissions),
[NetworkCapabilities](https://developer.android.com/reference/android/net/NetworkCapabilities),
[SDK Extensions](https://developer.android.com/guide/sdk-extensions).

Test contracts EBS-COR/RES/ARCH/UX: fixture keys only, invalid signature/channel/version/object/
expiry/size/hash, strict post-consent source and installed signer boundary, durable failure and
restart, one attempt/no replay, fake installer stale generation/park loss, fixed geometry,
progress neutral until full validation. Android JVM/lint/actual Compose, provider-capability
evidence, actual publisher attestation with the corresponding key, Android stock installer capability and real upgrade, actual installed signer, migrations,
physical stationary UX and 10+ hour performance/thermal soak all remain HOLD.


Publication is not authorized by this draft. Stable feed must use explicit owner-approved
monotonic release sequence AND versionCode greater than actual installed (bootstrap test
build 411 does not contain updater; its delivered signer is not automatically installed
evidence). PR/test artifacts and one-time encrypted CI recipient artifacts are not release
feed objects. No real release signing key or feed generated/accessed here. The Android
SDK apksigner documentation (https://developer.android.com/tools/apksigner) is the proposed
publisher verification basis. Android CI and independent review of the exact head remain
required, as do actual font-scale/day/night measurement, provider reachability, stationary
installer/upgrade/migration evidence and matched 10-hour thermal/PSS/frame/resource checks.


### Exact installed artifact proof (post-handoff)

A PackageManager versionCode and signer match is only identity evidence; different
test/stable APKs can share the same version and signer. Before committing the candidate's
accepted release sequence, read the actual PackageManager-provided single base APK
sourceDir (no splits), permit only the signed expected length ≤128MiB, and stream SHA-256
with one 16KiB buffer. Require the same PackageManager identity/path before and after,
regular file descriptor and unchanged device/inode/size/mtime/ctime against the source
path. No arbitrary path, raw APK upload or additional storage permission. Any mismatch,
read failure or changed identity leaves exact success unverified, retains handoff/no-replay
state and does not advance acceptedSequence. UI explicitly distinguishes version/signer
match from exact installed bytes. One proof per observed installed identity; initial
pending recovery may wait on existing coarse fresh parked/resource events, and only an
explicit guard-loss interruption allows one additional eligible event retry. No per-sample
hash, new timer, or automatic install retry. The helper's fake tests distinguish same
version/signer different bytes and installed identity change during read; actual filesystem/
vehicle/resource validation remains HOLD.


### Provider loading and non-atomic publication

A private SAF provider may return cached partial directory rows together with
[DocumentsContract.EXTRA_LOADING](https://developer.android.com/reference/android/provider/DocumentsContract#EXTRA_LOADING).
A loading cursor never proves that an object is absent or unique. One bounded
directory snapshot (at most 128 rows) per daily check is admitted only when loading
is not reported before or after iteration, and no error/information or malformed
loading metadata indicates uncertainty. Absence of the optional flag is the documented
ordinary listing case, not an independent guarantee of cloud completeness. An incomplete
or ambiguous snapshot is not re-queried in the same check; duplicate approved object
names, directory/unknown-type candidates and aliased document IDs are rejected.
Count all 128 rows, but retain only exact fixed metadata names or the 81-character
immutable APK name; do not read unrelated IDs/MIME/flags into app objects. Candidate
IDs must be nonblank and at most 4096 UTF-8 bytes (project compatibility cap), with
bounded retained names/type strings. Manifest MIME is text/plain or
application/octet-stream, detached signature application/octet-stream, and APK
application/vnd.android.package-archive or application/octet-stream. Missing, blank,
unknown or unexpected types fail closed. Public
[document flags](https://developer.android.com/reference/android/provider/DocumentsContract.Document)
are read as integer metadata: FLAG_PARTIAL is loading/paused, FLAG_VIRTUAL_DOCUMENT
or missing/malformed flags are unavailable; other ordinary flags are not treated as
permission or proof of completeness. This caps our retained index, not the provider's
own cursor window or transient single-column allocations. MIME and flags do not
authenticate bytes or imply that the provider has finished cloud synchronization.
The existing paused/unknown status and durable daily admission remain; no observer,
polling, wakeup, automatic chooser or bypass. A signed matching manifest/signature pair
whose immutable APK is absent or unavailable remains a transient read failure, never
READY or installed evidence.

An eventual separately authorized publisher must stage the immutable hash-named APK
first, independently read back exact size/hash/verification, and publish exactly one
manifest and one detached signature under the fixed approved names. Verify coherent
complete provider readback of the exact trio before announcing eligible release.
SAF/Drive does not provide a guaranteed atomic pair publication; old/new metadata and
signature may be observed in either order. A mismatched pair fails signature validation;
even a valid pair remains nonready until the exact immutable APK is visible and validated
under current consent. Coherent listing is a snapshot, not proof that a remote provider
cannot change later; signed bytes and hash verification remain authoritative. No daily
stamp refund or same-check retry for loading or a mixed pair. Do not interfere with
installed app or local handoff state. Cross-feature shared optional IO lease with log
sync, actual provider capability/publication and physical evidence remain HOLD.


### Capability-only bootstrap (independent of trust)

The owner requested automatic capability discovery before committing to a distribution
channel. On real process initialization, the existing IO owner resolves the public
ACTION_OPEN_DOCUMENT_TREE picker and reads the existing stock installer permission and
system component evidence (PackageManager); this discovers only local capability, not
whether Drive is installed, visible in the picker, authorized or reachable. Android
[package visibility](https://developer.android.com/training/package-visibility/use-cases)
can filter resolution on API 30+; the existing HOME manifest already declares package
visibility for launcher app enumeration, and this probe adds no manifest permission or
package enumeration. Resolution absence/denial/unknown stays unavailable. No chooser,
permission prompt, installer intent launch, arbitrary tree traversal or active network
request to a test endpoint is automatic. Fake-signal mode has no real capability or grant work.

The already-approved Settings v1 chooser may be used explicitly while freshly parked,
with the existing guarded one-time exclusive read-only grant flow. No new UI control or
visual layout; selection alone is not a verified source. Without a configured public
trust key/full verifier, the optional lane can only perform one bounded metadata
listing of that exact selected tree, after the same durable 24h admission, real park,
validated Internet, 60s stable NORMAL resources, free disk and essential
work veto. Grant loss, missing capability, loading/duplicates and malformed flags fail
closed. Only the optional, uniquely named inert fixture `za002-read-probe-v1.txt` may
be opened in this mode, through the same grant, cancellation and resource rechecks.
Require exact ASCII content `ZA002_READ_PROBE_V1\n` (20 bytes, SHA-256
`d350c16bca4ae4a282a23425b5173ddb602d982780c0d59aac66422ede0fedd9`) and EOF;
read at most 21 bytes, close stream on success/failure/cancellation, no re-open or
retry until the next existing daily admission. No other child file, metadata content,
signature or APK may be opened in capability-only mode. A complete unambiguous
bounded listing without marker is LISTING_AVAILABLE; exact marker read is
CONTENT_READ_CONFIRMED, malformed/unreadable marker CONTENT_UNVERIFIED.
INCOMPLETE and UNAVAILABLE do not establish absence or uniqueness. All are historical
observations of a selected provider, not proof of live cloud routing rather than
cached content, actual remote file availability or an eligible release. No provider
writes or arbitrary endpoint tests. Ordinary trusted release scanning ignores this
inert fixture and never requires it; keep probe folder separate from stable feed. Trust remains independently
required for any verified update processing, actionable HOME icon, and installation.
The existing paused/source-unverified status is shown immediately after selection and
on restart while trust is absent, including before any eligible probe; not automatic
update ON or "waiting for Internet" to download. Internally selected read-only listing
consent is retained so the bounded capability probe can run; explicit OFF stops both.
No green readiness or false "latest" status is inferred from capability. A later
trust-root/verifier provisioning is a separate authorized release-channel decision,
bound to the exact owner-selected source and eligible stable channel; it cannot
authorize a different account, folder, channel or arbitrary URL, or substitute a
different grant. If account/source provenance changes or is uncertain, a fresh
explicit parked source selection and separate authorization is required. A generic
picker or persisted URI does not identify the owner's cloud account.

The existing AppLog receives a fixed typed categorical marker once at real process
startup (source NOT_CHECKED) and after an admitted capability-only observation when
eligibility remains current: `updaterCapability sdk=<actual Build.VERSION.SDK_INT>
picker=AVAILABLE/UNAVAILABLE installerPermission=AVAILABLE/UNAVAILABLE
installerComponent=AVAILABLE/UNAVAILABLE network=AVAILABLE/UNAVAILABLE
source=NOT_CHECKED/LISTING_AVAILABLE/CONTENT_READ_CONFIRMED/CONTENT_UNVERIFIED/INCOMPLETE/UNAVAILABLE`.
Installer per-app permission and matching enabled/exported stock system component are
read separately, even if permission is denied; neither is launch authority. Network
means fresh read of current default validated Internet capability,
with unchanged active network regardless of transport or billing, at observation time.
No active connectivity test, APN or remote socket probe; VALIDATED is OS connectivity
evidence, not proof this app's traffic works (historical EPERM remains unresolved).
No source name, URI, package identifiers, document identifiers, account, token, path,
files or exception text are included. Unavailable includes denied/unknown. These
markers use existing local logging only, not a new export parser or network telemetry;
typed log-sync integration and shared optional IO lease must be independently reviewed
before combined activation. An existing private diagnostic path can establish actual
device evidence after an authorized stationary bootstrap: generic chooser/installer
capability first, user selects own private source only if visible, then the existing
daily admitted lane reports listing and inert marker read status. No automatic installation or user testing
while driving. Actual provider/Drive visibility, transport routing, physical
resources/UX and trusted feed provisioning remain unverified/HOLD.

## Coexistence with diagnostic export (local integration candidate)

The updater borrows the same existing ScreenCaptureService thermal evidence
as log synchronization; no new probe, thermal owner or polling. The ADAS tier
itself is unchanged. UNKNOWN (owner absent/stopped, stale event or fallback),
direct HAL contradiction, pressure, real-park loss and network conflict deny
optional work. For a new automatic check or ready restoration, capture the
unchanged owner and NORMAL epoch after sixty seconds of stability at admission;
recheck this token, fresh memory, verified network and current HAL before
provider admission and at its boundaries. Thermal tick age is at most 3 s and
fallback measurement age at most 15 s, absolute. A contradiction resets
stability; contention does not spend the daily check ledger.

The process-wide OptionalIoLease is nonqueued and held through worker and
cancellation callback quiescence; restore, explicit install verification and
recovery also use it. PersistedGrantTransactions serializes both owners'
explicit acquire/release through durable ledger mutation and OS readback.
A pending, inaccessible, malformed, symlink or unknown ledger is never
absence; prior valid version-419 updater reservations remain protected.
No automatic grant acquisition or cleanup, no cross-owner revoke.
Typed updater capability markers use only fixed enum/numeric fields after
diagnostic consent and exact build provenance, never raw logs or private URI.
Trust and full verifier remain unconfigured; therefore no READY/install path
can run and the only authorized optional source action is the inert private
provider probe. No new settings or HOME layout beyond previously approved
mock.

Evidence: local regression fixtures for strict ledger absence/pending/fault,
shared access token and qualified thermal epoch (inherited log-sync tests),
typed marker privacy and post-consent fake transfer. JVM execution NOT RUN
(Gradle 9.9.3 wrapper unavailable offline). Physical Performance, Driver UX,
Soak DEFERRED for merge only under current main policy: stationary identical
baseline/candidate resource and provider contention tests, day/night settings
and stale/reverse/park restriction controlled replay, 10h mixed demand and
thermal/pressure/cleanup measurement; file defects as GitHub issues. Release
or production trust activation remains HOLD.

Ledger writes also require a checked non-link directory and regular old
ledger (or definite absence); pending-file creation is exclusive CREATE_NEW
and NOFOLLOW, fsynced through the actual open channel, then atomic replacement
and directory sync/readback. An interrupted or unexpected pending path is
left untouched. A corrupt regular ledger may become an explicit durable
UNKNOWN/OFF tombstone; an inaccessible or linked ledger cannot be rewritten,
and the process stays locally disabled with no external grant cleanup or
false OFF acknowledgement. Regression fixtures cover pending content,
pending/ledger symlinks, linked directory and nonregular files.

### Exact-main reconciliation

Candidate synchronized from the existing updater draft to merged #17 main
`997a879f039e57c374df72824b02d3fee6e19cd8` (locally reconstructed base tree
`c6ba9c84a68151b8f47d1c10f6768063587d0775`; shared log ledger, owner, typed
network bridge, version metadata and main CI kept). Only updater-specific
runtime, typed updater marker, shared updater-claim binding, approved Settings
v1 and HOME v2, tests and this document differ. The test-only integrated
branch is not a merge parent. No change to the main signing/publishing
workflow or prior log/network/engine behavior. Exact current-head CI and
independent review remain required.

## Portable publisher-attestation capability

This candidate implements the previously approved alternative rather than
requiring a one-ROM or one-vehicle qualification. The original portable
implementation used an explicit public-only Gradle property. The separately
owner-approved public verification pin is now checked in as canonical Base64
of a named prime256v1/P-256 uncompressed public SPKI (91 DER bytes), documented
below. No private material, token, dynamic provider key or silent fallback.
A mismatched override or failed build validation aborts configuration;
unsupported API/ABI or fake signals still leave the feature unavailable
for real update transfer. Key import
requires canonical DER and valid point, and both manifest checks independently
authenticate the exact ASCII record using ECDSA/SHA-256. Manifest syntax,
scope, expiry, positive monotonic version/release and actual installed signer
remain separate gates.

A successfully authenticated signed record is an authorized publisher's
assertion of actual apksigner verification for minimum API 29, exact immutable
artifact SHA-256/size, package, version, min/target SDK, arm64 ABI, signer,
revision, source tree, CI run and maximum 30-day expiry. The app separately
asks PackageManager for archive package/version/name/minSdk/targetSdk,
single actual signer and standalone metadata; this is corroboration, not
APK signature verification. It re-reads the staged bytes with a 16 KiB buffer,
exact count/EOF and SHA-256, validates the same signed manifest again,
checks file identity/size/times before/after and denies symlink/nonregular
paths. Stage transfer hashes the input and then reads actual local staged
bytes once; restore and explicit install use one hash pass each, not two.
The app-private sole owner assumption remains; an adversary executing inside
the same UID is outside the artifact trust boundary. Stock Android installer
performs its ordinary final validation and user confirmation. The publisher
must actually perform independent CI artifact verification before signing,
and independently approve stable promotion; manifest signatures do not
query GitHub or attest actual device compatibility. No production feed or
private signing setup is enabled by this change.

Schema-5 consent stores the exact SHA-256 fingerprint of the public key
bound by the user's completed, explicit parked source selection and durable
generation. Prior schema-4 probe-only consent is parsed and remains capable
of inert probe only; a newly provisioned or rotated key never silently
upgrades it to download authority. Explicit ordinary OFF/reselect with the
same approved Settings owns the new binding, no popup. Valid existing
key-bound consent continues normal reboot, and stale/guarded/unknown
consent remains blocked; interrupted external-install recovery retains
the historical handoff and does not silently replay it. Absent/revoked
provider, unsupported ROM, invalid source contract or denied installer
remain unavailable; no HTTPS fallback without separately authorized
authenticated source and UI scope.

Stage directory/parent and fixed paths are checked NOFOLLOW; exclusive
CREATE_NEW private partial, fd force, checked regular identity, atomic rename,
directory fsync and checked ready file. Unknown or symlink/nonregular paths
are never followed/deleted. No cleanup of unresolved handoff or user/provider
content. No new producer/monitor/service/timer, dependency or permission.
Per-chunk eligibility is cheap snapshot, immutable thermal owner/epoch,
fresh memory/park, network flag and cancellation only; direct HAL/Binder and
resource checks are at source-open, bounded progress buckets and final
boundaries (direct contradiction resets 60 s stability). Exact installed
readback likewise uses a captured fresh thermal epoch and full before/after
corroboration, rather than binder per chunk.

Primary platform references consulted 2026-12-30:
[apksigner verify](https://developer.android.com/tools/apksigner),
[PackageManager archive metadata](https://developer.android.com/reference/android/content/pm/PackageManager),
[Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files).
The public SDK defines capabilities; no evidence of actual installed ROM
support, actual authorized publisher/feed, network routing or OEM acceptance
is implied.

Synthetic regression fixtures cover absent/invalid/alternate-curve/private
key, canonical signed manifest, replay/expiry/mismatched signer (existing
tests), byte tamper, forged field/signature, denied/mismatched platform
metadata, linked path, mutation, cancellation, schema-4 probe versus v5
publisher-bound restart/rotation/guard, and checked stage paths. Large
synthetic buffer fixture asserts many cheap boundary callbacks with a single
archive corroboration, not a measured physical Binder/CPU benchmark.
Local Android/JVM test execution NOT RUN: Gradle wrapper uncached/offline.
Current exact-head independent review and Android CI required. Performance,
Driver UX, Soak DEFERRED only under the current owner's policy: stationary
matched base/candidate PSS/CPU/HAL Binder counts/frame timings under shared
provider work; verify approved UI unavailable/hidden vs configured, key-bound
consent, park/reverse/stale transitions; 10+ hour stationary mixed demand,
network/USB/thermal pressure/cleanup and memory/stall trends; file defects
in GitHub issues. No actual installation, private key, stable feed publication
or device contact performed.

Historical independent review correction (before the owner-approved pin):
before embedding an opt-in public property, the Gradle build used the
checked-in JDK validator over bounded stdin only, no command-line key argument
or echo, constant VALID/INVALID status, 10 s process limit. It verifies
canonical named P-256 DER and a valid public point; the app independently
repeats the check. At that earlier stage no actual publisher pin had been
provisioned, and keyless/invalid syntax builds did not launch a process.
The current checked-in public pin and mandatory successful build validation
supersede that keyless behavior (see the public pin section below). The host
fixture exercises the actual Java validator with generated synthetic
public/private, alternate curve, invalid same-length and invalid-point inputs,
constant output, and now the approved public pin. The local cloud lacks javac,
so this fixture is explicitly skipped locally and required in CI with JDK.

The existing READY expiry job now captures the admitted thermal owner/epoch,
proof and consent generation. Its wait is the minimum current thermal tick
and fallback absolute expiry, memory expiry, park freshness and manifest
deadline. Silence without a flow event hides READY and marks PAUSED; no
durable proof or consent mutation and no automatic retry. An obsolete expiry
job is fenced by a projection token, and initial publication rechecks cheap
evidence after full checks. The pre-existing park/thermal loss watcher
immediately cancels and hides the former projection. Tests cover silent
thermal stall, exact fallback/memory/park/wall deadlines, owner/epoch change,
and different proof/generation with unchanged durable consent.

### Exact publisher-main reconciliation

This runtime candidate is synchronized to actual main
`3fcd21565ef56a41a5cd162030dbba9d544e2bba` with all four merged #37
host/docs paths preserved byte-for-byte (locally reconstructed base tree
`cb0da66ce47ca02a3238a762b203c3a8d343e1f9`). The [offline stable
publisher](stable-update-publisher.md) emits exactly the unchanged schema-1
18-field canonical ASCII record, detached ECDSA SHA-256 signature and
hash-derived immutable APK object consumed by the runtime. Its authorized
SPKI is the same exact 91-byte named P-256 form accepted at build time and by
the app. No runtime key from a provider, no fixture key in any build,
no production signing material or live feed authorization. The offline tool
does not itself authenticate a GitHub receipt or allocate globally monotonic
versions; protected promotion, actual owner approval/evidence, verified
artifact and actual provider authorization remain prerequisites.

Performance, Driver UX and Soak remain DEFERRED for merge only with the
above concrete stationary baseline/candidate, approved-layout/drive-state
controlled replay and 10+ hour resource/failure-check plans, followed by
GitHub issue reporting. No actual physical result, JVM success, private-key
correspondence, stable feed authorization or release is inferred. The current
public pin is documented below; its exact reviewed head and applicable Android
unit/lint/build/instrumentation compilation CI are still required. No new
UI or permission scope.

Architecture correction after actual PR #38 Android CI: the existing
`DomainImportsTest.domainImportsNoOtherProjectLayer` rejected the domain
READY deadline helper's dependency on the platform thermal layer. The updater
owner now evaluates the exact captured thermal snapshot/admission and passes
only the qualified boolean plus bounded remaining duration to pure domain
expiry calculation. No architecture gate exception, duplicate thermal owner,
changed deadline, or altered consent/proof semantics. The same silent-stall
and epoch-change fixtures evaluate the same admission and remaining duration.


## Owner-approved public publisher verification pin

The user supplied the local-agent receipt that environment
`za002-stable-release` contains `ZA002_UPDATE_SIGNING_KEY_PEM`, recorded
2026-12-30T07:59:42Z, and that the private temporary material was deleted.
This is **owner-supplied receipt context**, not an independently authenticated
secret-state or private-key correspondence proof. No secret was read or
accessed for this change. The approved public SPKI alone was independently
recognized as canonical Base64 DER91 named P-256, validated as a public
point, with SHA-256 fingerprint:

`1552fa100bc8dfbb00c28a76077de3eeda60318cccd8c7d754ae501faf742e1a`

The exact public bytes are pinned in `app/build.gradle.kts` as
`pinnedUpdatePublisherPublicSpki`; an omitted property uses this pin in
ordinary main CI/builds. An explicit `updatePublisherPublicSpki` property
may only repeat the exact pin; empty, alternate valid key, malformed or
different value fails configuration. The existing strict JDK validator
must return the exact verified material before BuildConfig embedding.
An unavailable/failed validator is also a build failure, not a silent
keyless or substitute-key artifact. The Android import independently checks
the existing canonical named-P256 rules and existing API/ABI/fake-signal
restrictions. No signing workflow, secret injection, new permissions,
network call, provider authorization or private-key data is added.

Default feature OFF, legacy schema-4 probe-only behavior, explicit parked
source selection/consent binding and all current thermal/resource/driving,
provenance, signed record, installer/confirmation and readiness gates
remain unchanged. Enabling a public key is not authorization to select
a provider, promote an APK, create a stable feed or install anything.
Actual protected manifest signing with the corresponding private key,
readback using this public pin, exact artifact authorization and physical
release verification remain separate required evidence.

Host regression checks the exact canonical pin fingerprint, public point and
source wiring (absent override/default pin, exact override only, failed
validation cannot silently embed an empty value). The existing JDK fixture
now also validates the pinned public bytes; Android JVM regression checks
actual generated BuildConfig and runtime parser fingerprint. No local
Android/Gradle result is inferred where the wrapper or JDK is unavailable;
fresh actual Android/JDK CI and independent exact-head review are required.

The separate [protected non-release key correspondence proof](protected-update-key-proof.md)
is preparation for independently confirming that the protected private key
matches this approved public pin. Its fixed binary nonmanifest challenge cannot
serve as a release record. A separately authorized actual protected run and
verified result would establish correspondence only, not stable feed or
production readiness; no dispatch or key access is performed by this change.
