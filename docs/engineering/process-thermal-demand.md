# One process thermal demand owner

Base actual main `e8c05d24910f0448a355d7c8c271a741d4f7b0d4`.
SOURCE finding: prior `ScreenCaptureService.kt:566–570,2216–2219` solely
constructed/closed AndroidThermalMonitor and its qualified optional evidence.
DiagnosticSyncCoordinator and UpdaterOwner required that evidence before
optional admission; with camera/ADAS OFF and otherwise eligible, there was
no possible producer. No physical/provider observation is inferred.

## Resource contract and fail-closed behavior

The Hilt process singleton ProcessThermalMonitor owns the existing
AndroidThermalMonitor only on CAMERA, LOG or UPDATE demand. The owner
maintains one token per role; repeating desire is idempotent, late handle
release cannot release a successor, and optional desire never gates CAMERA.
Owner operations on main are short in-memory events. Registration, sysfs,
cancellation/unregister/join are on existing process IO; camera onDestroy
does not wait for provider cancellation or actual monitor stop. No additional
monitor, repeating timer, polling, service, dependency or permission.
The existing HAL listener/1-second tick/10-second fallback and 120-second
HAL NONE fallback window and ADAS 60-second thermal hysteresis remain intact.
Process heat is combined with ResourceManager pressure in the same existing
camera collector, preserving REDUCED/SUSPENDED inference behavior and
OEM/reverse camera priority. Optional overlap does not own or change camera
policy. Existing thermal diagnostic markers continue.

When final demand drops, invalidate optional evidence immediately, fence
late callbacks, cancel and unregister the sole monitor, then await actual
worker quiescence before any successor. If camera appears while old worker
is stopping, heat remains conservatively SUSPENDED (inference shed only,
no vehicle/camera stop or OEM suppression) until actual worker startup.
The waiting transition is explicitly logged, and existing camera watchdog
reports unavailable inference if the obstruction persists. Unlike the
previous initial NORMAL fallback, this short transition is deliberate; the
same existing fallback policy applies after actual monitor startup. If old worker is blocked, do not start a second listener; camera inference
stays conservatively suspended until actual quiescence, with a distinct
worker-wait diagnosis at the existing watchdog. If the old worker has joined
but listener removal cannot be proven, retain that exact monitor instance
and attempted registration state. CAMERA may restart one read-only legacy
worker on that same instance, using the existing tick, direct HAL reading
and legacy 10s sysfs/fallback policy, with old listener callbacks ignored;
not a new registered monitor or permanent camera denial. Legacy mode never
publishes optional evidence, even with affirmative HAL/sysfs values.
After a camera lifecycle stop and actual join, a bounded same-listener
removal retry is allowed; discard and create a normal successor only after
positive removal. No claim of actual availability or bounded OS/Binder/sysfs
call latency.

LOG/UPDATE demand is after nonthermal real parked/nonfake, current validated
unmetered direct network, NORMAL fresh memory, due work or active work,
durable source/owned grant, local disk, OEM/camera-clear and control policy.
Installed-handoff readback is local-only and needs fresh parked and memory,
without network/provider access. Demand is not transfer admission, does not
spend the daily/batch stamp and does not borrow provider authority. Actual
worker keeps the existing immutable thermal epoch, fresh NORMAL, 60s
stability (automatic transfers), actual full rechecks and shared IO lease.
Unknown, stale, denied or loss stays unavailable. End demand on watcher
cancellation, conditions lost or no due/ready/active work. No new event
producer to discover eligibility.

Optional-only qualification has a 210s no-qualified-NORMAL window (120s
HAL NONE fallback + existing normal stability/coarse admission margin)
and a 360s total session cap, then 15-minute cooldown. These are engineering
limits, not thermal safety measurements. Deadline enforcement reuses the
monitor's existing tick, independent of its blocked fallback read, and
coarse existing owner events. No per-sample restart; same desire may retry
only after cooldown on a later existing relevant event. Camera demand
bypasses optional cap/cooldown, never waits on optional provider lease.
If OS call or process dispatcher itself stalls, cleanup still fences evidence
and successor waits for actual quiescence. Freshness gates cancel admitted
optional workers on stale park/thermal evidence.

## Verification

