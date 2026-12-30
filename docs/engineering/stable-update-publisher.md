# Offline stable updater publication boundary

This is **host-only preparation** for the approved private updater, not a
production signing key, stable feed, provider authorization, Android enablement,
or deployment workflow. Existing main CI already verifies and delivers ordinary
APK builds to Drive; that anonymous download is not a trusted stable feed,
owner approval, physical release result, or installation authority. Keep the
stable publication authority separate from PR jobs and automatic main builds.

## Exact format and local staging

`scripts/stable_update_publisher.py` stages and validates the same canonical
record as the Android `UpdateManifest.kt` verifier: 18 ordered printable ASCII
fields and a final LF; schema 1, stable channel, package
`com.magicpro97.za002launcher`, minSdk29/targetSdk31/arm64-v8a; positive
versionCode (Android int), independently allocated releaseSequence (signed long),
canonical numeric versionName, exact APK bytes and lowercase SHA-256, the
expected existing APK signer digest, exact revision/tree and CI run,
`apkVerification=apksigner-api29`, expiry strictly future and at most 30 days,
and the immutable hash-derived object name. Detached ECDSA SHA-256 is strict
DER over those exact bytes. The independently trusted public input is a
91-byte canonical named P-256 uncompressed SubjectPublicKeyInfo DER; the private
signing key must match it, be a single regular owner-only file outside **both**
the script checkout and the supplied source checkout, with no path alias;
ignored files inside a clean source checkout are not exempt. The protected
operator must keep the key out of any other repository too. It is never copied
into the stage, displayed or committed. This
tool does not create production keys or select/provision app trust.

The tool independently copies the APK into a private bounded snapshot (128 MiB
max), confirms exact CI receipt byte count/hash, invokes the protected SDK's
`apksigner verify --min-sdk-version 29 --print-certs` and checks exactly one
matching signer, then `aapt dump badging` to corroborate actual package,
versionCode/versionName, minSdk/targetSdk and sole ABI. No archive metadata
alone is considered signature verification. It checks the local source
checkout is clean, matches the receipt revision/tree, has the expected origin,
and the revision is reachable from the local origin/main reference. **A local
ref/JSON receipt can be stale or forged:** the tool does not fetch GitHub,
authenticate the receipt or prove the physical/review/owner assertions.
Independent authoritative collection by the future protected promotion
workflow/operator is mandatory, not optional.

A new owner-only output directory contains exactly:

* `za002-update-<apk-sha256>.apk`
* `za002-stable-manifest-v1.txt`
* `za002-stable-manifest-v1.sig`

Exclusive directory/file creation forbids overwrite, symlink targets, mixed
entries or arbitrary object paths. After staging, independently validate the
trio using only the public key, actual receipt/ledger, source checkout and SDK:
strict manifest, detached signature, exact metadata and certificate verification,
byte/hash comparison and readback consistency. Failure leaves no authority to
publish; a private partial directory may remain and must not be treated as a
release. Final CLI expiry is rechecked at completion. No network, remote
storage, credential retrieval, HTTP endpoint, shell command from a receipt,
or automatic release is implemented.

## Protected inputs and allocation (not a live configuration)

The intended operator uses a protected manual stable promotion environment
with exclusive concurrency, independently controlled verification tools,
strictly limited APK access and separate restricted feed-writing authority.
No new GitHub environment, approval, secret, service account, permission or
public link is created by this change. Keep all protected inputs outside the
repo and any distributable directory.

The owner approved **promoting the exact APK already tested** on 2026-12-30
at 14:27 ICT ("Duyệt nguyên APK đã test", approval reference
`Sentinel_d3539eec27e88191960540a4bbf9d8e8`). This is the policy decision,
not approval of any particular production artifact or a physical PASS.

Protected receipt and ledger schemas are now **2**; the signed Android
wire manifest stays schema 1, unchanged. The previous high-water ledger has
exactly the following JSON fields:

- `schema=2`, `channel=stable`, `versionCode` (positive last stable version
  or explicit initial floor), and `releaseSequence` (last allocated sequence,
  0 only at initial provisioning).
- `maxDeliveredVersion` and `maxInstalledVersion`: independently verified
  highest versionCode delivered through any channel and highest actually
  observed installed version, respectively. Only authoritative evidence of no
  observed installation permits installation floor 0, never an unknown floor.
