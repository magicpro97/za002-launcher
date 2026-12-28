# CI test-only APK artifact (explicit owner opt-in)

An owner-authorized same-repository PR may opt in to an **encrypted** Actions artifact by
adding both exact single-line markers to its PR body (replace placeholders):

```
<!-- Test APK artifact: YES -->
<!-- Test APK recipient: <lowercase DER certificate SHA256> <single-line base64 DER public certificate> -->
```

No artifact is uploaded for other PRs or forks. The delivery operator generates and
retains a one-time RSA3072 private key outside CI. Only its valid self-signed public
certificate (canonical DER, at least RSA2048, fingerprint-pinned) is included in the PR.
For example, the public DER fingerprint is the SHA-256 of the exact DER bytes, and the
base64 is the canonical no-whitespace encoding of those same bytes. Never include a private
key, passphrase or long-lived credential in the PR or workflow. The script reads the event
JSON as data (not shell interpolation), requires one exact marker each, checks same-repository
head, rejects missing/duplicate/malformed markers, fingerprint mismatch, trailing bytes,
weak/non-RSA or invalid certificate, and uses offline OpenSSL validation without CA
network retrieval. The recipient private key is not available to CI. The existing Android JVM tests, release
lint, debug/release assembly, instrumentation compilation and AutoCan/baseline-profile
builds run unchanged before staging. If these commands fail, the artifact steps do not run.
The evidence/merge/physical gates remain unchanged: a passing build may be a test candidate
while required physical evidence remains HOLD, never release approval.

The Android job tests GitHub's PR merge checkout. The staging script requires its Git tree
to exactly match the PR head's tree and the PR head to be an ancestor of the tested
commit; otherwise staging fails instead of delivering a mixed revision. Because the existing
Gradle version/name derive from the **actual tested checkout**, the manifest records both
full commit SHAs and common tree SHA, and validates the filename and actual versionCode
against the tested commit. This is exact-source provenance, not a claim of byte-identical
reproducibility across separately signed runs.

Only the single already-built arm64 optimized release-variant APK is staged. The official Android command-line
[APK Analyzer](https://developer.android.com/tools/apkanalyzer) manifest scalar commands
validate actual package, versionCode, versionName, exact minimum SDK 29 and target SDK 31.
No inferred SDK defaults and no ambiguous/multiple values are accepted; check exact native
ABI directly from the signed APK ZIP's packaged `lib/<abi>/` entries. A bounded CI diagnostic
reports only these validated public build metadata fields or the failing attribute name, never
a raw manifest dump. Run 52232018729 completed all Android verification commands but the
prior brittle aapt2 badging line parser rejected the APK minimum SDK display format; this
revision replaces that parser, not the min/target/ABI requirements.
`apksigner verify --min-sdk-version 29` must succeed. A second verified invocation
with `--print-certs --print-certs-pem` derives the actual single signer's SHA-256 from
canonical DER, independent of console labels. Malformed or multiple signer PEM blocks
are rejected. If PEM mode is unavailable or emits no PEM, the encrypted intermediate alone
may be stored with null digest and `needs_local_cert_extract`; it **must not be delivered**
until the recipient independently verifies the exact APK hash and signature for API29,
extracts a single signer certificate, and computes and records the actual digest.
`verified_single_pem` records successful CI extraction, not upgrade compatibility. A deterministic, bounded ZIP contains precisely the APK, its SHA-256
in `SHA256SUMS`, and `manifest.json` with source, signing and recipient-certificate fingerprint. Before any upload,
OpenSSL CMS encrypts that ZIP with authenticated AES-256-GCM to the verified recipient
certificate, producing one DER `.zip.cms` ciphertext. The private temporary staging
directory (including ZIP and copied APK) is removed on success or exception; the normal
Gradle output remains in its standard CI build directory and is not uploaded separately.
The sole uploaded file is ciphertext, never the ZIP or APK. Missing OpenSSL, certificate
validation, staging or encryption failure blocks upload. It contains no keystore,
secrets, local.properties, Drive credentials, install scripts, or logs. Current project
release variant uses debug signing for measurement. For the explicitly opted-in, owner-created same-repository integrated test PR #19
(`test/integrated-network-log`), the Android job restores the existing
`ANDROID_DEBUG_KEYSTORE_B64` debug key in its temporary runner before Gradle runs.
Missing configuration fails this opted-in build; normal non-opted-in tests do not
restore the shared key. No additional secret access is authorized. Build code on
that runner can read the key; only opt in after independent exact-head review, and
remove opt-in when finished. The branch/PR restriction is not an immutable SHA review
gate: same-repository collaborators with workflow write access remain trusted.
The job prints the verified release APK certificate SHA-256 regardless of opt-in.
The previous delivered APK's verified certificate digest is
`a70c71dc06ad28257e902db918f26cd9f66b42f24af63a1221686b6398edcce0`.
For #19, a different digest or unverifiable signer is a delivery HOLD, not an invitation
to change keys. The encrypted artifact policy and all runtime/physical HOLDs remain
unchanged.
**Do not assume in-place upgrade compatibility**.
Compare package, versionCode and signer SHA-256 to the user's existing installed APK or
known prior APK before any installation. If signing differs or compatibility is uncertain,
do not install over the current app; no uninstall, key acquisition, or re-signing is authorized.

Retrieve the ciphertext from the applicable exact-head workflow run. Decrypt locally
with the one-time matching certificate and private key; require successful CMS authentication
and reject any malformed archive before verifying its manifest, source/commit and SHA-256.
Transfer the validated APK and provenance privately to the owner only as separately
authorized. The separate synthetic host tests generate disposable fixture keys solely in
temporary directories and verify round-trip, tamper/wrong-key authentication failure and invalid-recipient rejection; those keys are
not the actual delivery recipient and are never uploaded. The Actions artifact is not a GitHub Release, public share
link, production signing or deployment. Artifacts on a public repository may be accessible to
authenticated GitHub users; the three-day retention limits retention, not access.
The artifact is encrypted for the one-time recipient before upload, so the APK and manifest
are not distributed as public plaintext. Use only already-public project source, no private
credentials or data. No CI Drive connection.
A successful CI artifact is not physical performance, UX, 10-hour soak, or vehicle safety
evidence; [quality gate](quality-gate.md) HOLD still applies.


On the combined updater test-only branch the encrypted staging invocation has
minimum test delivery versionCode 412, strictly above previous delivered 411.
It rejects insufficient tested full-history commit count before packaging and
still requires actual APK versionCode equal the tested count; no release sequence
or current installation claim follows. Signing scope, ciphertext-only delivery,
explicit same-repository opt-in and all CI gates are unchanged.
