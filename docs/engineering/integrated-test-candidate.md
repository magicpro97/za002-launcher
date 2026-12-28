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
The CI signer is ephemeral and may not be compatible with the previously installed APK.
No release, production merge, install, resign or vehicle interaction is authorized by
this branch.
