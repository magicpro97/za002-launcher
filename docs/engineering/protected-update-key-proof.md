# Protected updater key correspondence proof (non-release)

The owner-provided local-agent receipt says protected environment
`za002-stable-release` contains `ZA002_UPDATE_SIGNING_KEY_PEM`. The reviewed
public verification pin is now checked in, with DER SHA-256
`1552fa100bc8dfbb00c28a76077de3eeda60318cccd8c7d754ae501faf742e1a`.
The receipt and public pin alone do not prove the protected private key
corresponds. This isolated workflow candidate exists solely to obtain a
**non-release key correspondence proof** later, after separate authorization.
It does not sign any release manifest, APK or provider object, publish
anything, configure credentials, change Android runtime/consent/UI, access
a device, or authorize a stable release.

## Protection and exact dispatch boundary

The workflow `.github/workflows/protected-update-key-proof.yml` accepts
manual `workflow_dispatch` only, without inputs. No PR, push, schedule,
caller-provided payload/challenge, arbitrary key selector or release step.
Both jobs are Ubuntu hosted runners with read-only contents permission,
five-minute timeouts each, and one noncanceling concurrency group. Checkout
is pinned to the official action commit for v4.2.2
`11bd71901bbe5b1630ceea73d27597364c9af683`, exact event SHA, no persisted
credentials. The preflight job has no environment or private-key reference.
The second job requires the explicit protected environment
`za002-stable-release` and its existing enforced approval/branch policy.

Before and after the environment approval, and immediately before private
key consumption in the proof step, the helper rejects any mismatch in
canonical repository, main ref, dispatch event, workflow path/ref/SHA,
empty-input dispatch context, local exact clean checkout and source tree.
It queries only the canonical GitHub main ref and corresponding commit/tree
using the job's read-only token and bounded HTTPS requests, refusing redirects
and checking main again after tree readback. A queued dispatch that is no
longer current, fork or nonmain dispatch, unexpected inputs, dirty checkout,
missing response or stale/mismatched tree is rejected. There is no retry or
branch/client workaround. These are instantaneous identity checks, not a lock
on future main advances.

Before **any actual dispatch**, independently verify the live protected
environment remains restricted to exact main, requires owner approval and
has no unauthorized administrator bypass; the workflow cannot authenticate
its own environment settings. The owner must authorize the actual proof run
and personally approve its protected deployment gate. A successful/skipped
workflow alone does not constitute proof: confirm the exact reviewed main
SHA, both actual guard jobs, protected deployment approval and the final
proof step's successful receipt.

## Fixed nonmanifest challenge

Only the final proof step references the named protected PEM secret; its
first operation freshly verifies the same guard before consuming it.
The script extracts exactly one checked-in public pin literal, checks its
canonical named P-256 DER91 form, approved fingerprint and actual public
point. It accepts only one bounded unencrypted EC/private PKCS8 PEM block,
rejecting missing, encrypted, malformed, multiple or oversized input. It
checks the actual private key and derives its public DER, which must match
the approved pin bytes exactly. An alternate valid key/curve cannot pass.

The sole signing operation is SHA-256/ECDSA on fixed binary bytes
`ZA002-PUBLISHER-KEY-CORRESPONDENCE-PROOF-V1\0NON-RELEASE\0`.
This is domain-separated and is **not** the Android canonical ASCII schema-1
manifest. No caller data, APK, release sequence, version, URI, object or
manifest is signed. Detached response bytes are verified locally against
the approved public pin only. There is no command-line PEM/response, secret
echo, artifact upload, Drive connector, provider credentials, release
configuration or output containing a signature. The child tool environment
contains only required local execution settings, never the proof token,
private key or unrelated secrets. Tool failures/timeouts give generic
rejection; the only successful final output is `PASS public fingerprint`
and the already public fingerprint.

The temporary proof directory is private and outside the checkout; all
temporary PEM, public key, challenge and signature files are exclusive,
owner-only writes. Scope cleanup runs on success and failure; abrupt process
termination may leave local temporary bytes until the ephemeral hosted
runner is destroyed. This is not a claim of guaranteed secure erasure from
process memory/storage. No caching or persistent artifacts are configured.
The secret is never printed or included in a manifest, receipt, or remote
file. This helper must not be run using a real key in a developer checkout.

A successful protected receipt proves only that the approved corresponding
key was possessed for this exact non-release challenge at that time. It is
not an actual APK verification, release authorization, stable feed setup,
runtime/vehicle/source compatibility, or permission to publish or install.

## Verification and limitations

Host tests use only ephemeral synthetic P-256/P-384 fixture keys, a local
synthetic Git checkout and fake API responses. They verify exact guard,
fork/ref/event/workflow/input mismatch, dirty checkout, stale main/tree and
main advance during guard, strict PEM/pin and wrong key/curve rejection,
domain-separated fixed challenge, subprocess credential isolation, timeout,
temporary cleanup and static workflow scope. They never call GitHub API,
read the real secret, dispatch the workflow, create a deployment, publish,
or touch a device. Actual protected approval/secure key proof requires a
separate reviewed current-main workflow and an actual authorized dispatch.
No Android/physical tests are applicable to this host-only proof helper.
