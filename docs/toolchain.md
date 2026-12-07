# Toolchain and release tuning

Branch `toolchain`, from `urchin` (be78fdc). All numbers measured on this machine
(Windows 11, JDK 21, emulator-5554 API 36, 1600x720).

| Component | Before (be78fdc) | After |
|---|---|---|
| Gradle wrapper | 8.14.3 | 9.9.3 |
| AGP | 8.7.3 | 9.6.0-alpha08 |
| Kotlin | org.jetbrains.kotlin.android 2.0.21 | AGP built-in Kotlin |
| Compose compiler plugin | 2.0.21 | 2.5.0 |
| Compose BOM | 2024.10.01 | 2026.09.00 |
| compileSdk | 35 | 37 |
| minSdk / targetSdk | 29 / 31 | 29 / 31 (unchanged) |

AGP has no stable 9.6.0: Google's maven metadata lists only `9.6.0-alpha01..08`;
latest stable is 9.5.3. The pin is alpha08. Compose BOM 2026.11.01 and 2026.12.00
require compileSdk 37.1, above the API 37 ceiling for AGP 9.6, so 2026.09.00 is the
newest BOM that builds.

## Measurements

| Metric | Before | After |
|---|---|---|
| `clean assembleDebug` wall | 14 s | 16 s |
| second `assembleDebug` (incremental) | 2 s | 3 s |
| debug APK | 27,554,184 B, sha256 2facd42e… | 32,965,344 B, sha256 4c8a817c… |
| release APK | 21,040,651 B (unsigned, no shrink) | 2,760,732 B, sha256 a32314f1… (varies per build: APK signing timestamp) |
| cold start debug, median of 5 | 2378 ms | 2510 ms |
| cold start release, median of 5 | n/a (no installable release) | 1370 ms, 1368 ms with Baseline Profile |
| `testDebugUnitTest` | 20 tests / 6 suites green | 20 tests / 6 suites green |

The debug APK grew because AGP 9 debug packages a 12.5 MB extra dex (tooling) that
the 8.7.3 debug build did not. The release APK shrinks 87% (R8 full mode + resource
shrinking) and starts 46% faster than the debug build because it is not debuggable.

Baseline Profile: generated with `:app:generateBaselineProfile` on
emulator-5554 (12,303 rules, `app/src/release/generated/baselineProfiles/baseline-prof.txt`,
shipped as `assets/dexopt/baseline.prof`). Cold-start delta on this emulator is
inside noise, which is expected for an x86_64 ART image with a JIT; keep it for
the real arm64 unit and re-measure there.

## Emulator behaviour checks

- lunar day under every solar day: yes (final release screenshot)
- weather card: temperature, humidity, wind all populated
- car pane: speed 42 km/h (GPS/emulator), gear P, range `—` (no CAN on the emulator),
  battery 88% — no crash
- tapping an app still prints the same pane refusal:
  `Không nhúng được com.android.chrome: java.lang.ClassNotFoundException: android.app.ActivityView`