- `maxDeliveredArtifact` and `maxInstalledArtifact`: each null only when no
  exact prior identity can be independently established, otherwise a verified
  identity object at its corresponding floor. Each object has exactly
  `package`, `versionCode`, `versionName`, `minSdk`, `targetSdk`, `abi`,
  `size`, `sha256`, `signerSha256`, `revision`, `sourceTree`, `ciRun`,
  `ciAttempt`, `apkVerification` and a nonsecret `evidenceReference`.
  The protected authority authenticates each observation; its string reference
  and JSON shape are not independent proof.

The candidate must exceed the last stable version and have a strictly newer
releaseSequence. A version above **both** independently verified delivery and
installation floors is permitted only when no prior delivery/installation of
that candidate has actually been observed. A version equal to the maximum
floor is permitted **only for the identical previously tested APK**: every
floor equal to the candidate must have exact matching prior identity (including
CI run attempt, SHA, size, signer, revision and tree); missing, conflicting,
different or ambiguous identity rejects. Any candidate below either floor,
at/below stable version, or replaying sequence rejects. Do not rebuild/relabel
the tested APK. Git commit count is not a stable release sequence.

Schema 1 lacked an independently verified installation floor and CI attempt;
the helper deliberately rejects it rather than inferring a migration. The
protected operator must verify the actual current stable allocation, all
delivery/install high-water marks, and authentic exact artifact observations,
then explicitly migrate to schema 2 without lowering any known value. The
delivery floor must at least cover 419 from the earlier probe build, but
the current floor must be independently established anew. Never omit a known
physical installation or delivery to force the greater-than path. An unknown
floor or unresolvable conflicting evidence is HOLD.

Before staging, take the protected publisher lock, independently load/read
back the authoritative high-water state, reserve a strictly newer stable
version/sequence for this exact artifact under the rules above, preserve a
**private previous-state snapshot** for this tool, and durably record the
reservation with the exact tested artifact identity in the protected system.
Hold the lock through publish/readback/final disposition; a failed or
interrupted promotion does not permit reusing a stable reservation or lowering
or resetting the ledger. Since this local tool is side-effect-free toward the allocation ledger,
the external authority must implement the durable locking/reservation. Do not
run parallel promotions or treat a passed local validation as an allocation.
Any ambiguity about a committed reservation or publication is HOLD and must be
reconciled under the protected lock before progressing.

The protected receipt has exactly the following fields; types are validated and
unknown/duplicate fields rejected:

| Category | Fields and required meaning |
| --- | --- |
| Identity | `schema=2`, `repository=magicpro97/za002-launcher`, `ref=refs/heads/main`, `event=push` |
| Source | `revision`, `sourceTree` exact actual reviewed and built main commit/tree, lowercase 40-hex |
| Independent review | `reviewedRevision`, `reviewedSourceTree` exactly the source identity, `crossReview=PASS`, actual `reviewReference` |
| CI | `ciRevision`, `ciSourceTree` exactly the source identity, actual positive `ciRun` and `ciAttempt`, `ciConclusion=success` |
| Release | `physicalRelease=PASS`, actual `physicalReference`, explicit owner `ownerApproval`, `physicalArtifact` (exact same complete typed artifact identity object defined above, its evidenceReference equals physicalReference), and Boolean `physicalInstallationObserved` (true when installation was observed during physical test). Receipt must independently bind that result to exact APK; if true the ledger installation floor cannot be below the candidate. Refs are short nonsecret identifiers/permalinks, no tokens. |
| Actual APK | `package`, integer `versionCode`, `versionName`, integer `minSdk=29`, integer `targetSdk=31`, `abi=arm64-v8a`, integer `size`, lowercase 64-hex `sha256` and `signerSha256`, `apkVerification=apksigner-api29` |

All entries must be collected from the **actual** authorized main run, actual
independent review and owner-approved physical release result for the exact
candidate. If a PR is squash-merged, the reviewer must independently bind the
actual resulting main revision/tree to the reviewed content; a pre-merge PR
head cannot be relabeled as the main revision. A green format/evidence gate, an old report, deferred physical
merge evidence, a main push alone, or a personally constructed JSON record
does not authorize release. Match the exact CI event commit and actual Git
tree, tested job checks, build APK metadata, verified signer/SHA/bytes, and
protected artifact identity/readback. No PR artifact, arbitrary/latest Drive
file, anonymous feed, root/ADB, or guessed source. If the current main pipeline
does not retain an independently authorized exact artifact for protected
promotion, do not sign or publish; separate owner-approved artifact transport
must be designed and verified first.

