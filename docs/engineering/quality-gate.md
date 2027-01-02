# Engineering quality gate

Reviewers must apply the [evidence-based review standard (EBS-1)](evidence-based-review.md) for every finding or PASS scope; the evidence matrix distinguishes source proof, controlled tests, simulator and physical measurements, references and local thresholds. It does not weaken existing budgets, mandatory measurements or HOLD conditions.

## Capability-first review requirement

For every new or changed feature, apply the mandatory [capability-first checklist](capability-first.md): declare device/API/ROM scope, independently classify dependencies using authorized read-only evidence, specify safe unavailable behavior and validate support/access/state transitions and zero attempts to write while unavailable. Report simulated coverage separately from physical capability. This is an additional requirement, never a substitute for mock approval, applicable Android tests, performance/UX/physical evidence, or CI and independent review.

## Before editing
Record base revision; scenario and affected paths; behavior invariants; resource contract (owner, lifecycle, max concurrently alive, frequency, cache/queue size, cleanup, retries, pressure and recovery); UX states and required tests; metrics and baseline. A one-line N/A with rationale is enough for unaffected dimensions. Reuse the existing test suite rather than adding a parallel harness.

| Evidence | Which changes | What to run/record |
|---|---|---|
| JVM regression | All runtime changes | `./gradlew :app:testDebugUnitTest`; changed policy boundaries, lifecycle, cancellation, stale/conflict state, failure and recover |
| Lint and build | All runtime/build changes | `./gradlew :app:lintRelease :app:assembleDebug :app:assembleRelease :app:compileDebugAndroidTestKotlin`; do not suppress new findings |
| Performance | UI, callbacks, services, polling, camera/GL/inference, networking, storage, resource/thermal, dependency changes | `HomeBenchmark` cold/warm startup and frame timing; actual hot-path p50/p95/p99, CPU and main stalls, PSS/native/graphics, GC, threads/FDs, data rates as applicable. Compare release/profileable builds under matched workload; debug-only LeakCanary findings separately. |
| Device safety/UX | UI, driving, signals, overlays, camera/ADAS, startup/handoff, resource policies | API 29 emulator plus physical bench/HIL where relevant; day/night 1600×720 visual proof, touch flow, reverse/turn and disconnect, parked/idling/moving/stale/conflict, transitions with settings open; verify no OEM interference |
| Ownership/leaks | Any lifecycle/resource changes | `MemoryLeakInstrumentationTest`, `LeakCanaryStrictModeTest`, `ScreenCaptureTeardownTest`, `CameraGlOwnershipTest`, repeated open/close and cancellation; use applicable tests, not a blanket claim |
| Storage/pressure | Quotas, cache, housekeeping, resource changes | `ResourceManagerTest`, `TrimMemoryTest`, `ThermalAdasPolicyTest`, storage quota tests; pressure/recovery, active recording protection, low disk, no external deletion |
| 10+ hour soak | Release candidate with runtime changes; high-risk camera/resource/lifecycle/thermal changes (see PR deferral below) | Physical ZA002 stationary/bench or controlled replay, mixed demand (HOME/navigation/media, camera and recording as applicable), idle, back/foreground, low RAM, warm conditions, ACC cycle, USB/network reconnect. Do not operate vehicle controls for automated testing. |

## Measurement and acceptance

- Capture baseline and candidate on the same hardware/firmware, release APK settings and workload; include commit, APK variant, device ID/model (redacted), API/RAM, ambient/thermal conditions, test duration and raw evidence path. Sample PSS, Java/native/graphics memory, CPU and thermal at a consistent low-overhead cadence (e.g. 30–60 s); collect jank/stall distributions, crash/ANR/LMK counts, thread/FD and disk trends. Compare post-warm-up windows and end-of-soak recovery, not only peak snapshots.
- Default release criteria: zero unexplained crash, ANR, LMK, stale critical display or safety regression; no persistent post-warm-up memory/thread/FD/storage growth; no material resource or p95 latency regression vs baseline. Investigate repeated regression >10% on matched runs (not a universal hardware limit); establish a feature budget from baseline before coding and tighten when evidence supports it. Existing PSS triggers (320/512 MiB) are emergency pressure thresholds, not permission to consume that RAM. Test rapid oscillation and staged recovery; optional work yields to critical view and HOME.
- Resource quotas currently in `StorageQuota`: logs 64 MiB, address 8 MiB, owned recordings 1 GiB, screenshots 256 MiB, bug snapshots 10 MiB. Report any intended changes and active media protection tests.
- No fake measurements, inferred PASS, simulator-only hardware claim or silent waived test. Missing applicable proof stays HOLD unless explicitly deferred for merge below. Changing an acceptance threshold, removing a gate or waiving a requirement requires maintainer approval explicitly, with reason. Release remains HOLD until physical proof is supplied. Do not enable a new service, install to the real car or release without authorization.
- Use [official Android car app quality guidelines](https://developer.android.com/docs/quality-guidelines/car-app-quality) for distraction principles only: this is a custom HOME launcher, not an Android Auto/AAOS app. Do not import incompatible car APIs or assume Google Play certification.
- Existing historical measurements: [resource-manager plan](../../.hermes/plans/2026-12-20_resource-manager.md). The plan explicitly identifies the lack of a physical 4 GiB soak. Existing test code and current source are the authority for present behavior.

## PR evidence

The CI evidence gate checks format/status and changed paths; it cannot prove results are truthful. Attach reviewer-accessible, redacted logs and screenshots, not raw sensitive data. Document performance and UX impacts even when unchanged. A green format check is not a safety certification. Configure the two workflow jobs as required checks in branch protection if desired; this PR does not change repository settings.

Under the 2026-12-29 directive, the solo owner tests builds on their own VF3 and files defects as GitHub issues. Runtime changes require Performance and Driver UX, plus Soak for high-risk paths identified by `scripts/shift_left_gate.py`. Only these physical checks may use `DEFERRED` for merge. Give each its own on-car checklist and issue commitment, e.g. `Performance: DEFERRED | On-car compare HOME startup and PSS against baseline, file bugs as GitHub issues`. Reviewers verify the plan and all off-car evidence. Deferral never implies PASS or waives driver safety or capability checks.

For Android checks, supply one visible line per gate. Use PASS with actual results for applicable Unit and Build, including lint. Use N/A with a reason only for unaffected checks. NOT RUN blocks merge. Skill integrity must pass.
Documentation-only changes skip Android build automatically. A separate CI job runs the Android JVM tests, lint, debug/release assembly and instrumentation compilation for runtime, Android test changes, and changes to the Android CI workflow itself including when declared evidence is incomplete so CI can supply initial evidence; test-only and CI-workflow-only changes require Unit and Build evidence, not new physical measurements unless applicable. CI also runs the AutoCan simulator JVM tests, builds its debug APK and assembles the baseline-profile test module. A failed evidence gate still blocks merge.

Every PR additionally requires [independent exact-head review, a relevant documentation update and a mock-first approval gate for UI changes](review-fix-loop.md). These are format/file checks, not a substitute for authentic evidence. Any subsequent commit invalidates previous review; the merge coordinator rechecks actual CI results on the current revision.
