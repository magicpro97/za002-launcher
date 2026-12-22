# Vòng 12 · item 59 · v210

Vòng này gỡ Compose khỏi 3 repository trong `data/` theo phương án C: đổi kiểu bitmap và bỏ `@Immutable`. Tính từ `90201c9` (v209), `data/**` không còn dòng `import androidx.compose.` nào. Báo cáo Compose compiler trước và sau khi sửa cho cùng số composable restartable/skippable, cùng độ ổn định của từng tham số.

Luật tầng sau vòng này:
- `domain/**` không import gì ngoài `domain`, trừ allowlist `domain/adas → detect.*` (giữ như vòng 11).
- `data/**` không import Compose, **không còn allowlist**.
- `ui/**` được import cả hai.

## Thay đổi

| File | Đổi |
|---|---|
| `data/AppGridRepository.kt` | `AppEntry.iconBitmap: ImageBitmap?` → `android.graphics.Bitmap?`. Hai chỗ tạo `AppEntry` trả bitmap Android thô (`iconBitmap = bmp`), bỏ `asImageBitmap()`. Bỏ `@Immutable` và 3 import Compose. |
| `data/CarPrefsRepository.kt` | Bỏ `@Immutable` khỏi `CarPreferences` và import của nó. |
| `data/WeatherRepository.kt` | Bỏ `@Immutable` khỏi `Weather` và import của nó. |
| `ui/HomeScreen.kt` | 3 chỗ đọc `iconBitmap` (LeftRail, RightRail, AppCell) đổi thành `iconBitmap?.let { remember(it) { it.asImageBitmap() } }`. Chữ ký `RailButton(customIcon: ImageBitmap?)` giữ nguyên. |
| `ui/LauncherSettingsDialog.kt` | 2 chỗ (QuickSlotConfigRow, QuickAppPickerDialog) đổi như trên, thêm `import androidx.compose.ui.graphics.asImageBitmap`. |
| `app/build.gradle.kts` | Thêm khối `composeCompiler { reportsDestination = …/compose-reports; stabilityConfigurationFiles.add(…compose-stability.conf) }`. Báo cáo chỉ nằm dưới `build/`, không commit. |
| `app/compose-stability.conf` (mới) | Liệt kê `data.AppEntry`, `data.CarPreferences`, `data.Weather` là stable. Đây đúng là lời hứa mà `@Immutable` từng đưa ra, giờ nằm ngoài tầng `data/`. |
| `test/DomainImportsTest.kt` | `dataHasNoComposeImportsOutsideAllowlist` đổi tên thành `dataHasNoComposeImports`. Allowlist 3 file bị xoá, test assert danh sách file vi phạm rỗng. Không tạo bộ test thứ hai. |

Diff gồm 8 file, thêm 23 dòng và bỏ 23 dòng (chưa tính báo cáo này). Có một file mới là `compose-stability.conf`.

