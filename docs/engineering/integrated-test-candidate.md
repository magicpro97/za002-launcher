# Network v5 + auto-log sync integration — test-only (HOLD)

The combined candidate is intentionally separate from both feature PRs and production
main. Base `08c72deb9f1c7303320dae425b0be43bb247d573` includes the exact mock
approvals. Merge inputs are network v5 PR #14 exact head
`4dd1b76618fee2a715d966c2a0dec85dac4c2920` and auto-log sync v1/v1.1 PR #17 exact head
`0996bd6e94af5ac91b1b5aa92fe9b5a3ddf18844`. The sole merge conflict was independent
composition-root imports, injections and process start calls in Za002App: keep both.
The [network mock v5](../mockups/network-capability-v5/README.md) and
[log sync v1](../mockups/auto-log-sync-v1/README.md) /
[v1.1](../mockups/auto-log-sync-v1-1/README.md) remain immutable. No new UI.

The narrow integration bridge maps actual categorical network observations and terminal
outcomes to the previously checked typed journal schema. Raw logs continue separately
unchanged; fake raw strings or crash continuations cannot become export evidence.
The one-shot capability marker may precede consent, and the bounded typed queue may drop
optional events. There is no retroactive or manual-copy workaround. Privacy scope,
same-generation provenance, no IDs/credentials, no active capability probing, explicit
parked consent, ownership, no replay and provider-vs-cloud verification remain intact.

Actual cloud arrival remains unverified. SAF folder provider must support a legitimate
user-granted writable tree; no Drive REST OAuth/token path, no hardcoded ROM, and no
claim that Drive is supported on the real launcher. The existing Android CI gates
(including JVM, lint, build and instrumentation compilation) must face the combined
source tree again, followed by independent exact-head review. Physical UX, parked
permission behavior, performance, memory/thermal/load and 10+ hour soak remain HOLD.

CI artifact opt-in follows [the existing encrypted test-only workflow](ci-test-apk.md).
A new recipient certificate must be supplied by the authorized artifact recipient for
this run; no recipient credential is stored or reused in the repository. Only CMS
ciphertext is uploaded after complete applicable CI success and exact source provenance
verification. Do not deliver to Drive until the exact APK hash, package/version, SDK/ABI,
actual verified signer and release-candidate restrictions are independently checked.
The CI signer is ephemeral by default; the authorized #19 existing signer restoration gate is described below. Actual currently installed signer/version must not be inferred from a previously delivered APK.
No release, production merge, install, resign or vehicle interaction is authorized by
this branch.


## Combined updater capability bootstrap — test only, HOLD

Updated integration includes exact current main `907928ab34f81ab40e9b22f4981b1899c08c9249`
and reviewed feature inputs network #14 `60616634831d05efd98f806fe6101b6a8f51113d`,
log sync #17 `2c45f840717de5c3c17775fee5f4b4f4aa9db082` (already ancestor of #19),
prior test-only #19 `69ec567edca180325d760b80d82b6de8d3422d77`, and published
updater #28 `a68b1594177e465519a014157da123fa4b74638b` (tree
`84e9a59e60a4c0db74d16b3fbbfaa3ed0e70dcfe`). Current #14 relative to the #19
network parent adds only the already-approved log v1.1 mock record (no runtime delta).
Conflict resolutions preserve the single read-only successful resource sample and
typed ResourceManager producer, all separate composition owner registrations,
existing network behavior and the two approved sibling settings entries.
[Updater settings v1](../mockups/auto-update-v1/README.md) and
[HOME v2](../mockups/auto-update-home-v2/README.md) records are unchanged. No
new visual or action beyond existing approvals. The updater trust key/full verifier
remains unavailable; no production feed, installation or READY indication.

