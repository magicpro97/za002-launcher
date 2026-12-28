# CI test APK signing

The Android job builds the PR merge checkout. The release variant uses debug
signing for measurement. Before Gradle runs, CI restores the shared debug key
from `ANDROID_DEBUG_KEYSTORE_B64` to the temporary runner's
`~/.android/debug.keystore` (mode 600). Build code on that runner can read it.
Never commit the key or print its contents.

After Gradle succeeds, CI requires exactly one release APK and verifies it with
`apksigner verify --print-certs`. The job prints the certificate SHA-256 and
fails on a mismatch with the [car's signer](apk-distribution.md) when the
secret is present. Without it (for example, on fork PRs), Gradle may generate
a different key. CI warns and that build is for checks only.

CI does not upload an APK. Follow the [distribution checklist](apk-distribution.md)
before handing off a separately authorized build. A green job does not authorize
installation, uninstalling the current app or re-signing.
