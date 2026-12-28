# ZA002 Launcher: mandatory agent contract

Applies to every agent, every change and review. Subagents inherit it. Read this file before editing; load matching skills below before design/code, not after review. These are project engineering constraints, not permission to deploy or operate a vehicle.

## Mission and target

Android 10 (API 29), TMAS ZA002, 4 GiB RAM, arm64, 1600×720 mdpi landscape; a normal Android HOME app, not Android Automotive OS. Intended continuous operation **10+ hours/day**, including heat, low memory, network loss, camera/USB disconnects and competing navigation/media apps. Protect driver attention, OEM reverse/camera priority and responsiveness ahead of visual polish or optional features. Compile/target SDK and actual dependency versions come from Gradle, not historical README examples.

## Mandatory shift-left gates (in order)

1. **Understand:** inspect relevant call paths, actual owner/lifecycle, tests and existing policy. Record goal, non-goals, affected device states, failure modes and risk before implementation. Do not guess vendor contracts. No behavior changes outside scope.
2. **Design:** for every new or changed resource, specify ownership, startup/stop conditions, worst-case rate/concurrency, buffer/cache limits, timeout/retry/cancellation, memory/CPU/thermal pressure behavior, recovery and observability. For UX, write the parked/idling/moving/reverse/stale-state matrix first. See [engineering gate](docs/engineering/quality-gate.md).
3. **Test first:** add regression/boundary tests before fixing a bug; reproduce the failure when feasible. If test-first cannot reproduce hardware behavior, document why and define evidence before editing. Keep domain policy independently JVM-testable. Cover normal, degraded, repeated transitions and cleanup.
4. **Implement:** small, measured changes, reuse existing owners and policies. Follow rules below. Never weaken test assertions, safety gates, lint or budgets to make a change pass.
5. **Verify:** run the gates and record actual commands/results at the exact revision. Compare against the base on the same device/scenario/build type; screenshots are not performance evidence, emulator is not physical-car certification. Missing required evidence = HOLD, never PASS. A source-only review is not authorization to merge, deploy, install or test while driving.

## Capability-first feature rule (mandatory across devices and ROMs)

- Design every feature for its declared supported device/API/ROM range, not one car or one firmware. Separate portable policy from platform adapters; do not infer support from a model name, OEM string, one successful setup or the HOME role. Document API-level differences and supported/unsupported/unknown cases before implementation.
- Automatically discover each optional capability independently at initialization or an appropriate lifecycle/platform event, using documented public or explicitly authorized OEM APIs and **read-only** evidence of required hardware, legitimate existing access/permission/role and readable real state. Do not require manual per-vehicle configuration or physical certification before designing reusable feature policy. If legitimate read-only discovery is impossible, fail closed and record the missing evidence; separately authorized read-only device evidence may supplement discovery. No active state-changing probe, hidden API, shell/root, privilege acquisition or permission/interlock bypass to discover support. Least privilege: no new permission, service, role or dependency without the existing review/approval and cost requirements.
- Unknown, denied, missing hardware, revoked access, stale/conflicting evidence or unsupported = unavailable. Hide only the affected optional control or use a documented safe fallback; preserve essential features and unrelated controls. Never report simulated, optimistic or fabricated success as real state. Recheck capability and existing safety/park authorization at execution, and confirm actual state after an authorized explicit action. No deferred action that becomes eligible later, or attempted write when unavailable.
- Re-evaluate using bounded, event-driven/lifecycle-scoped mechanisms; cancel and unregister on teardown and do not continuously poll, retry automatically or create competing monitors. Test supported, unsupported, unknown, permission revoked, missing hardware, API/ROM variation, state transitions and no write when unavailable. Source/host/simulator design evidence is not proof of physical support for every ROM or device. Follow [capability-first checklist](docs/engineering/capability-first.md); retain EBS-1, mock-first, CI, resource/safety/performance and physical HOLD gates.

## Hard runtime rules

