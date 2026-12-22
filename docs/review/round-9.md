# Vòng 9 · item 59 · v207

Vòng này chỉ di chuyển file, không đổi logic. Tính từ `882edf7` (v206), 11 file nguồn rời package gốc: 7 file vào `data/` (I/O, mạng, log) và 4 file vào `ui/` (Compose). 7 file test đi cùng nguồn của chúng. Ngoài dòng `package`/`import`, diff không đổi dòng nào, trừ test khoá luật tầng mới thêm.

Luật tầng: `domain/**` không `import android.`; `data/**` không `import androidx.compose.`; `ui/**` được dùng cả hai.

## Trước / sau

| Trước | Sau | Import trong file trước → sau |
|---|---|---:|
| Address.kt | data/Address.kt | 35 → 43 |
| AppLog.kt | data/AppLog.kt | 13 → 13 |
| BugSnapshot.kt | data/BugSnapshot.kt | 9 → 10 |
| DeviceLog.kt | data/DeviceLog.kt | 8 → 9 |
| Http.kt | data/Http.kt | 18 → 20 |
| LogMirror.kt | data/LogMirror.kt | 11 → 11 |
| SpeedLimit.kt | data/SpeedLimit.kt | 7 → 7 |
| CarLayout.kt | ui/CarLayout.kt | 2 → 3 |
| Contrast.kt | ui/Contrast.kt | 5 → 5 |
| IconChip.kt | ui/IconChip.kt | 13 → 13 |
| Theme.kt | ui/Theme.kt | 8 → 8 |

Test đi cùng: AddressTest, AppLogTest, BugSnapshotTest, HttpTest → `data/`; CarLayoutTest, ContrastTest, IconChipTest → `ui/`.

Diff gồm 67 file, trong đó có 18 file đổi tên. 48 file nằm trong `src/main`, 16 file trong `src/test` cộng `DomainImportsTest`, và 2 file trong `src/androidTest`. Các file nguồn đã thêm 112 dòng và bỏ 106 dòng `import`/`package`. Lệnh `git diff -U0` lọc bỏ dòng `import`/`package`/dòng trống thì trả rỗng.

## Bản nháp đã chuẩn hoá

Bản nháp của worker trước đó (chưa commit) đã chuyển ba repository có sẵn trong `data/` (`AppGridRepository`, `CarPrefsRepository`, `WeatherRepository`) sang package mới `repository/` để `data/` không còn import Compose. Vòng này **trả ba file đó về `data/` như ở HEAD và bỏ package `repository/`**. `data/` chứa repository và I/O, không thêm tầng thứ tư. Nhờ vậy, ba file chỉ đổi đường dẫn import tới các ký hiệu vừa chuyển (`Http`, `logChunkName`, `CAR_MODELS`, …). Bản nháp không đổi logic, nên không có gì phải trả lại.

## Cây package `com.magicpro97.za002launcher` (src/main, số file .kt)

```
                 trước  sau
(gốc)              37   26
activitycenter     12   12
camera              1    1
data                4   11
detect             31   31
detect/gl           4    4
di                  2    2
domain/adas         4    4
startup             1    1
thermal             2    2
ui                 10   14
work                2    2
```

## Kiểm tra luật tầng

```sh
grep -rn 'import androidx.compose' app/src/main/java/com/magicpro97/za002launcher/data
```

```
app/src/main/java/com/magicpro97/za002launcher/data/AppGridRepository.kt:9:import androidx.compose.runtime.Immutable
app/src/main/java/com/magicpro97/za002launcher/data/AppGridRepository.kt:10:import androidx.compose.ui.graphics.ImageBitmap
app/src/main/java/com/magicpro97/za002launcher/data/AppGridRepository.kt:11:import androidx.compose.ui.graphics.asImageBitmap
app/src/main/java/com/magicpro97/za002launcher/data/CarPrefsRepository.kt:9:import androidx.compose.runtime.Immutable
app/src/main/java/com/magicpro97/za002launcher/data/WeatherRepository.kt:10:import androidx.compose.runtime.Immutable
```

Kết quả không rỗng mà có 5 dòng, đều nằm trong ba repository đã ở `data/` từ trước vòng này. Lý do:

