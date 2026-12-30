# Conditional network controls — implementation candidate (HOLD)

Design base: owner-approved [v5](../mockups/network-capability-v5/README.md), main
`83644667b686726692d127a2d5d335a0ad31700f`. Reviewed read-only diagnostic audit
replayed locally as a dependency. The diagnostic remains one-shot and is never used as a
write authorization cache. This draft implements a conditional UI and SDK path, not proof
that a particular ROM accepts commands or that the required physical quality gates pass.

## Capability and ownership

- Wi-Fi requires public SDK hardware, readable confirmed state, existing system/updated
  system or device/profile owner role, current ACCESS_WIFI_STATE / CHANGE_WIFI_STATE normal
  grants, applicable user restriction clear, and a successfully registered public Wi-Fi state
  callback. The only added permission is the latter normal change permission, necessary for
  the conditional SDK writer. It provides no exemption by itself for target >=29.
- Mobile data requires hardware/API qualification, current applicable active default-data
  subscription, actual existing MODIFY_PHONE_STATE grant or subscription-specific carrier
  privilege, readable preference and observable subscription/state events. The deprecated
  public PhoneStateListener user-data-state callback is retained to support API29 and is
  bound to a specific subscription; API31+ setter uses the public user-reason API. No phone
  permission, special grant or role acquisition is added. Airplane mode has no established
  sanctioned writer and retains an empty slot; on/off icons denote user preference, not
  data connectivity or radio mode.
