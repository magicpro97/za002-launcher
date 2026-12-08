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