**Vì sao dùng `remember(it) { it.asImageBitmap() }` mà không gọi `.asImageBitmap()` trần.** `asImageBitmap()` tạo một wrapper `AndroidImageBitmap` mới ở mỗi lần gọi, và wrapper này không override `equals`. `Image(bitmap)` lại `remember(bitmap) { BitmapPainter(bitmap) }`. Nếu gọi trần trong thân composable, mỗi lần recompose sẽ có wrapper mới, painter mới và Image vẽ lại. `remember(it)` giữ một wrapper cho mỗi `Bitmap`. Trước đây wrapper tạo một lần trong `data/` và sống trong `AppEntry`, nên cách này giữ đúng hành vi đó. Số dòng bằng cách gọi trần vì cả hai đều nằm trên đúng dòng cũ. Wrapper không copy pixel, chỉ bọc `Bitmap`, nên giá trị vẽ không đổi.

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun` với `reportsDestination`. Cột "trước" đo ở `90201c9` cộng đúng khối `reportsDestination`, chưa sửa code. Thử 3 cấu hình sau khi sửa:

- **C0**: chỉ sửa code, không có stability config.
- **C1**: config chỉ có `android.graphics.Bitmap`, như task gợi ý.
- **C2**: config liệt kê 3 class model. Đây là cấu hình được commit.

| Class (`data.`) | trước (`@Immutable`) | C0 | C1 (`Bitmap`) | **C2 (commit)** |
|---|---|---|---|---|
| `AppEntry` | stable | unstable | unstable | **stable** |
| `CarPreferences` | stable | runtime (`RearCameraTrim`, `CameraMap`) | runtime | **stable** |
| `Weather` | stable | stable (suy ra) | stable | **stable** |

| Composable / tham số | trước | C0 | C1 | **C2** |
|---|---|---|---|---|
| Tổng composable restartable / skippable | 95 / 95 | 95 / 95 | 95 / 95 | **95 / 95** |
| HomeScreen, LauncherSettingsDialog, LeftRail, RightRail, RailButton, GridPane, AppPage, AppCell, QuickSlotConfigRow, QuickAppPickerDialog | đều restartable + skippable | như trước | như trước | **như trước** |
| Tham số `stable` (toàn app) | 435 | 431 | 431 | **435** |
| `AppCell(entry: AppEntry)` | stable | không stable | không stable | **stable** |
| `QuickSlotConfigRow(iconEntry: AppEntry?)` | stable | không stable | không stable | **stable** |
| `WidgetColumn(weather: Weather?)`, `ClockCard(weather: Weather?)` | stable | không stable | không stable | **stable** |
| Class stable / unstable / runtime (toàn app) | 151 / 96 / 22 | 149 / 97 / 23 | 149 / 97 / 23 | **151 / 96 / 22** |

Nhận xét:
- **Số skippable không giảm ở cấu hình nào.** Kotlin 2.5.0 bật strong skipping mặc định, nên mọi composable restartable đều skippable. Khác biệt chỉ nằm ở cách so tham số: tham số không stable so bằng `===`, tham số stable so bằng `equals`.
- **C1 (chỉ `Bitmap`) không cứu được `AppEntry`.** `AppEntry` còn `component: ComponentName?` và `icon: Drawable?`, cả hai đều unstable từ trước. Trước đây chỉ `@Immutable` che chúng. C1 còn có tác dụng phụ: 9 field `Bitmap` ở 5 class khác trong `detect/` (QuadSurroundPreview, SideCamPreviewFrame, Frame, FrameDetector, ScreenCaptureService) đổi từ unstable sang stable, dù không class nào đổi trạng thái tổng. Vì vậy C1 không được giữ.
- **C2 khớp hoàn toàn với "trước".** Diff `app-composables.txt` và `app-composables.csv` giữa "trước" và C2 rỗng. Diff `app-classes.txt` chỉ còn hai loại dòng: dòng field `iconBitmap` đổi kiểu (`runtime ImageBitmap?` → `unstable Bitmap?`, class vẫn stable nhờ config), và 3 dòng `<runtime stability> = Stable` mà compiler in cho class không mang annotation.
- C2 giữ nguyên lời hứa của `@Immutable`, kể cả phần lời hứa vốn đã "nói dối" (`Drawable` có thể đổi). Phần này không mới: `icon` luôn bằng `null` ở cả hai chỗ tạo `AppEntry` trong `data/`.

## Kiểm tra luật tầng

```sh
grep -rn 'import androidx.compose' app/src/main/java/com/magicpro97/za002launcher/data | wc -l   # 0
grep -rn 'Immutable' app/src/main/java/com/magicpro97/za002launcher/data | wc -l                  # 0
```

**Đã thử ngược `dataHasNoComposeImports`:** chèn tạm `import androidx.compose.runtime.Immutable` vào `data/AppLog.kt` thì test đỏ với thông báo `Compose imports in data: [AppLog.kt]`. Trả file về thì test xanh. Ở `90201c9`, test này sẽ đỏ vì 3 repository.

Không đụng `domain/adas → detect.*`, `data/AppLog`, phụ thuộc data → ui/CarLayout (round 9), hay `blindspot`.

## Kết quả

Các bước chạy theo thứ tự: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`. Số liệu đếm từ XML của app và autocan-sim.

| Chỉ số | v209 | v210 |
|---|---:|---:|
| Test app / autocan-sim | 511 / 1 | 511 / 1 |
| Suite / tổng test | 78 / 512 | 78 / 512 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Số test không đổi vì vòng này sửa test cũ chứ không thêm test. Không có test nào so sánh kiểu bitmap. `PaneLaunchAndImeTest` tạo `AppEntry` không truyền `iconBitmap`, nên vẫn biên dịch được. Lint của app có 74 Warning và 4 Hint, autocan-sim có 4 Warning. `ThermalAdasPolicyTest` xanh ngay lần đầu, không phải chạy lại. Đã biên dịch `:app:compileDebugAndroidTestKotlin` và xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator** (không có thiết bị nào trong `adb devices`). Thay đổi chỉ nằm ở kiểu bitmap. `Bitmap` vẫn được giải mã và thu nhỏ ở cùng chỗ trên `Dispatchers.IO`, và `Image` nhận cùng pixel qua wrapper `asImageBitmap()`. Không giá trị vẽ nào đổi: kích thước, clip và fallback glyph giữ nguyên.

`aapt dump badging` xác nhận versionCode 210 (`git rev-list --count HEAD`), versionName 0.1 và native-code arm64-v8a. APK release nặng 10 956 692 byte, bằng v209. Bản release ký bằng khóa debug theo cấu hình dự án. SHA-256 của tệp local và của bản tải lại từ Drive za002-launcher (`rclone hashsum SHA256 --download`) trùng nhau, đều là

`F5E1BB5AC1964C137CB94E32F4FE523E3BA6E7093D46E2CD1E7C52036D6D681B`

Link Drive: https://drive.google.com/open?id=1H6qZq7hWICh-OklRbRfkcEtB--0LwWKP (đã mở không cần đăng nhập, trả 200)
