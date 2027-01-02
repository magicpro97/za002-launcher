# Main-only signed Android CI

On 2026-12-29 the owner approved automatic verified Google Drive publishing
for pushes to `main` in `magicpro97/za002-launcher`. Each job checks out the
event SHA without persisted Git credentials. The script checks repository,
event, ref and exact HEAD before every operation. Pull-request checks keep
their evidence gate and receive neither signing nor Drive credentials.

## Signing and verification

The restore step decodes the signing secret into a new mode-0600 debug keystore.
It refuses to overwrite an existing key. Cleanup runs after a successful restore
even if the build or publish step fails. Both workflows retain the Android
compile, lint, unit, simulator and profile tasks.

Verification and publishing each require exactly one regular release APK
and reject symlinks. Both check the signature from API 29 onward, exactly one
expected signer certificate, package `com.magicpro97.za002launcher` and a
nonempty version name. Build evidence includes the commit, version, signer
digest, byte count and APK SHA-256. Publishing additionally requires
`versionCode > 419` to exceed the previous probe build. A lower code fails
publishing. Version generation is unchanged.

## Drive delivery and public logs

Only the publish step receives `RCLONE_CONF_B64`. It requires a base64-encoded
rclone config with a `[gdrive]` section. The script passes a temporary mode-0600
config explicitly to rclone and removes it and the downloaded copy on exit.
It uploads with checksum comparison to
`gdrive:za002-launcher/za002-launcher-v<versionName>-<versionCode>-arm64-v8a-release-<short SHA>.apk`.

CI APKs embed `VIETMAP_APIKEY`, `GOONG_APIKEY` and `TOMTOM_APIKEY`. Anyone with
the link can download the APK. The public job suppresses raw transfer output
and immediately registers the validated Drive URL and file ID with GitHub
Actions `::add-mask::`. Neither value is printed in public logs.

The anonymous download must start with `PK` and match the verified APK's
byte count and SHA-256. A failure stops the job and can leave an uploaded
or shared object on Drive. Check it privately before distributing the build.
Publishing does not authorize installation or establish vehicle compatibility.

One ephemeral job per main push has a 45-minute limit. No vehicle runtime,
permissions or resource use change. Run
`python3 -B -m unittest discover -s scripts -p 'test_*.py'` for offline fixtures
with synthetic signing and transfer tools. Real signing and Drive delivery
can only be confirmed on an authorized main run.

## Separate stable updater preparation

Main push Drive delivery is not a stable promotion. For the offline
canonical manifest/attestation generator, independent validation and the
future protected manual promotion checklist, see
[stable updater publisher boundary](stable-update-publisher.md).
No stable feed, manifest key or promotion workflow is configured by that
preparation; keep actual release approval and physical evidence separate.
