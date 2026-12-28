# Authorized private updater — draft, HOLD

Base main ed6cfe638a7fec1d6d4493a429c2309d5ff7891f has the owner-approved
[Settings v1](../mockups/auto-update-v1/README.md) and
[HOME v2](../mockups/auto-update-home-v2/README.md) records. They remain immutable.
This draft adds independently testable policy, a private read-only SAF adapter, durable
consent/attempt ledger and a conditional process IO owner. **No authorized stable feed
public trust root or independently reviewed whole-APK verifier is configured.** The
feature defaults unavailable, starts no check/worker/picker, and cannot open an installer.
The normal Android per-calling-package REQUEST_INSTALL_PACKAGES declaration and
non-exported FileProvider are compiled only for a future explicitly authorized handoff;
no permission dialog is opened or authority assumed. No actual cloud, package installation, secret,
device, release or publication is part of this draft.

## Trust and resource contract

A canonical ASCII ordered signed manifest, detached ECDSA SHA-256 signature, pinned public
key provision (absent by default), fixed stable channel/schema/package/API29/target31/
arm64 metadata, positive monotonically newer versionCode and releaseSequence, SHA-256
and bounded payload size, actual installed single signer digest, revision/tree/CI run,
signed apkVerification=apksigner-api29 attestation,
expiry (valid now and ≤30 days), immutable hash-derived object name and strict 32KiB
metadata/256-byte signature bounds. The authority signing the release record is responsible
for independently approved stable CI promotion and globally allocated monotonic versions;
the current Git commit count is not an authoritative release sequence. Manifest syntax and
signature do not independently consult GitHub or prove release policy. No arbitrary URL,
account/folder identifier, OAuth token, private key or actual production public key in source.

Read-only SAF selected tree, exact three names, bounded ≤128 child entries per open,
duplicate/unknown rejection, public persisted read grant and CancellationSignal descriptor
open. Provider internal routing cannot be guaranteed. Require direct validated unmetered Wi-Fi,
NOT_VPN and no competing known public transport (including Android U extension satellite
availability), fresh real non-fake parked state, OEM/camera priority, fresh NORMAL sampled
memory/thermal, disk runway and opt-in. Only existing successful ResourceManager 30-second
sample and coarse lifecycle/state/network events drive one daily check; no new scheduled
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
same candidate may be retried once a later daily admission is permitted only if an
explicit transient read/guard failure was recorded durably; integrity rejection, unknown
crash or ambiguous outcome remains nonretryable. Same boot checks monotonic plus wall
interval; known newer boot counter uses plausible persisted wall interval rather than
starving on prior elapsed uptime. Unknown boot count conservatively requires both.
No catch-up. Wall clock is plausible, not independently authenticated.
Temporary or malformed records never enter current installed app. No staging or privilege
change when trust/verifier is unavailable.

## Verification and current configuration boundary

The typed download/stage pipeline checks exact length and SHA-256 incrementally and
requires both archive metadata corroboration and the FullUpdatePackageVerifier boundary
before any successful stage result. Android PackageManager archive metadata alone is
**not full cryptographic signature verification**. Default verifier explicitly rejects,
and no production key or installer capability is fabricated. A future approved publisher
can attest that actual apksigner verification of the exact artifact for min SDK29 passed,
with verified signer digest, tested revision/tree/run and exact SHA/size bound by its
independent signature. This would cryptographically link downloaded bytes to publisher
verification, not locally verify the APK's signature scheme by itself. A separately
reviewed trusted attestation verifier/provision is required before this alternative is
accepted; the current default remains unavailable.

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
Temporary Wi-Fi/park/resource loss waits rather than prompting for a new source.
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
evidence, actual full verifier provision, Android stock installer capability and real upgrade, actual installed signer, migrations,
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