- Never block main/Compose rendering with disk, network, binder waits, inference, bitmap decoding, locks or sleep; demonstrate execution context through callers. Do not move attached View mutations off main. Keep hot paths allocation-light; remove redundant emissions, recompositions, draw calls and polling; measure instead of guessing.
- One explicit owner per camera/GL context, ImageReader, Image, buffer, interpreter, USB connection, receiver/listener, coroutine job, wake lock, media/projection session, socket and timer. Release in finally/lifecycle on cancellation and error, idempotently. No unbounded queues, caches, retries, executors, jobs or retained Activity contexts; prefer bounded latest-frame mailboxes over accumulating stale work.
- Reuse `ResourceManager`, `Za002App`, `TrimCallbacks`, `ThermalAdasPolicy`, `AndroidThermalMonitor`, `CameraCoordinator`, `CameraDemand`, `StorageQuota` and `HousekeepingWorker` instead of competing monitors. No always-on work unless justified; use explicit demand, shared producers, event-driven updates and bounded backoff. Preserve existing 320/512 MiB PSS soft pressure triggers, staged 60 s recovery and app-owned storage quotas pending physical-device evidence. These triggers are not target memory budgets. Do not treat UI-hidden as system memory pressure.
- Every recurring producer must have NORMAL / REDUCED / SUSPENDED behavior and documented demand priority: essential HOME/vehicle state and OEM camera handoff first, user-visible interactions second, optional inference/animation/enrichment/diagnostics last. Coalesce or stop low-priority work when invisible, idle, under pressure or overloaded. Prefer measured queue depth, frame deadline misses, thermal/available RAM and actual demand over fixed polling. Recover gradually after sustained relief; never let adaptation oscillate, queue work for later bursts, or starve critical paths. No background work solely to monitor another monitor.
- Under pressure shed optional work first and make degraded or unavailable states explicit; never silently reuse stale camera/detection/vehicle data or treat missing values as safe. Preserve OEM handoff, reverse/turn preview precedence, camera freshness, HOME/boot and cancellation semantics. Do not alter vehicle control, bypass interlocks/permissions, replay projection consent, kill other apps, change OS governor or force reboot to recover resources. Permanent ANRs and crashes remain OS recovery responsibilities.
- No new dependency, native library, background service, exported component or permission without measured/justified cost and target API 29 compatibility. No secrets, sensitive vehicle/location data or raw recordings in committed diagnostics. Use existing bounded logging; never log every frame indefinitely.

## Hard driver UX rules

- Use existing `DrivingLock` / `DrivingState` as the source of parked authorization. Only fresh, confirmed P + zero speed + no reverse permits complex interactions. Unknown, stale, conflicting and idling states are restricted; GPS zero alone is not parked. Re-evaluate at execution and on state changes, not only when opening screens.
- When moving/reversing/unknown, block typing, setup, calibration, drag/reorder, multi-step settings, video/content browsing and destructive confirmations. Do not add distracting popups, animations, dialogs, ads, new notifications or automatic focus stealing. Preserve essential single-action functions and unobscured reverse/OEM/vehicle information; no unexpected navigation or accidental repeated taps.
- Use large targets (project design minimum 48dp, prefer 64dp for frequent driving controls), adequate spacing, high contrast and concise text; never color alone. In day/night and 1600×720 landscape, verify hit targets, focus/back, readability, interruption and camera overlays. Prefer one tap and immediate clear feedback; expose complex features only when parked.
- Test transitions while a panel is open, including stale/disconnected CAN and reverse. Treat a real vehicle as stationary bench/HIL; do not ask a driver to operate test UI while moving. No claim of safety certification based on screenshots or simulated signals.

## Skill routing

Vendored upstream skills are read-only reference/tooling, pinned in [lock](docs/engineering/android-skills.lock.json). Read the SKILL.md and relevant references before the affected design. Do not automatically run third-party scripts or install tools/dependencies; first inspect and obtain any needed permission. No copying external docs blindly or uploading source/trace data. Local device and safety contract wins over generic recommendations.

| Change | Required upstream skill(s) |
|---|---|
| Compose/UI/layout/state | [.agents/skills/jetpack-compose-performance/SKILL.md](.agents/skills/jetpack-compose-performance/SKILL.md), testing-setup |
| Main thread/services/locks/IPC/coroutines | [.agents/skills/anr-audit-and-fix/SKILL.md](.agents/skills/anr-audit-and-fix/SKILL.md), android-profiler |
| Image/bitmap/GL/camera memory | [.agents/skills/bitmap-memory-analyzer/SKILL.md](.agents/skills/bitmap-memory-analyzer/SKILL.md), android-profiler |
| Resource, CPU, memory, thermal or jank | [.agents/skills/android-profiler/SKILL.md](.agents/skills/android-profiler/SKILL.md), anr-audit-and-fix |
| Dependencies/build/shrinking | [.agents/skills/r8-analyzer/SKILL.md](.agents/skills/r8-analyzer/SKILL.md) |
| Any behavior change/new feature/defect | [.agents/skills/testing-setup/SKILL.md](.agents/skills/testing-setup/SKILL.md) |

Read [quality-gate.md](docs/engineering/quality-gate.md) for mandatory evidence and release rules. Follow the PR template. Do not merge or release when runtime evidence is missing or regressions remain.

## Review/fix loop (mandatory for every change)

Follow [review-fix-loop.md](docs/engineering/review-fix-loop.md) and the mandatory [evidence-based review standard (EBS-1)](docs/engineering/evidence-based-review.md) before any review. Cite applicable rubric IDs and exact-revision evidence, distinguish observations/inferences/hypotheses, and do not treat preference or conjecture as a defect. Independent review on every exact head SHA is required, including re-review after each correction; each change must update relevant documentation. CI must be green and applicable evidence complete before an authorized merge. No self-review or merge on stale checks. UI or interaction changes require a visual mock + driver state matrix submitted to the owner and explicitly approved before code; merge the approved mock record via a separate documentation-only PR first. Stop if approval or real-device evidence is missing.