Shared process-singleton optional IO admission has exactly one CAS token and no
queued transfer. A diagnostic batch (including provider create/readback), advisory
provider query and updater probe/check/stage/restore/explicit verification/installed
proof cannot overlap. The actual operation owns its token; advisory timeout does not
release a still-running provider call. Cancellation callback is serialized with
worker signal teardown and can hold the shared token through actual quiescence;
no hard deadline is claimed for blocking platform IPC. Busy updater admission
does not spend the durable daily stamp; busy log batch also consumes no interval.
The next log interval is reserved only after matching durable valid batch admission;
contention reevaluates on existing coarse events, with no catch-up. Restored log
consent can reevaluate pre-admission contention on existing resource samples until
one actual provider query is admitted; a failed/timeout query, revoked consent or
epoch change is never retried by this path.

Explicit persisted grant ownership uses its own shared process-singleton
nonqueued transaction, separate from optional bulk work. Acquire only after local
mutation guard and same-feature quiescence; hold through OS grant read/take/release
and durable ownership bookkeeping. Consult the other feature's bounded durable
claim under that token, even if the OS currently reports no grant: a same-URI
claim, an interrupted acquisition or unknown/corrupt ownership cannot be borrowed
or revoked. A successful OS release with failed durable clear remains a reservation;
prevent a subsequent feature acquiring that URI and a stale owner later revoking it.
Recheck real parked and exact cross-owner claim before OS mutation; ambiguous grants
are preserved. OFF locally vetoes and persists disabled/guarded before trying
cleanup; if transaction contended, ownership unknown or quiescence incomplete,
report paused/incomplete cleanup, no queued revoke or false grant removal. A fresh
explicit parked action is required for cleanup recovery. No new broad permission or
UI. Other platform actors cannot be inferred from a URI; unknown remains denied. No new timer/service/poll
or additional network callback. Essential HOME/camera/real parked and pressure gates,
existing memory sample, network transport exclusions and cancellation remain before
each provider boundary. Shared lease is resource mutual exclusion, not a provider
latency or fairness guarantee.

Updater diagnostic bridge maps only actual in-memory typed observations, not raw
text: bounded actual SDK number, generic picker, separate existing installer
permission and system component evidence, direct network capability snapshot, and
selected-tree listing or exact inert 20-byte marker read status. No URI, name,
account, token, identifiers or APK evidence. A completed inert marker read may be
provider-cached, not live cloud proof; no active endpoint request. Existing
post-consent journal/allowlist verifies fixed field schema and producer version/revision,
with allowed bounded loss; no retroactive export of startup observations or raw
history. Fake integration regression drives a post-consent typed journal record
through the production bounded chunk/package path, fake readback digest and receipt
acknowledgment with actual test build provenance; this is not actual provider or
cloud acceptance. A positive exact inert marker establishes selected-provider read
only, not fresh remote retrieval, independent app HTTPS access, writable log
destination or trusted release. Both Drive routes failing stays UNKNOWN; no manual
copy or automatic HTTPS fallback. For meaningful first bootstrap, owner may configure approved log sync then
read-only source chooser while stationary; selected private inert fixture is not a
stable feed. Actual successful picker availability/Drive visibility, source access,
private diagnostic receipt, app-specific networking and ROM SDK remain unverified.

Owner requested a test build newer than previous delivered versionCode 411 (not proof
of the currently installed version). Retain exact tested full-history commit count as
artifact versionCode; the local integration lineage already exceeds 411. The
test-only encrypted packaging command additionally rejects any checkout count below
412, as well as mismatching actual APK versionCode. This is a delivery floor only,
not a stable release sequence or globally monotonic allocator. No change to normal
APK signing or version derivation. Existing secret restoration remains limited to
owner-authorized same-repository #19, exact preexisting branch name/opt-in; a
separate PR does not inherit access. No credential retrieval, reuse of previous
recipient key or opt-in is part of this local candidate. CI must establish the actual
verified signer and compare it to previous delivered APK and current installation
where known before delivery; no claim of compatibility from lineage alone.

The integrated tree must pass all existing Android/JVM/lint/build gates and exact
independent source review. Actual device/provider/UX, resource/thermal, 10+ hour
soak and sign-off remain HOLD. No production merge, deployment or real feed setup.