- Public references: [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager),
  [SubscriptionManager](https://developer.android.com/reference/android/telephony/SubscriptionManager),
  [OnSubscriptionsChangedListener](https://developer.android.com/reference/android/telephony/SubscriptionManager.OnSubscriptionsChangedListener),
  [PhoneStateListener](https://developer.android.com/reference/android/telephony/PhoneStateListener),
  [TelephonyManager](https://developer.android.com/reference/android/telephony/TelephonyManager).
  API29 does not give an arbitrary app a universal permission/role/carrier privilege revocation
  notification. This design does not claim immediate knowledge of an unobservable revocation:
  refresh on actual foreground/public events, re-read eligibility and state immediately before
  each intended request, fail closed on missing/denied observation or listener registration.
  Subscription replacement invalidates the previous bound candidate until read/registration
  qualify the replacement. Each Wi-Fi foreground binding and each registered mobile subscription
  binding have an opaque in-process identity. A tap captures the observed identity, never
  re-targets a new default subscription, and preflight/request/confirmation all require the same
  identity; pending is cancelled on observed identity change. No subscription ID or token is logged; if a change is not observable via public events, stale identity
  never authorizes a write, and foreground refresh may recover it.
- One foreground ViewModel owner is started/resumed by the stable HomeScreen
  LifecycleResumeEffect and cancelled on pause/dispose, with ViewModel stop/clear fallback. Existing
  real USB driving policy, reverse and camera coverage gate the command independently of
  displayed state. OEM stock handover veto is checked off main before the final live park
  predicate. FAKE_SIGNALS never initializes real control events and SDK adapter separately
  refuses fake-build writes. Existing vehicle source/USB precedence is unchanged.
- One conflated event channel and one subscription-rebind channel, at most one registered
  Wi-Fi receiver, subscription listener and bound mobile listener per owner. Registration
  cleanup serializes successive foreground owners; an already-blocked Binder call may delay
  cleanup, not justify creating additional registrations. Observations and calls off main;
  no active capability write probes, polling, retries, new service or dedicated thread.
  Unsupported ordinary sideloads register neither network monitor and rely on lifecycle
  refresh. No PII logged. Optional observation is suspended when paused/stopped; existing
  critical vehicle/camera owners unchanged. Event-driven rate follows relevant public state
  changes; buffer conflation prevents queued bursts. One best-effort fixed categorical
  `networkCommand control=WIFI|MOBILE outcome=... requestAcceptanceObserved=true|false`
  terminal line per admitted explicit tap, no idle/state/event logging or new queue/job.
  The injected production AppLog enqueues to its existing IO executor; this change does
  not guarantee physical flush or alter the pre-existing logging owner's queue policy.
  CONFIRMED requires an accepted request and a matching actual observation on the same
  binding. ALREADY_TARGET_NO_WRITE is an external/already-observed value, not our success.
  REQUEST_REJECTED_OR_UNAVAILABLE, UNKNOWN, DENIED, TIMEOUT, cancellation, BINDING_CHANGED
  and OBSERVATION_FAILED are non-success terminal outcomes. requestAcceptanceObserved=false
  means no accepted return was observed, not proof a blocked platform request never ran.
  No target preference, subscription/binding identity, device identifier or error payload
  is logged. Existing one-shot networkCapability audit includes the actual BuildConfig
  versionCode/versionName; exact Git source comes from the separately verified APK manifest,
  not an invented runtime commit. Do not export private raw logs to public CI or PRs.

## Command and layout behavior

- Sole explicit pending intent; check real confirmed park at admission and live execution
  (including lifecycle, reverse and OEM handover); park loss invalidates intent, never defer
  it until park returns. One park freshness deadline follows latest existing sample, no new
  network polling or per-frame timer allocation. Deadline exact age follows the existing
  5 s USB-state policy. A pending command gets one 5 s cancellation deadline from admission.
  A synchronous platform call already in progress cannot be interrupted; there is an
  unavoidable platform TOCTOU window after the final fresh check. Never report acceptance
  as actual state. Confirm via the current SDK reader or later platform event. During unknown
  transition hide until confirmed; a rejected or timed-out control stays hidden until next
  foreground qualification, independently of the other control. No automatic retry.
- Layout pure policy computes fixed 64 dp slots and 8 dp gaps from measured integer dp
  input. Compose caches maximum REC/unread 1..99/99+ envelope, widest-digit clock/date
  envelope and checks actual clock width/height. Pin measured bell width; preserve actual
  count, REC pulse and bell behavior. B=96 is illustrative only. If no support/fit, old
  passive layout. Hide unsupported slots (no focus target), preserve reserved group on
  loss until confirmed park, retain surviving positions. Parked-only group admission avoids
  moving existing interaction geometry while unconfirmed. Supported lock state and on/off
  color/slash use EN/VI localized names/state and disabled toggle semantics.
- This is a SOURCE design proof only, not runtime visual measurement, accessibility or
  ergonomic proof. Actual supported font/locale rendering, clipping, target/collision checks,
  day/night, notification sizes, loss/recovery and OEM preview precedence require applicable
  Compose/physical evidence. Existing Android test dependencies do not include Compose UI
  test API; no new dependency is introduced without review.

## Verification and outstanding evidence

EBS-COR-01 / EBS-UX-01 / EBS-RES-01: test-first JVM cases cover geometry bounds and
zero support, group reservation, confirmed state, single pending, explicit tap/fake backend,
rejection, cancellation/loss of park, no deferred intent, timeout and independent failure,
plus replacement binding between admission and execution (zero writer calls) and terminal
logging for confirmed/rejected/timeout/cancel/replacement without idle or unknown-tap spam.
The earlier audit-only Android CI run 52224991739 failed lint (5 errors; first reported
MissingPermission at the active subscription getter; public annotations did not expose the
remaining precise locations). The first correction checked existing permissions and handled SecurityException directly
at permission-sensitive getters, callbacks and writers, without a lint suppression or extra
privilege. Run 52229972889 then reported four static MissingPermission errors; first remained
the READ_PHONE_STATE-only `isActiveSubscriptionId` getter. It is replaced by the documented
`getActiveSubscriptionInfo` existing-grant-or-carrier alternative. Three small private call
boundaries (that single read and the two API-specific mobile setters) use narrowly scoped
MissingPermission lint annotations only because the static manifest check cannot model the
documented already-existing carrier authority and this app intentionally does not declare
or request READ_PHONE_STATE/MODIFY_PHONE_STATE. Every boundary checks actual current
grant or scoped carrier privilege, catches SecurityException, and the setter rechecks exact
binding/default and real parked/lifecycle authorization immediately after that permission
check. No lint ID is disabled globally and no baseline/permission acquisition is added.
The Android job prints up to 30 sanitized lint error locations/issue IDs/permission names
only on failure, without raw message, source excerpts or private runner paths. Full fresh CI
is necessary to verify the fix. Run 52227654714 subsequently compiled source and ran 733 JVM tests,
with one failure in BusinessIsolationTest.debtOnlyShrinks. Keep the original test/baseline:
architecture now supplies real-write policy and actual version in composition roots,
not data-layer BuildConfig imports, and places lifecycle binding in HomeScreen instead
of expanding MainActivity. Local source mirror: data imports root 3 (limit 3),
MainActivity 1120 (limit 1120), unchanged other debt metrics; actual JVM rerun required. Targeted tests and full Gradle gate attempted locally, but wrapper 9.9.3 cannot download
(network unreachable); no JVM, Android, Compose or physical test success is claimed.
Host 18 tests and shift-left gate are independent from runtime evidence. Android SDK/API
compatibility, build/lint/JVM tests, exact mock and accessibility/physical review still
required. Physical 10+ hour CPU/memory/thermal/UX evidence remains HOLD. Do not merge,
install, deploy or perform a vehicle action on the strength of this draft.

## Current-main reconciliation (2026-12-30)

This is the standalone v5 candidate, reconciled onto main `05c35960af27a512ffaa0a1e4109fc5e19f482eb`. Keep main's signed-build and Drive workflow, CI gate, engine Settings strings and versioning; retire the old PR-only test APK packaging changes from this branch's final tree. Network source and existing regression fixtures are unchanged from `60616634831d05efd98f806fe6101b6a8f51113d`; the five network strings are added alongside current main's two engine strings. The typed diagnostic bridge changes in the test-only integrated #19 belong to future log-sync integration; this standalone candidate keeps its original categorical log sink. Never merge #19 as a branch.

Current owner policy permits only Performance, Driver UX and Soak to be DEFERRED for merge, with separate matched stationary VF3 checks and a commitment to file defects as GitHub issues. Check actual standard Android unit/lint/build/compile evidence on the reconciled exact head; no old CI result is carried forward. Physical safety, availability and release remain unverified. No action or capability write probe is performed while merging. On car, use only confirmed parked explicit actions and only when supported. Verify cold/warm HOME startup and frame timing, binder latency, CPU/PSS/FD/thread against matched baseline; day/night geometry, stationary reach, actual state and lock/hidden transition using controlled replay, zero OEM/REC/bell interference; and 10+ hour mixed stationary soak with resource/thermal and ownership cleanup. File defects as GitHub issues. No manual driving-time interaction is requested.
