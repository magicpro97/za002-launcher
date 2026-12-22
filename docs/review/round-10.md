# Vòng 10 · item 59 · v208

Vòng này chỉ di chuyển file, không đổi logic. Tính từ `289ef5a` (v207), cả 7 file thuộc nhóm "Logic thuần, không Android" ở round-9.md rời package gốc và vào `domain/` (package `com.magicpro97.za002launcher.domain`). 7 file test đi cùng nguồn của chúng. Ngoài dòng `package` và `import`, diff chỉ đổi tên đầy đủ `com.magicpro97.za002launcher.DrivingState` thành `…domain.DrivingState` ở 10 dòng thuộc 7 file. Các dòng này dùng tên đầy đủ thay cho `import` từ trước.

Luật tầng giữ như v206/v207: `domain/**` không `import android.` hay `import androidx.`, `data/**` không `import androidx.compose.` (trừ allowlist 3 repository), còn `ui/**` được dùng cả hai.

## Trước / sau

| Trước | Sau | Import trong file trước → sau |
|---|---|---:|
| AnrDialogPolicy.kt | domain/AnrDialogPolicy.kt | 0 → 0 |
| BootHomeGuardController.kt | domain/BootHomeGuardController.kt | 0 → 0 |
| DrivingState.kt | domain/DrivingState.kt | 0 → 1 |
| LocationRequestPolicy.kt | domain/LocationRequestPolicy.kt | 4 → 4 |
| Lunar.kt | domain/Lunar.kt | 4 → 4 |
| SshDiagnostics.kt | domain/SshDiagnostics.kt | 4 → 4 |
| WidgetLayout.kt | domain/WidgetLayout.kt | 1 → 1 |

Trước khi chuyển đã chạy `grep -n '^import'` cho từng file. Cả 7 file chỉ import Kotlin/JVM (`java.time`, `java.io`, `java.security`, `java.util`, `kotlin.math`) hoặc package của dự án. Không file nào có `import android.` hay `import androidx.`, nên **không có file nào bị giữ lại** vì luật tầng.

Test đi cùng (`src/test/.../domain/`): AnrDialogPolicyTest, BootHomeGuardControllerTest, DrivingStateTest, LocationRequestPolicyTest, LunarTest, SshDiagnosticsTest và WidgetLayoutTest.

`DrivingState` vào `domain/`, không vào `domain/adas/`. Nó được dùng ở CarSignals, Vf3UsbCan, TripLog, Address, CameraOverlayHost và 5 file UI. Nó là trạng thái xe (đỗ, nổ máy, chạy), không riêng cho ADAS. Vì vậy cả 7 file nằm chung một chỗ.

Diff gồm 37 file, trong đó có 14 file đổi tên. 25 file nằm trong `src/main`, 10 file trong `src/test` và 2 file trong `src/androidTest`. Tổng cộng thêm 65 dòng và bỏ 36 dòng. Lọc `git diff -U0` bỏ các dòng `import`, `package` và dòng trống thì chỉ còn 10 cặp dòng đổi tên đầy đủ `DrivingState` nói ở trên (CameraOverlayHost, CarStatusPane, HomeScreen, HomeUiState, LauncherSettingsDialog, TurnCameraCalibrationDialog, MemoryLeakInstrumentationTest). Không có manifest, ProGuard hay Gradle nào nhắc tới 7 file này.

## Cây package `com.magicpro97.za002launcher` (src/main, số file .kt)

```
                 trước  sau
(gốc)              26   19
activitycenter     12   12
camera              1    1
data               11   11
detect             31   31
detect/gl           4    4
di                  2    2
domain              0    7
domain/adas         4    4
startup             1    1
thermal             2    2
ui                 14   14
work                2    2
```

## Kiểm tra luật tầng

```sh
grep -rn '^import android' app/src/main/java/com/magicpro97/za002launcher/domain
```

Kết quả rỗng, exit 1. Không có ngoại lệ cũ nào.

`DomainImportsTest.domainHasNoAndroidImports` đã đi đệ quy toàn bộ `domain/**`. Regex `^\s*import\s+android` của nó khớp cả `android.` lẫn `androidx.`. Vì vậy test tự phủ thêm 7 file mới (từ 4 lên 11 file) mà không cần sửa và không cần thêm bộ test thứ hai. `dataHasNoComposeImportsOutsideAllowlist` vẫn xanh vì không đụng tới 3 repository trong allowlist.

**Nợ có chủ đích.** Luật tầng chỉ cấm import Android, không cấm `domain` phụ thuộc vào tầng khác của dự án. Ba file vừa chuyển import ngược ra ngoài `domain`:

| File | Import | Ghi chú |
|---|---|---|
| domain/DrivingState.kt | `com.magicpro97.za002launcher.USB_CAN_STALE_TIMEOUT_MS` | Hằng `const val` khai báo trong `Vf3UsbCan.kt` (gốc, có Android USB). Trước đây cùng package nên không cần import. Hằng được inline lúc biên dịch, và test JVM vẫn chạy được. |
| domain/LocationRequestPolicy.kt | `data.LatLng`, `data.SpeedLimit`, `data.gridCell`, `data.metersBetween` | Phụ thuộc domain → data, đã có từ trước vòng này. |
| domain/WidgetLayout.kt | `ui.Home` | `Home` là `internal object` chỉ chứa hằng `Int`, nhưng nằm trong `ui/Theme.kt`, file này có import Compose. |

Gỡ ba phụ thuộc này phải chuyển khai báo (`USB_CAN_STALE_TIMEOUT_MS`, `Home`, `LatLng` …) sang `domain`. Việc đó vượt phạm vi "chỉ di chuyển 7 file", nên để dành cho vòng sau. `domain/adas` cũng đã import `detect.*` từ vòng 8.

## Còn 19 file ở package gốc

Nhóm "Logic thuần" đã hết. 19 file còn lại giữ nguyên lý do như round-9.md:

| Nhóm | File |
|---|---|
| Entry point Android, khai báo trong manifest | MainActivity, Za002App, AnrDismissService, BootRestoreReceiver, CanAccessibilityService, ProbeReceiver |
| Trộn nhiều tầng (Compose state + I/O) | CarSignals, MediaSession, Vf3UsbCan, QuickLaunchApps, ModelImport, DiagnosticSsh |
| I/O và dịch vụ hệ thống gắn với gốc | AirScan, AppPane, BootHomeGuard, CarProbe, FullscreenHomeOverlay, OemSteeringReceiver, ResourceManager |

## Kết quả

Các bước chạy theo thứ tự: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`. Số liệu đếm từ XML của app và autocan-sim.

| Chỉ số | v207 | v208 |
|---|---:|---:|
| Test app / autocan-sim | 510 / 1 | 510 / 1 |
| Suite / tổng test | 78 / 511 | 78 / 511 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint của app có 74 Warning và 4 Hint, autocan-sim có 4 Warning. Không issue nào nằm trên file vừa chuyển. `ThermalAdasPolicyTest` xanh ngay lần đầu, không phải chạy lại. Đã biên dịch `:app:compileDebugAndroidTestKotlin`, chưa chạy instrumentation.

Không chạm UI, bỏ ảnh emulator.

`aapt dump badging` xác nhận versionCode 208 (`git rev-list --count HEAD`), versionName 0.1 và native-code arm64-v8a. APK release nặng 10 956 692 byte, bằng v207. Bản release ký bằng khóa debug theo cấu hình dự án. SHA-256 của tệp local và của bản tải lại từ Drive za002-launcher trùng nhau, đều là

`2D072F60DEE441D51B3582C740C2FD2991C7908AED85DE1173D033D38CAC3EFC`
