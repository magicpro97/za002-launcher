# Automatic capability audit for direct network controls

**Base:** `9d36a2d4eef4d15272ff89a59a5347e80e75e685`. The unchanged
[owner-approved v4 mock](../mockups/network-capability-v4/README.md) defines the eventual UI
and restrictions. This change implements the first step: automatically discover legitimate SDK
capability on any installed Android device/ROM, including ordinary sideloads that may support
zero controls. It changes no UI or radio state; no direct controls are shipped yet. This is the
initialization-only audit phase of the mandatory [capability-first checklist](capability-first.md).

## Source and SDK capability contract

| Control | Read-only observations | Candidate conditions / limitations |
|---|---|---|
| Wi-Fi | Hardware feature, current `ACCESS_WIFI_STATE` and `CHANGE_WIFI_STATE` grants, existing primary system/updated-system app flags, device/profile owner status via public [DevicePolicyManager](https://developer.android.com/reference/android/app/admin/DevicePolicyManager), Android 13+ applicable user restriction, [WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager) enabled state. | All prerequisite observations positive and state confirmed ON/OFF; an existing qualifying role/system flag is required. `setWifiEnabled` is restricted for target >=29; ordinary sideload and permission alone are not enough. |
| Mobile data (4G glyph is data preference, not radio mode) | Generally data telephony feature on API33+, older telephony feature on API29/30 with applicable active default-data subscription; API31+ `isDataCapable`; actual existing `MODIFY_PHONE_STATE` grant or subscription-specific carrier privilege; explicit [SubscriptionManager](https://developer.android.com/reference/android/telephony/SubscriptionManager) and [TelephonyManager](https://developer.android.com/reference/android/telephony/TelephonyManager) user-data state reads. | Requires known active default-data subscription, positive hardware qualification, actual modify grant **or** existing carrier privilege, readable preference. API26–30 user setter and API31+ user-reason setter have those authorization restrictions. No new phone-state privilege is requested. Default identity is rechecked before reporting candidate status. |
| Airplane mode | Read [Settings.Global.AIRPLANE_MODE_ON](https://developer.android.com/reference/android/provider/Settings.Global#AIRPLANE_MODE_ON). | Candidate always false: no authorized official OEM write API is established. Readable state does not authorize writing. |

Sources checked 2026-12-28; classification is SOURCE/REF, not physical evidence. The target is
API29 minimum / target31; no hidden/vendor interfaces or target downgrade. Existing public API
exemptions apply only when already established. Manifest adds only normal
`ACCESS_WIFI_STATE` permission for the required read; no change operation, role acquisition,
signature or runtime permission request. The standalone audit build did not declare Wi-Fi change
permission. The separate [conditional controls draft](network-controls-draft.md) adds the justified
normal change permission; candidate still requires the actual grant and existing qualifying role.
A positive role is always reported separately from current authorization. Phone-state
permission absence may prevent active subscription observation; unknown is not support.
Permission-sensitive calls explicitly check the current applicable grant or documented
carrier alternative and handle SecurityException at the SDK call boundary, rather than
assuming a prior observation or requesting additional privileges. The active subscription
query uses the documented `getActiveSubscriptionInfo` alternative (READ_PHONE_STATE or
existing carrier privilege); only that guarded private API boundary carries a local
MissingPermission rationale because the manifest-only lint check cannot represent the
carrier route. No manifest phone privilege is added.

## Startup behavior and resource contract

- Owner: one Hilt process singleton `AndroidNetworkCapabilityAudit`, invoked at
  `Za002App.onCreate` after existing startup work. The injected process scope already uses
  `Dispatchers.IO`. A thread-safe once flag admits one bounded batch per process; no new
  thread, listener, periodic work, retry, network request, setting write or runtime permission
  dialog. Slow SDK Binder reads do not run on the main thread; a hung platform service can
  delay this one diagnostic batch but cannot create a recurring backlog. Cancellation is
  checked before and between the per-control readers and before logging; it does not interrupt
  an already blocked synchronous Binder/API call or eliminate the cancellation race immediately
  after a checkpoint. Once cancellation is observed, no later reader or log is started.
- One best-effort `networkCapability mode=readOnly writeVerified=false` AppLog line with
  actual BuildConfig versionCode/versionName after
  collection. It carries fixed categorical fields only: YES/NO/UNKNOWN/DENIED for prerequisites,
  ON/OFF/UNKNOWN/DENIED for state, and independent `wifiCandidate`, `mobileCandidate`,
  `airplaneCandidate` booleans plus eligibility CANDIDATE/UNAVAILABLE/UNKNOWN, existing-role or
  existing-authorization and mobile default-subscription stability. CANDIDATE means observed
  prerequisites, not SUPPORTED or verified success; UNAVAILABLE indicates a known denied/no
  prerequisite or no sanctioned writer, UNKNOWN means incomplete evidence. All non-candidates
  are unavailable for controls. A changed/unreadable default subscription invalidates its
  previous active/privilege/state observations. No package names, subscription IDs, SIM, carrier, network names,
  IPs, exception messages or other sensitive payloads. Missing/failed getter cannot invent OFF
  or mark candidate true. A process restart can produce a new snapshot, not a retry loop.
- Inspect the normal existing app log after an authorized later launch; this task performs no
  device action. Snapshot is point-in-time evidence only, not live state or command authorization.
  In particular, `candidate=true` means public prerequisites appear present, not that the ROM
  accepts a write. `candidate=false` may reflect unknown or denied evidence, not a universal
  conclusion about the device.
- Future UI work must independently revalidate candidate and confirmed actual state at execution
  on each explicit tap in freshly confirmed park (real DrivingLock P + zero speed, fresh/reverse
  gate; fake-signals/test parked never authorize real writes). Implement bounded single pending
  command/confirmation with lifecycle-scoped events; no optimistic toggle, repeated probes,
  automatic retry or UI fallback outside approved v4. Unsupported/unknown controls hidden in
  fixed slots. The current header includes a dynamic REC/unread Activity Center badge: exact
  64×64 target/slot positioning and preservation of existing clock/bell/indicators for all badge
  sizes require layout proof; this audit does not attempt an unrelated header redesign.

## Verification and next work

EBS-COR-01 / EBS-ARCH-01 / EBS-RES-01: fake-observation JVM regressions cover candidate
prerequisites, denied/unknown states, existing-role versus actual-authorization classification,
stable versus changed/unknown default subscription, independent categories and one-shot lifetime.
A test cancels the independent runner scope while each synchronous fake reader executes and
returns normally; it requires no subsequent reader, no log, and no retry on another start.
Access/state transitions and zero attempts to write are bounded here by a read-only snapshot,
not live optional controls: no writer exists. Foreground/event refresh, role revocation and
command/driver-state transition tests are mandatory in the future control implementation.
The tests were authored before source changes. Local Gradle wrapper cannot fetch 9.9.3
(network unreachable); JVM and Android build/lint/CI are pending. Host gate tests and diff
checks are separate from JVM proof. Runtime audit is not a device measurement, not a direct
control implementation, and never grants a radio command. A future feature PR may reuse this
candidate model but must implement the conditional SDK writer, event-driven confirmation and
approved UI separately; do not claim those are delivered here.

There is **no current physical ZA002 capability, UI or performance proof**; applicable
[quality gate](quality-gate.md) requirements remain HOLD, including 10+ hour physical evidence
for this resource/lifecycle runtime change. No publication, deployment, actual device activity
or privilege acquisition.

## Direct-only visibility evidence

The owner selected DIRECT ONLY (2026-12-30): no Settings fallback, new permission, layout
or write change. Existing startup audit proves only read-only prerequisites. Foreground
event registration and actual header layout need separate categorical evidence. Design:
emit only at existing foreground registration/observation and committed header state;
reuse AppLog's bounded typed capture and provenance, no raw parsing or identifier.
Deduplicate and rate-limit optional output; a subsequent foreground event after consent
can emit new evidence, not replay pre-consent records. Physical exact reason remains
unknown until a matching build's live log arrives. No on-car probe, SDK/lint/unit gates
pending fresh CI.

The foreground `networkObserver` record reports the primary missing Wi-Fi/mobile
prerequisite and its actual YES/NO/UNKNOWN/DENIED flag, plus whether observer
registration was attempted/registered/unavailable. CANDIDATE is not a successful
toggle. `networkHeader` reports actual command state categories, fresh park flag,
pending flag and applied layout reason (inactive/no-capability/park-required/
geometry/reserved-locked/visible). No identifiers, dimensions, exact positions or
raw exception text. Two fixed CAS reporters have at most eight attempts per
foreground/capture, deduplicating consecutive admitted identical evidence. Shared
AppLog optional slot never queues a fallback on contention, including before
consent; loss of an event is possible and not a proof of availability. A later
real event or foreground recaptures; no retained export queue or timer. A capture
identity mismatch rejects admission; revocation before writer execution rejects
typed output. Existing startup/terminal markers, layout and direct writer gates
are unchanged.

EBS-COR-01/RES-01/ARCH-01: pure tests cover role/permission/hardware/unknown,
geometry vs park, schema tampering, post-consent only capture and bounded
deduplication. No new SDK or dependency. Actual JVM/Android tests require CI;
the cloud computer has no Android SDK. No physical or cloud receipt claimed.

Local host gate: 72 tests discovered, 71 passed and one skipped; skill/evidence
checker passed. Focused `bash ./gradlew --offline --no-daemon :app:testDebugUnitTest
--tests '*NetworkAvailability*'` could not start: missing Gradle 9.9.3 distribution
and network unavailable. JVM tests are NOT RUN, not PASS.

Cross-review correction: observer evidence now lives in one immutable CAS
snapshot per exact foreground binding, with exact mobile generation. A rebind
invalidates old generation before unregistration, and an observation commits
only by matching the pre-read snapshot and generation. Successful listener
registration alone is REGISTRATION_ATTEMPTED; only the existing default
stability read may mark REGISTERED, otherwise STALE_BINDING. No additional
platform read. Session passes its actual Job token through events and reads;
initial refresh cannot attach to a previous session's lingering binding.
Reporter CAS includes exact owner; old callbacks cannot consume a new owner's
budget, and admission rechecks the immutable snapshot and owner. Already
admitted historical observations remain subject to existing capture-generation
veto on append. Regression fixtures cover deterministic stale A/B interleave,
new owner before old callback and initial refresh after stop/restart.