Test-first generic lifecycle fixtures: OFF/no demand, concurrent LOG/UPDATE,
camera adds/removes without extra monitor, stale handle, blocked former
worker and late evidence, unconfirmed unregister, cooldown and camera
priority, existing-tick deadline with no thermal sample. Existing
AndroidThermalMonitor fallback/hysteresis fixture remains; no Android or
physical outcome inferred from source. Local Gradle wrapper unavailable
offline. Actual independent exact-head review and Android CI required.

Performance DEFERRED for merge only: stationary matched baseline/candidate
PSS/CPU/Binder/thermal/fallback and camera frame timing under concurrent
demands, blocked cleanup and optional unsupported/cooldown; report defects
on GitHub. Driver UX DEFERRED: stationary controlled replay including
park/idle/reverse/stale and OEM handoff; verify no camera interruption,
conservative inference loss is explicit and optional features stay hidden
or pause; file defects on GitHub. Soak DEFERRED: 10+ hour matched stationary
mixed HOME/media/camera use, transitions, heat and low-memory, FD/thread/
listener ownership, memory and stall trend, disconnect/reconnect and
shutdown; file defects on GitHub. No real vehicle access, new UI, signing,
key provisioning, stable publication or release.

### Independent review corrections

A registration add that throws after attempted addition is also uncertainty:
retain the attempted identity, disable callback acceptance and optional
evidence, use bounded existing tick read-only HAL/fallback for camera.
Actual joined worker stop precedes listener-removal retry. Same-instance
legacy camera worker may operate even if unregister failed, but cannot be
kept alive by LOG/UPDATE; no optional NORMAL in this mode. Cleanup that is
still actively blocked retains the conservative camera transition, logged
as worker waiting, not a false unsupported claim for measured severe heat.

Updater normal watch and installed-handoff readback each own generation-
fenced demand tokens with one logical UPDATE union. Readback uses one event
collector for waiting and actual local readback, per-run retry state and an
explicit existing installer event wake, not handover between a boolean CAS
and old finally. A refused/stale claim, cancelled-before-start or delayed
old cleanup cannot revoke successor demand or leave an abandoned token.
No new provider admission or attempt stamp from qualification. A testable
pure nonthermal demand matrix checks consent, real park, memory, network,
owned grant, disk, essential clearance, due/active/ready or explicitly
local-only installed readback. Thermal evidence and durable admission stay
separate. Park/pressure loss without an active batch may only be observed
by the next existing coarse resource event (~30s while healthy); do not
claim immediate monitor stop or authorize provider IO during that gap.
Additional fixtures cover same-instance legacy heat with ignored old
callback, confirmed removal enabling normal successor, early recovery
refusal and cancel-before-start, concurrent old/new request generation,
and every nonthermal demand branch.

### Final bounded review correction

Worker cleanup now reports three distinct outcomes: joined+removed,
joined+listener removal unknown, or actual join unknown. Only the second
permits same-instance camera-only legacy reuse. A thrown exception before
actual join is the third outcome: retain uncertain instance, fence callbacks,
no new or legacy worker, explicit waiting diagnosis. No nonjoining close API
remains; the prior monitor regression now calls suspend stopAndJoin. Tests
exercise a thrown prejoin failure separately from a positively joined
removal failure, the latter still permitting read-only CAMERA recovery.

Recovery ownership atomically claims or marks a distinct durable handoff
request (generation and exact handoff phase). A terminal readback atomically
releases ownership or consumes one pending changed durable request and
immediately re-reads on the same token; a callback after release claims a
fresh token. Thus a RETURNED callback during an old DISPATCHING terminal
inspection cannot be dropped by a conflated flow. Duplicate identical
requests coalesce and do not spin; no queued lease, extra worker or polling.
Only exact current token/proof/generation/handoff and non-mutating state can
project delayed hash failure or spend a bounded per-proof retry. A conclusive
same-identity readback attempt is remembered only while still current;
stale OFF, callback or cancellation cannot consume successor bookkeeping.
Matched installed metadata commit additionally requires the exact captured
thermal owner+epoch and fresh NORMAL evidence, not merely a new current
NORMAL tier. Thermal/park guard loss can consume one explicit per-proof
retry; no fabricated installation success. Regression fixtures cover both
sides of terminal callback release, stale OFF/hash return, changed owner/
epoch and prejoin cleanup exceptions. Actual Android CI still required.
