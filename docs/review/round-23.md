# Vòng 23: tách tầng `DiagnosticSsh`, `MediaSession`, `ModelImport` (Phần B, đợt 1)

Nhánh `reverse-cam-r`, cha `e22d480` (vòng 22, v220). Một commit, chưa push. Không đụng nhánh `adas-near`, `Vf3UsbCan`, `CarSignals` (để vòng 24/25).

## Quyết định của coordinator (sau câu hỏi vòng 22)

1. Model `@Immutable` (`ClimateState`, `NowPlaying`, `UsbCanStatus`, `QuickAppsConfig`, `ImportedModel`) giữ nguyên gói và giữ `@Immutable`. Chỉ tách I/O và state ra; `domain/` chỉ nhận logic thuần, không phụ thuộc androidx. `DomainImportsTest` và `compose-stability.conf` không đổi.
2. Mỗi vòng ≤ 150 dòng main. Làm `DiagnosticSsh` trước, còn ngân sách thì thêm file nhỏ.

## Trước / sau từng file

| File | Trộn tầng ở đâu (trước) | Sau |
|---|---|---|
| `DiagnosticSsh` | Lớp I/O (SSH server, prefs, intent) giữ state Compose: `val status = mutableStateOf("Off")`. UI đọc bằng `val status by ssh.status` | `private val _status = MutableStateFlow("Off")`, `val status: StateFlow<String>`. 4 chỗ ghi trên luồng worker đổi thành `_status.value = …`. `ActivityCenterSheet.SshControl` dùng `ssh.status.collectAsStateWithLifecycle()`. File không còn `import androidx.compose` |
| `MediaSession` | Logic chọn session thuần (`SessionInfo`, `pickSession`) nằm chung file với `MediaListener` (NotificationListenerService) và `MediaWatcher` (MediaSessionManager) | Chuyển nguyên văn sang `domain/Media.kt` (mới). `MediaWatcher.refresh()` import từ domain. `NowPlaying` (`@Immutable`) ở lại theo quyết định 1 |
| `ModelImport` | `SpeedHold` + `SPEED_HOLD_MS` (luật giữ số tốc độ CAN/GPS) nằm lạc trong file định dạng model import | Chuyển nguyên văn sang `domain/DrivingState.kt`, cạnh `DrivingSample`/`USB_CAN_STALE_TIMEOUT_MS`. `HomeViewModel` đổi import. Phần còn lại (`ImportedModel`, encode/decode, `inSampleSizeFor`, `modelSizeOk`) đều thuần và gắn với `ImportedModel`, nên ở lại |
| `QuickLaunchApps` | Không có I/O, không có state Compose. Chỉ gồm model `@Immutable QuickAppsConfig` và logic thuần dùng model đó (`resolveQuickSlotTarget`, `isQuickSlotActive`, encode/parse) | **Không đổi.** Theo quyết định 1, model ở lại gốc, mà `domain/` không được import gốc, nên logic gắn model cũng phải ở lại. Tách enum `QuickLaunchSlot` riêng ra chỉ chia một file thuần làm hai, không bớt chỗ trộn tầng nào |

Hành vi không đổi. Chỉ chuyển code nguyên văn và đổi kiểu holder state. `StateFlow` gộp giá trị trùng giống `mutableStateOf` với chuỗi bằng nhau, nên UI hiển thị y như cũ.

## Số dòng main

Không tính `import`, KDoc, comment, dòng trống.

| File | dòng trước | dòng sau | code +/− |
|---|---:|---:|---:|
| `DiagnosticSsh.kt` | 174 | 177 | +7 / −6 |
| `MediaSession.kt` | 293 | 279 | 0 / −9 |
| `ModelImport.kt` | 91 | 65 | 0 / −13 |
| `domain/Media.kt` | — | 17 | +10 / 0 |
| `domain/DrivingState.kt` | 20 | 46 | +13 / 0 |
| `ui/ActivityCenterSheet.kt` | 1618 | 1618 | +1 / −1 |
| `ui/HomeViewModel.kt` | 1166 | 1166 | chỉ `import` |
| **Tổng** | | | **+31 / −29** (numstat thô +58 / −52) |