After those checks (placeholder paths only; do not run with a real key until
the separate protected environment and explicit actual release authorization
exist), the offline manual invocation is:

```bash
python3 scripts/stable_update_publisher.py stage \
  --receipt /private/verified-receipt.json \
  --ledger /private/previous-high-water.json \
  --source-checkout /private/exact-clean-main-checkout \
  --build-tools /private/pinned-sdk/build-tools/SDK_VERSION \
  --apk /private/exact-main-release.apk \
  --private-key /private/ephemeral-publisher-key.pem \
  --public-spki /private/independently-pinned-p256.der \
  --release-sequence RESERVED_SEQUENCE \
  --expires-at EXPIRY_EPOCH_SECONDS \
  --output /private/new-exclusive-stage
```

The private key is not the APK signer. A separately protected manifest-signing
authority must be provisioned with owner approval and its public key pinned
and cross-reviewed in the app, never selected from the artifact or feed. The
host must use trusted OpenSSL and pinned Android SDK build-tools, the protected
staging parent must be owner-only, and the private key (protected temporary
injection) must remain outside any checkout. The tool uses no secret env vars
or token and prints only generic failure/validation state.

After independent download/readback of the publication's exact trio to a
different private directory, run `validate` with the same receipt, private
previous-ledger snapshot, exact source checkout, SDK and trusted public DER;
replace `--apk`, `--private-key`, `--release-sequence`, `--expires-at` and
`--output` with `--bundle /private/independent-readback`. No private key is
needed for verification. The same validator can be used before any feed write.
Retain evidence privately; do not print actual keys, credentials, URLs,
provider IDs or hidden app data.

## Publication order and failure plan (future separate authorization only)

1. Independently verify the canonical private stable destination's ownership,
   access policy and read-only authorized app access. Do not use the ordinary
   APK delivery folder, public/anonymous links, arbitrary URI, open sharing or
   the inert capability probe folder. No actual provider is established.
2. Under the protected allocation lock, upload the **immutable hash-named APK
   first**. Refuse a collision unless independent readback proves exact object
   bytes/hash; never overwrite a different object with the same name. Confirm
   exact object readback size/hash and independently verified APK signature.
   Keep the prior coherent record intact while staging.
3. Only after object verification, replace the canonical manifest and detached
   signature using the authorized destination's appropriate restricted,
   audited writes. There is no cross-provider atomic pair guarantee; a mixed
   old/new pair fails app signature validation. Do not advertise the release
   until complete, coherent provider listing/readback proves exactly one of
   each selected name and the exact current trio. Download the three objects
   into a new private directory through independently authorized readback and
   run the offline public-key validator above. Reject duplicates, partial or
   incomplete provider results and unexpected object identity. Keep total
   directory entries within the app's 128-row bound. Retained old immutable
   hash objects must not be selected as current and may not be shared or
   silently deleted; any retention cleanup needs authorized policy and verified
   existing releases, outside this change.
4. On any mismatch, transfer failure or ambiguous result, stop advancement;
   do not manufacture a successful receipt, lower sequence/version or silently
   resurrect an older record. Reconcile the actual remote state under the
   protected lock; the next allowed promotion uses a newer allocation. App
   trust, source, package integrity, parked install permission and readback
   remain independent gate decisions.

## Verification and limits

Offline tests use a **synthetic archive fixture**, fake SDK tool outputs
asserting exact API29 command shape, a temporary synthetic Git checkout, and
ephemeral real P-256 fixture keys generated by local OpenSSL outside the repo.
They check canonical format, strict DER, key matching, actual-byte hash/size
comparison, fake tool failure/ambiguous signer/metadata, checkout/review/CI
identity, strict receipt JSON, immutable names, path/symlink protection, sequence
and version replay, expiry, extra files, and corrupted/mixed bundle readback.
These do not establish an actual APK signature, actual CI run, production trust
root, private provider compatibility, cloud receipt or physical release. The
future workflow is **not configured**, and neither this script nor its tests
use a real key, upload anything or contact a device.


## Exact-tested artifact policy regression

Synthetic host fixtures cover equal verified delivery, equal verified
installation, both equal with matching identity, missing/different identity at
either floor, different CI attempt, higher observed delivery/installation,
stable/sequence replay, mismatched physical artifact and a physical test
installation omitted from the ledger. The signed schema/field order is
unchanged; equality without a protected receipt is rejected. Actual
artifact authentication, authoritative high-water migration, protected
allocation and publication remain outside this offline implementation.