- `@Immutable` đánh dấu `AppEntry`, `CarPreferences` và `Weather` là state ổn định cho Compose.
- `AppEntry.iconBitmap` có kiểu `ImageBitmap` và được tạo bằng `asImageBitmap()`.

**Đây là nợ có chủ đích.** Gỡ chúng phải đổi code ngoài import: bỏ `@Immutable` hoặc chuyển sang stability config, đổi kiểu bitmap và sửa 3 chỗ UI. Việc này để dành cho một vòng riêng. `DomainImportsTest.dataHasNoComposeImportsOutsideAllowlist` yêu cầu tập file vi phạm phải đúng bằng ba file này. Thêm file mới vi phạm hay dọn một file đều làm test đỏ, nên allowlist chỉ được thu hẹp, không được nới ra. Với `domain/`, `grep -rn 'import android' …/domain` vẫn rỗng và `domainHasNoAndroidImports` vẫn xanh.

Một nợ khác: `data/CarPrefsRepository` import 6 ký hiệu từ `ui/CarLayout` (`CAR_MODELS`, `CarColor`, `DEFAULT_PLATE`, `carColor`, `clampBubble`, `sanitizePlate`). Phụ thuộc data → ui này đã có từ trước, vòng này chỉ làm nó lộ ra qua đường dẫn import.

## 26 file còn ở package gốc, không chuyển

| Nhóm | File | Lý do |
|---|---|---|
| Entry point Android, khai báo trong manifest | MainActivity, Za002App, AnrDismissService, BootRestoreReceiver, CanAccessibilityService, ProbeReceiver | Đổi package phải sửa `AndroidManifest`, intent hoặc component đã lưu trên xe. Rủi ro nằm ngoài phạm vi chỉ di chuyển. |
| Trộn nhiều tầng (Compose state + I/O) | CarSignals, MediaSession (chứa `MediaListener` trong manifest), Vf3UsbCan, QuickLaunchApps, ModelImport, DiagnosticSsh | Có `import androidx.compose` (5 file `@Immutable`, DiagnosticSsh `mutableStateOf`) cạnh I/O. Không vào `data/` vì phạm luật, không vào `ui/` vì không phải giao diện. Cần tách file, tức đổi code. |
| I/O và dịch vụ hệ thống gắn với gốc | AirScan, AppPane, BootHomeGuard, CarProbe, FullscreenHomeOverlay, OemSteeringReceiver (đăng ký lúc chạy từ MainActivity), ResourceManager | Hợp với `data/` hoặc một tầng service, nhưng gắn chặt với MainActivity và Hilt. Danh sách vòng này giới hạn ở 11 file. |
| Logic thuần, không Android | AnrDialogPolicy, BootHomeGuardController, DrivingState, LocationRequestPolicy, Lunar, SshDiagnostics, WidgetLayout | Hợp với `domain/`, nhưng vòng này chỉ làm `data/` và `ui/`. Để dành cho vòng domain tiếp theo. |

## Kết quả

Chạy `gradlew assembleDebug testDebugUnitTest lintDebug --rerun-tasks` và đếm theo XML của app và autocan-sim.

| Chỉ số | v206 | v207 |
|---|---:|---:|
| Test app / autocan-sim | 509 / 1 | 510 / 1 |
| Suite / tổng test | 78 / 510 | 78 / 511 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Test mới: `DomainImportsTest.dataHasNoComposeImportsOutsideAllowlist`. Ở lần chạy đầu, `ThermalAdasPolicyTest.monitorFallsBackToSysfsWhenHalUnavailableAndLogsUnavailableOnce` đỏ một lần. Test này dùng `delay(60)` theo đồng hồ thật và chạy song song với lint. Vòng này không chạm file thermal, và chạy lại thì xanh. Đã biên dịch `compileDebugAndroidTestKotlin`, chưa chạy instrumentation.

Không chạm UI, bỏ ảnh emulator.

`gradlew :app:assembleDebug :app:assembleRelease` thành công. `aapt dump badging` xác nhận versionCode 207, versionName 0.1, arm64-v8a. APK release nặng 10 956 692 byte, bằng v206. Bản release ký bằng khóa debug theo cấu hình dự án. SHA-256 của tệp local và của bản tải lại từ Drive za002-launcher trùng nhau, đều là

`4D22B73CC58A66D12848580D746FBA20E5B6881B24369220939383D692288A5E`
