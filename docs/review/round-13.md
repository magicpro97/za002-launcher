# Vòng 13 · item 59 · v211

Vòng này gỡ phụ thuộc cuối cùng `data → ui`. Tính từ `870853d` (v210), `data/CarPrefsRepository.kt` không còn import `ui.CarLayout`. Cách làm giống vòng 11 với `Home`: phần thuần chuyển sang `domain`, còn màu Compose và `R.drawable` ở lại `ui` dưới dạng extension. Không có giá trị hiển thị, màu hay nhãn tiếng Việt nào đổi.

Luật tầng sau vòng này:
- `domain/**` chỉ import trong `domain`, trừ allowlist `domain/adas → detect.*` (giữ nguyên).
- `data/**` không import Compose (như vòng 12) và **không import `…za002launcher.ui.`** (mới).
- `ui/**` được import cả `domain` lẫn `data`.

## Symbol chuyển chỗ

File mới **`domain/CarLayout.kt`** (cùng tên với file cũ, khác package) nhận phần thuần:

| Symbol | Trước (`ui/CarLayout.kt`) | Sau (`domain/CarLayout.kt`) |
|---|---|---|
| `PLATE_MAX`, `DEFAULT_PLATE` | `internal const` | giữ nguyên |
| `sanitizePlate`, `clampBubble`, `carColor`, `carModel` | `internal fun` | giữ nguyên |
| `CAR_MODELS` | `internal val`, 2 model | giữ nguyên, bỏ 3 tham số màu/ảnh |
| `CarColor` | `enum(id, label, swatch: Color, res: Int)` | `enum(id, label)` |
| `CarModel` | `@Immutable class(id, label, body, trim, width, length, photo)` | `class(id, label, width, length)` |
| `CarSign` | `@Immutable data class(art, kmh, label)` | `data class(art, kmh, label)` (bỏ `@Immutable`) |
| `CAR_BOX_W`, `CAR_BOX_H`, `OVERLAY_SCALE` | `internal const` | giữ nguyên |

**`ui/CarLayout.kt`** chỉ còn phần Compose/Android. Mọi khai báo vẫn `internal`:

| Extension / hàm | Nguồn giá trị |
|---|---|
| `CarColor.swatch: Color` | `when (this)`, 5 nhánh với đúng 5 mã màu cũ |
| `CarColor.res: Int` | `when (this)`, 5 nhánh `R.drawable.vf3_model_*` cũ |
| `CarModel.body: Color`, `CarModel.trim: Color` | `if (id == "vf3") <màu VF3> else <màu VF5>` |
| `CarModel.photo: Int?` | `if (id == "vf3") R.drawable.vf3_model_yellow else null` |
| `carDrawable(color)`, `p127Drawable(kmh)` | giữ nguyên, không đổi thân hàm |

Nhờ extension, các chỗ gọi `color.swatch`, `model.body`, `model.trim`, `baseModel.photo` và `CarColor.YELLOW.res` không phải sửa chữ nào. Riêng `detect/CameraOverlayHost` phải thêm `import …ui.swatch` (cùng kiểu `ui.blue` ở vòng 11).

Nơi gọi đổi import sang `domain`:
- **Đổi `ui.X` → `domain.X`:** `data/CarPrefsRepository` (6 dòng), `ModelImport`, `detect/CameraOverlayHost`, test `ModelImportTest`.
- **Thêm import `domain.X` (trước đây cùng package `ui` nên không cần):** `ui/CarStatusPane`, `ui/HomeScreen`, `ui/HomeUiState`, `ui/HomeViewModel`, `ui/LauncherSettingsDialog`, test `ui/CarLayoutTest`.

Test `CarLayoutTest` ở lại package `ui` vì nó kiểm cả phần thuần lẫn `carDrawable`/`photo`/`res`. `androidTest` không dùng symbol nào trong số này.

Diff gồm 15 file (tính cả báo cáo này): 1 file mới `domain/CarLayout.kt`, 3 file test, `compose-stability.conf`, và 10 file main.

## Không đổi giá trị nào

Tách token (mã màu `0x…`, `R.drawable.*`, chuỗi, số `…f`, hằng nguyên) từ `ui/CarLayout.kt` ở `870853d` rồi so với `domain/CarLayout.kt` + `ui/CarLayout.kt` mới, sau khi sort. Diff chỉ có thêm 3 chuỗi `"vf3"`, là khóa so sánh `id` trong 3 extension `body`/`trim`/`photo`, không phải giá trị hiển thị. Đã đọc lại từng cặp: màu và drawable gắn đúng enum/model như cũ. `carColor` vẫn trả `CarColor.YELLOW` khi id lạ, và `CAR_MODELS.first()` vẫn là VF3.