Test chỉ đổi `import`: `data/AddressTest` (`pickSession`/`SessionInfo` từ `domain`) và `ModelImportTest` (`SpeedHold` từ `domain`). Assert giữ nguyên.

## Test

Không thêm test. Phần chuyển sang domain đã có test, chạy lại xanh: `AddressTest` (3 trường hợp `pickSession`), `ModelImportTest` (2 test `SpeedHold`). `DomainImportsTest` xanh: `domain/Media.kt` và `domain/DrivingState.kt` không import android/androidx hay tầng khác. Đổi `status` của `DiagnosticSsh` sang `StateFlow` chưa có test riêng. Dựng `DiagnosticSsh` cần `DiagnosticState` (Context, `LauncherWindow`, …), mà project không có mock.

## Rò rỉ / cache

Không thêm, không bỏ cache nào. `collectAsStateWithLifecycle` dừng thu khi `SshControl` rời composition hoặc lifecycle xuống dưới STARTED. Không có coroutine sống lâu nào mới.

## Độ ổn định Compose, trước / sau

`./gradlew :app:compileReleaseKotlin --rerun`. "Trước" là vòng 22 (`2e8fe1b`), "sau" là commit code `9af0580`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 143 / 104 / 22 | **143 / 104 / 22** |
| `NowPlaying`, `ImportedModel` | stable | stable (giữ `@Immutable`) |
| `domain.SessionInfo` / `domain.SpeedHold` | stable / unstable | stable / unstable (chỉ đổi gói) |

## Kết quả gate

Chạy đúng thứ tự, cả bốn exit 0: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, `gradlew :app:compileDebugAndroidTestKotlin --quiet`.

`testDebugUnitTest` lần đầu đỏ 1 test: `ThermalAdasPolicyTest.monitorFallsBackToSysfsWhenHalUnavailableAndLogsUnavailableOnce` (`expected:<SUSPENDED> but was:<NORMAL>`, dòng 96). Đây là test flaky đã biết, chạy hẹn giờ thật, không liên quan vòng này. Chạy lại `--rerun-tasks` thì xanh hết. `assembleRelease` và `compileDebugAndroidTestKotlin` đã xanh trên cùng cây mã nguồn.

| Chỉ số | v220 | v221 |
|---|---:|---:|
| Test app / autocan-sim | 525 / 1 | 525 / 1 |
| Suite / tổng test | 80 / 526 | 80 / 526 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 (sau rerun) |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint: app 74 Warning + 4 Hint, autocan-sim 4 Warning. Chưa chạy instrumentation/emulator/xe.

`aapt dump badging`: versionCode 221 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 692 byte. SHA-256 tệp local = bản tải lại từ Drive (`rclone hashsum SHA256 --download`):

`CB919DA1BF6A7B079CF9AFCCE0DB4CADFF473E46180446C6B887A28974B3D207`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-9af0580.apk`, build từ commit code `9af0580`. Commit sau đó được amend để thêm báo cáo này nên hash cuối khác; cây mã nguồn giữ nguyên, versionCode vẫn 221.

Link Drive: https://drive.google.com/open?id=1ouRj2upfdm2u6y3-2e2uhjSsqoeZPPxH (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Còn lại

- Vòng 24/25: `Vf3UsbCan` (logic thuần parse/assembler/plausibility/`LiveCanBus` tách khỏi reader USB, ~400 dòng) và `CarSignals` (`ClimateState` encode/decode, `resolveCanSpeed`, `gearText`; helper `Context.read*`). Áp quyết định 1: model `@Immutable` (`UsbCanStatus`, `ClimateState`) ở lại. Logic thuần không dính model mới vào `domain/`.
- `SshControl` vẫn gọi `ssh.enabled(context)` (đọc SharedPreferences) ngay trong composition, chỉ khi dialog mở. Chưa đổi vì không phải state Compose nằm trong I/O. Ghi lại để quyết sau.
- `MediaListener` và `MediaWatcher` vẫn chung một file. Cả hai cùng là tầng I/O nên không phải trộn tầng; chưa tách.
- Đổi trạng thái SSH chưa chạy trên emulator/xe.
