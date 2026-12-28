# Handing an APK to the owner

Every APK handed to the owner must be anonymously downloadable, have the same
package and a **higher versionCode** than the installed build (last reported
383), and have certificate SHA-256
`a70c71dc06ad28257e902db918f26cd9f66b42f24af63a1221686b6398edcce0`.
Never give the owner an APK with a different signer.

1. Confirm public sharing is authorized. Check the package and versionCode with
   `aapt dump badging path/to/app.apk` against the current installation.
   This comparison is manual. Use a unique filename in a dedicated Drive directory.
2. On Linux with Bash, GNU coreutils, Python 3, curl, configured rclone and
   Android build-tools under `ANDROID_SDK_ROOT` or `ANDROID_HOME`, run
   `bash scripts/publish_apk.sh path/to/app.apk drive:owner-builds`.
3. The script checks the signer before copying. An rclone upload to private Drive
   storage stays private until `rclone link`. The script prints the link, downloads
   anonymously and rejects HTML, size or SHA-256 mismatches. **Only send the URL
   after exit zero and the final JSON summary.** If verification fails, the file
   may already be public. Revoke access and investigate before retrying.
