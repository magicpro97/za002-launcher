# CI test APK signing

The Android job builds the PR merge checkout. The release variant uses debug
signing for measurement. Before Gradle runs, CI restores the shared debug key
from `ANDROID_DEBUG_KEYSTORE_B64` to the temporary runner's
`~/.android/debug.keystore` (mode 600). Build code on that runner can read it.
Treat anyone who can push same-repository PR code as trusted with this key.
The mode protects against other users on the runner, while Gradle and later
steps run as the same user. Keep untrusted changes on forks. Never commit,
log or upload the key. CI needs no Drive credentials.

After Gradle succeeds, CI requires exactly one release APK and verifies it with
`apksigner verify --print-certs`. Both CI and the publisher require one signer
and recognize both `Signer #1` and newer labels such as `V3.0 Signer:`.
The job prints the certificate SHA-256 and
fails on a mismatch with the [car's signer](apk-distribution.md) when the
secret is present. Without it (for example, on fork PRs), Gradle may generate
a different key. CI warns and that build is for checks only.

CI does not upload an APK. Follow the [distribution checklist](apk-distribution.md)
before handing off a separately authorized build. A green job does not authorize
installation, uninstalling the current app or re-signing.
