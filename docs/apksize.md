# APK size experiment — za002-launcher

Base: `integration` @ `854b0b4aa554db8a8c20f5587d870c0d70e24d86` (clean tree), branch `apksize`.
Every number below came from a command in this branch; nothing is estimated.

## Results

| step | APK | bytes | sha256 (16) | dex total |
|---|---|---|---|---|
| 1 baseline `assembleDebug` | debug | 33,186,246 | 7cc029298ad2225d | 30,768,716 uncompressed (8 dex) |
| 2 release, R8 + shrinkResources (already on integration) | release | 2,965,405 | 4ea80fe81903453a | 2,271,664 |
| 3 + `androidResources.localeFilters` en,vi | release | 2,816,989 | ef4c591a54697949 | 2,271,664 |
| 4 + wallpaper WebP q85 (708,417 -> 14,230 B) | release | 2,816,989 | ef4c591a54697949 | 2,271,664 |
| 5 − 20 unreferenced `sa205_*`/`icon_*` PNGs | release | 2,815,869 | 83d22d01afc0853c | 2,271,664 |
| 6 + `packaging.dex.useLegacyPackaging` | release | 1,734,525 | 30fbe7e2bde43b38 | 2,271,664 (deflated to 1,189,561) |
| 7 + `abiFilters arm64-v8a` (car) | release | 1,684,452 | 4855a55d9e60ccc2 | 2,271,664 |
| 7b `-PabiFilters=arm64-v8a,x86_64` (emulator) | release | 1,701,585 | 2c52db8537e25071 | 2,271,664 |
| 8 `integration` + detect, arm64-v8a (car) | release | 9,276,185 | e69eee9e68a0c4aa | 2,301,756 |
| 8b `integration` + detect, arm64-v8a,x86_64 (emulator) | release | 13,842,655 | 1fd46c10444f014b | 2,301,756 |

Debug moved 33,186,246 -> 31,953,742 (sha e32da12e90ccdb5f) across steps 3–5; the two release
saves do not show there because `shrinkResources` never ships those resources.

## Notes measured along the way

- `app/build.gradle.kts` already had the minified/shrunk release build type and
  `android.enableR8.fullMode=true`; steps 2 added nothing.
- `resources.arsc` 241,660 -> 93,244 B with locale filter; 93,244 -> 92,124 B after dead assets.
- `car_home_wallpaper.png` has 0 references in Kotlin/XML, so the release APK was byte-identical
  with and without it; the 694,187 B saving only shows in a debug build.
- All 20 `sa205_*`/`icon_*` files have 0 references (only a comment mentions the sa205 theme).
  Removing 521,870 B of source shrank the debug APK by 149,630 B: the zip container's non-entry
  bytes grew 271,867 -> 647,822 as entry offsets shifted, so packaged size is not a sum of entries.
- This branch has no tensorflow: the only native lib is `libandroidx.graphics.path.so`, 10,096 B
  arm64-v8a / 7,252 B armeabi-v7a / 9,284 B x86 / 10,760 B x86_64 (37,392 B across 4 ABIs).
- Delivery zip of the final car APK at deflate level 9: 1,734,525 -> 1,536,500 B.
- Release APKs install with `adb install -r` and cold-start on emulator-5554 (`am start -W` COLD,
  TotalTime 1793 / 1949 / 1686 / 1788 ms across steps); evidence `docs/apksize-release.png`.
- Installs were raced by another process on the shared emulators: the package landed on
  emulator-5558 mid-run, so every install/start pair was re-run pinned to `-s emulator-5554`.

## Invariants kept

`applicationId com.magicpro97.za002launcher`, minSdk 29, targetSdk 31 and the debug signing config
are unchanged; the manifest declares no `sharedUserId`. Unit tests: 35 tests / 0 failures / 0 errors.

`local.properties` (sdk.dir) is git-ignored, not part of any commit. Nothing was pushed.

## Merged into `integration`: what the detect layer adds

`apksize` merged into `integration` at `364fbf8` (then fast-forwarded to `carmodel` `cdd8042`); the
release build type, locale filters, dead-asset removal and `useLegacyPackaging` are unchanged, and the
detect layer (`spec 6ea13f8`) brings the TFLite runtime plus a 4.2 MB model. Numbers are from
`./gradlew assembleRelease` on `cdd8042`, one run per ABI set.

| variant | APK | bytes | sha256 | delta vs `apksize` |
|---|---|---|---|---|
| car, `-PabiFilters=arm64-v8a` | release | 9,276,185 | e69eee9e68a0c4aa7a83d13b6f9818d1bf6c1c943b3f854ab0b4b93ec652a01c | +7,591,733 |
| emulator, `-PabiFilters=arm64-v8a,x86_64` | release | 13,842,655 | 1fd46c10444f014b16651b854096ef1869fcac91cad6f73ef4a79c092d1b2fdc | +12,141,070 |

Native libs and model inside the two APKs (`zipfile` entry sizes, uncompressed):

| entry | car | emulator |
|---|---|---|
| `lib/arm64-v8a/libandroidx.graphics.path.so` | 10,096 | 10,096 |
| `lib/arm64-v8a/libtensorflowlite_jni.so` | 3,401,664 | 3,401,664 |
| `lib/x86_64/libandroidx.graphics.path.so` | — | 10,760 |
| `lib/x86_64/libtensorflowlite_jni.so` | — | 4,543,712 |
| `assets/ssd-mobilenet-v1-300-int8.tflite` (stored, `noCompress`) | 4,183,312 | 4,183,312 |
| `classes.dex` | 2,301,756 raw / 1,204,706 deflated | same |
| `resources.arsc` | 92,124 | 92,124 |

The car APK grows by 4,183,312 (model) + 3,401,664 (arm64 TFLite) = 7,584,976 B; the remaining
+6,757 B is the detect code in `classes.dex` (2,271,664 -> 2,301,756 raw) and its resources. Dex still
ships deflated (1 dex, 1,204,706 B) and `resources.arsc` still carries only en/vi.

Emulator run at `cdd8042` on `emulator-5554` (`am start -W` COLD, TotalTime 2819 ms; the shared
emulator was busy with another agent's installs): home screen `docs/final-release.png`. Detection on
that same release APK reported 40-63 ms/frame once the MediaProjection mirror attached.

### RAM with detect running (emulator-5554, 2 minutes)

The mirrored 360 pane could not hold a two-minute run on this emulator: another agent reinstalls the
same package on `emulator-5554` every 30-60 s (`am_kill ... due to installPackageLI` in the events
buffer), which kills the process mid-run, and the MediaProjection mirror itself only attaches on some
attempts. The 2-minute figure below therefore comes from `DetectSoakTest`, which loops
detect + overlay inside the launcher process with a synthesised 320x144 frame:

| sample | when | PSS | Java | Native | RSS |
|---|---|---|---|---|---|
| detect soak, 1 min | `soak.txt` precedent, spec 6ea13f8 | 70.7-72.2 MB | — | flat | — |
| detect soak, t=118 s (pid 11128) | `am instrument -e soakMinutes 2` on `cdd8042` | 85,095 KB | 15,912 KB | 18,912 KB | 214,916 KB |

For comparison, launcher-only (no detect) right after `am start -W` on the pre-`carmodel` release
APK: PSS 111,870 KB / RSS 289,048 KB — the pane in front stops `MainActivity`, so the two numbers are
not a delta, just the two states.