Khác biệt kỹ thuật duy nhất là màu/res chuyển từ field lưu sẵn sang getter `when`. `Color` là value class bọc `Long`, nên getter không cấp phát và cho cùng giá trị. **File đổi giá trị: không có.**

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun`, dùng reports đã bật từ vòng 12. Cột "trước" là `870853d`. Có 2 lần đo sau khi sửa:
- **S0**: chỉ sửa code, giữ nguyên `compose-stability.conf`.
- **S1**: thêm `domain.CarModel` và `domain.CarSign` vào `compose-stability.conf`, cùng một dòng chú thích. Đây là cấu hình được commit.

| Chỉ số | trước | S0 | **S1 (commit)** |
|---|---|---|---|
| Composable restartable / skippable | 95 / 95 | 95 / 95 | **95 / 95** |
| Tham số `stable` (toàn app) | 435 | 432 | **435** |
| Class stable / unstable / runtime | 151 / 96 / 22 | 151 / 96 / 22 | **151 / 96 / 22** |
| class `CarColor` (enum) | stable (3 tham số `stable carColor: CarColor`) | như trước | **như trước** |
| class `CarModel` | `ui.CarModel` stable (`@Immutable`) | `domain.CarModel` stable (suy ra) | **stable** |
| class `CarSign` | `ui.CarSign` stable (`@Immutable`) | `domain.CarSign` stable (suy ra) | **stable** |
| 3 tham số `vector: CarModel` (CarStatusPane) | stable | **không stable** | **stable** |
| `HomeUiState.carModel` | stable | runtime | **stable** |

Nhận xét:
- **S0 giảm 3 tham số stable.** Lý do giống `Weather` ở vòng 12: class được suy ra là stable, nhưng tham số kiểu đó vẫn không được đánh dấu stable khi class không mang annotation. Vì vậy cần stability config.
- **S1 khớp hoàn toàn với "trước".** Diff `app-composables.txt` và `app-composables.csv` giữa "trước" và S1 rỗng. Diff `app-classes.txt` chỉ còn hai khối `CarModel`/`CarSign` đổi package `ui.` → `domain.`, mất 3 field `body`/`trim`/`photo`, và có thêm dòng `<runtime stability> = Stable` mà compiler in cho class không mang annotation.
- `CarSign` không làm giảm tham số nào ở S0, vì nó chỉ đi qua `List<CarSign>`. Nó vẫn được đưa vào config để giữ lời hứa `@Immutable` cũ, giống cách vòng 12 đưa `Weather` vào.

## Kiểm tra luật tầng

```sh
grep -rn 'za002launcher.ui' app/src/main/java/com/magicpro97/za002launcher/data | wc -l   # 0
```

**Test mới `DomainImportsTest.dataHasNoUiImports`**, cùng bộ test với 3 test cũ, không tạo bộ thứ hai. Test quét `data/**` và assert không file nào có dòng `import com.magicpro97.za002launcher.ui.`. Ba luật cũ (`domainHasNoAndroidImports`, `domainImportsNoOtherProjectLayer` với allowlist `adas/*` → `detect.*`, `dataHasNoComposeImports`) giữ nguyên.

**Đã thử ngược:** chèn tạm `import com.magicpro97.za002launcher.ui.launcherPalette` vào `data/AppLog.kt` thì test đỏ với thông báo `ui imports in data: [AppLog.kt]`. Trả file về (`git checkout`) thì test xanh. Ở `870853d`, test này sẽ đỏ vì `CarPrefsRepository.kt`.

Không đụng `domain/adas → detect.*`, 6 file trộn tầng ở gốc, hay `blindspot`.

## Kết quả

Các bước chạy theo thứ tự: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`. Số liệu đếm từ XML của app và autocan-sim.

| Chỉ số | v210 | v211 |
|---|---:|---:|
| Test app / autocan-sim | 511 / 1 | 512 / 1 |
| Suite / tổng test | 78 / 512 | 78 / 513 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint của app có 74 Warning và 4 Hint, autocan-sim có 4 Warning. `ThermalAdasPolicyTest` xanh ngay lần đầu, không phải chạy lại. Đã biên dịch `:app:compileDebugAndroidTestKotlin` và xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator, chỉ đổi chỗ khai báo.** Cách vẽ không đổi, và giá trị màu/drawable/nhãn giống từng byte (xem trên).

`aapt dump badging` xác nhận versionCode 211 (`git rev-list --count HEAD`), versionName 0.1 và native-code arm64-v8a. APK release nặng 10 956 692 byte, bằng v210. Bản release ký bằng khóa debug theo cấu hình dự án. SHA-256 của tệp local và của bản tải lại từ Drive za002-launcher (`rclone hashsum SHA256 --download`) trùng nhau, đều là

`2FFC0F88655127B5CAFB7949373FD209CAFA8B6D8BFF6B3CF73CE463E615BFC4`

Link Drive: https://drive.google.com/open?id=1B2QQtf6geZtao2rOyBNGni9aXVXw_nON (đã mở không cần đăng nhập, trả 200)
