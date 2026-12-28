# Capability-first feature checklist

Mandatory project-wide for every new or changed feature, including optional integrations,
hardware-dependent behavior, network controls and ROM-specific adapters. The implementation
must be reusable across its declared supported devices and API levels, not hardcoded for one
vehicle. This policy does not broaden the supported-device claim or confer any permissions,
roles, access to equipment, deployment, or authority to contact a vehicle. The existing
[agent contract](../../AGENTS.md), [EBS-1](evidence-based-review.md),
[quality gate](quality-gate.md) and [mock-first review loop](review-fix-loop.md) remain binding.

## Before code: scope and capability evidence

- Declare the intended API/device/ROM range, required platform contract, dependency, hardware
  and legitimate existing access (permission/role/subscription where applicable). Distinguish
  required core operation from optional capabilities. Document known API-version differences
  and documented OEM adapters; keep shared state/policy separate from adapters and avoid
  treating model/firmware identifiers, an existing manifest declaration, or one successful
  device as sufficient capability evidence. List what the unavailable path should do.
- Use only documented public platform APIs or explicitly authorized, officially documented OEM
  APIs. Design automatic availability discovery independently per feature, on initialization or
  an appropriate lifecycle/platform event, through **read-only** evidence: applicable API/feature
  flags, actual existing access basis, hardware/resource presence, and whether the required state
  can be read. Do not require manual per-vehicle configuration or physical certification before
  designing portable feature policy; preserve applicable physical gates before merge/release.
  If safe legitimate read-only discovery is impossible, fail closed, record missing evidence,
  and use separately authorized read-only device evidence only as a supplement.
  A read or an existing permission does not prove
  that an arbitrary state-changing operation is supported; the documented write contract and
  its preconditions must also be established before offering any action.
- Never initiate a state change to see if it works. No hidden/reflection/vendor reverse-engineered
  APIs, shell/root, privilege escalation, new roles or permission/interlock bypass for discovery.
  Do not request unnecessary access; any separately justified permission/service/dependency
  requires the existing approval, compatibility, cost and safety review.
- Classify the capability as supported, unsupported or unknown with the evidence, scope,
  missing prerequisites and limitations. Denied/revoked access, absent hardware, stale or
  conflicting evidence and unobservable prerequisites are unavailable until legitimately
  resolved. Distinguish source/SDK evidence, mocked/simulator evidence and actual separately
  authorized physical-device observations. A physical result for one installation does not
  validate others, and no actual installation is assumed by this checklist.

## Runtime and UX

- Expose only supported optional controls, independently; otherwise hide the affected control
  or select its documented safe fallback without disrupting unrelated or essential behavior.
  The approved mock and state matrix govern placement, lock and user-facing degradation;
  neither capability nor fallback overrides driver-state interlocks, essential OEM behavior
  or mock-first approval. Unknown never grants access.
- Immediately before any intended action, recheck current capability and all applicable
  authorization/safety preconditions. An optional user control may change state only on an
  explicit authorized user action under the existing driving/park policy. Unavailable actions
  must invoke no writer, including after access is lost or the vehicle state changes; never
  queue them to execute later. After an authorized action, use actual supported state
  feedback; denied, unconfirmed or failed requests must not be represented as success.
- Observe supported state and access changes through bounded event-driven or lifecycle-scoped
  APIs; unregister/cancel when no longer needed. No continuous polling, automatic retries,
  unbounded listeners, new always-on services or competing monitors. Reuse resource owners
  and pressure/cancellation policies. Measure any overhead and preserve essential priorities.

## Test-first and independent review evidence

At planning time supply a capability matrix for every affected feature/adapter, listing
platform/API contract, evidence and safe fallback. Define outcome-based tests, not a required
implementation pattern. At least these cases apply, with a documented reason for any N/A:

| Case | Required result |
|---|---|
| Supported with all prerequisites and valid state | Optional feature available only under existing safety/UX rules; confirmed real state, no invented success |
| Unsupported API/ROM or missing hardware | Only affected optional feature unavailable; no write |
| Unknown, denied, revoked permission/access, stale/conflicting state | Fail closed; no write; other supported features remain intact |
| Supported → unavailable → supported through state/lifecycle/access change | Update independently, clean up observers; no queued action or stale success |
| API-level and ROM adapter variation | Documented contracts and safe default; shared policy tested with deterministic fixtures |
| User action and safety transition | Recheck at execution; no unavailable/unsafe write; report confirmed outcome only; no probe or automatic retries |

Keep policy independently host/JVM-testable where practical, including verifying zero writer
calls from unavailable or restricted states. Exercise real adapter contracts through
applicable Android build/tests, emulator or controlled test fixtures. Claim only the evidence
actually observed; record unsupported or untested environments as such and hold when required
physical capability, UX, performance or long-session evidence is missing. No emulator or
read-only capability check by itself certifies a device or establishes that a write succeeds.

Record EBS-COR-01, EBS-ARCH-01 and EBS-RES-01 evidence, and applicable EBS-UX-01/02/03,
EBS-PERF-01 and EBS-SOAK-01 evidence. Independent reviewer checks the exact revision and
the matrix, source paths, test results, scope/limitations and unchanged safety gates. No
review, optional feature, or mock approval authorizes installation, permission changes, a
physical session, operating a vehicle or waiving CI/HOLD requirements.
