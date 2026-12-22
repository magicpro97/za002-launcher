# Vòng 11 · item 59 · v209

Vòng này gỡ đúng ba import chéo tầng mà round-10.md ghi là nợ. Tính từ `0f16da8` (v208), các khai báo dùng chung được chuyển vào `domain/`, còn nơi gọi đổi `import` sang `domain`. Không có giá trị nào đổi. Không đụng tới hằng hay file nào ngoài phạm vi ba phụ thuộc này.

Luật tầng sau vòng này:
- `domain/**` không import `android.`, `androidx.`, `…za002launcher.data.`, `…za002launcher.ui.`, và không import class ở package gốc.
- `data/**`, `ui/**`, package gốc, `activitycenter/**` và `detect/**` được import `domain`.
- `data/**` không import Compose, trừ allowlist 3 repository giữ nguyên như round 9.

## Ba phụ thuộc đã gỡ

| # | Trước | Khai báo chuyển từ → đến | Nơi gọi đổi import sang `domain` |
|---|---|---|---|
| 1 | `domain/DrivingState.kt` → `…za002launcher.USB_CAN_STALE_TIMEOUT_MS` | `Vf3UsbCan.kt` (gốc) → `domain/DrivingState.kt` | Vf3UsbCan, activitycenter/TripLog, activitycenter/VehicleAlertMonitor, data/Address, test ui/DrivingStatusBarTest |
| 2 | `domain/LocationRequestPolicy.kt` → `data.LatLng`, `data.SpeedLimit`, `data.gridCell`, `data.metersBetween` | `LatLng`, `SpeedLimit`, `metersBetween` từ `data/SpeedLimit.kt`, và `gridCell` cùng hằng `ADDRESS_CELL_DEG` từ `data/Address.kt` → file mới `domain/Location.kt` | data/Address, data/SpeedLimit, test data/AddressTest. Hai file LocationRequestPolicy(+Test) bỏ import vì giờ cùng package. |
| 3 | `domain/WidgetLayout.kt` → `ui.Home` | `object Home` từ `ui/Theme.kt` → file mới `domain/Home.kt`, trừ 4 màu (xem dưới) | AppPane, FullscreenHomeOverlay, detect/CameraOverlayHost, detect/TurnSignalCameraController, ui/{Theme, CarStatusPane, Glyphs, HomeScreen, HomeUiState, WidgetColumn}, test {PaneBoundsTest, PaneLaunchAndImeTest, PersistenceAndRestoreTest, ui/ContrastTest}, androidTest FullscreenHomeOverlayTest. WidgetLayout(+Test) bỏ import vì giờ cùng package. |

Ghi chú:
- **Visibility không đổi.** Mọi khai báo vẫn `internal` như cũ. Riêng `ADDRESS_CELL_DEG` phải đi theo `gridCell`, vì `gridCell` là nơi duy nhất dùng nó.
- **`LatLng` và `SpeedLimit` không có `@Immutable`.** Chúng chỉ có field `Double`/`Int`/`String`, không có `List`/`Map`, nên không cần bỏ annotation và không có gì phải hỏi.
- **`object Home` không chỉ chứa `Int`** như mô tả ban đầu. Ngoài hình học (`Int`/`IntArray`) và hai `List<String>` (`VI_WEEKDAY`, `CAL_HEADER`), nó còn giữ 4 màu Compose `navy`, `green`, `red`, `blue` (`androidx.compose.ui.graphics.Color`). Chuyển nguyên object thì `domain` phải import `androidx`. Chủ đã chọn phương án A. `domain.Home` nhận toàn bộ phần không Compose. 4 màu ở lại `ui/Theme.kt` dưới dạng extension property `internal val Home.navy: Color get() = Color(0xFF19233A)` (tương tự cho green/red/blue), giữ đúng giá trị cũ. Vì vậy 34 chỗ gọi `Home.navy`/`Home.red`/… không phải sửa chữ nào. Chỉ `detect/CameraOverlayHost` thêm `import …ui.blue`. Các file trong package `ui` thấy extension mà không cần import.
- **Không đổi giá trị nào.** Đã so 30 dòng `val`/`const val` của `Home` ở `0f16da8` với `domain/Home.kt` cộng 4 extension, và kết quả trùng khớp (`diff` rỗng). Byte của `ui/Theme.kt` có đổi vì object rời đi, nhưng không có số đo hay màu nào đổi. Khác biệt duy nhất: 4 màu chuyển từ field lưu sẵn sang getter. `Color` là value class bọc `Long`, nên getter không cấp phát và cho cùng giá trị.

Diff gồm 30 file, thêm 147 dòng và bỏ 112 dòng. Trong đó có 2 file mới (`domain/Home.kt`, `domain/Location.kt`), 9 file test và 1 file androidTest. Lọc `git diff -U0` bỏ các dòng `import`/`package`/dòng trống thì chỉ còn lại ba nhóm: khối khai báo đã chuyển (bỏ ở chỗ cũ, thêm y nguyên ở `domain`), 4 extension màu, và test mới. Hai import thừa (`kotlin.math.floor` trong Address, `kotlin.math.hypot` trong SpeedLimit) đã bỏ cùng hàm dùng chúng.

## Cây package `com.magicpro97.za002launcher` (src/main, số file .kt)

```
                 trước  sau
(gốc)              19   19
activitycenter     12   12
camera              1    1
data               11   11
detect             31   31
detect/gl           4    4
di                  2    2
domain              7    9   (+Home.kt, +Location.kt)
domain/adas         4    4
startup             1    1
thermal             2    2
ui                 14   14
work                2    2
```

## Kiểm tra luật tầng

```sh
grep -rn '^import com.magicpro97.za002launcher\.' app/src/main/java/com/magicpro97/za002launcher/domain | grep -v '\.domain\.'
```

Lệnh trên chỉ còn trả các import `detect.*` trong `domain/adas` (AdasHudLogic, Tracker, Warning), có từ vòng 8. Không còn dòng nào trỏ tới `data.`, `ui.` hay package gốc. `grep -rn '^import android' …/domain` vẫn rỗng.

**Test mới `DomainImportsTest.domainImportsNoOtherProjectLayer`**, cùng bộ test với hai test cũ, không tạo bộ thứ hai:
- Quét đệ quy `domain/**`. Bắt mọi dòng `import com.magicpro97.za002launcher.<x>` mà `<x>` không bắt đầu bằng `domain.`. Cách này phủ `data.*`, `ui.*`, class ở package gốc (tên không có dấu chấm) và cả package khác như `activitycenter`, nên chặt hơn yêu cầu một chút.
- **Ngoại lệ ghi tường minh:** cặp (file trong `adas/`, import `detect.*`) được tách riêng, không lặng lẽ bỏ qua. Test assert tập file ngoại lệ đúng bằng `{adas/AdasHudLogic.kt, adas/Tracker.kt, adas/Warning.kt}`. Thêm file adas mới import `detect`, hoặc dọn được một file, đều làm test đỏ, nên allowlist chỉ được thu hẹp, không được nới ra.
- **Đã thử ngược:** chèn tạm vào `domain/Lunar.kt` ba dòng `import …Za002App`, `…ui.LauncherPalette` và `…data.LogMirror` thì test đỏ với thông báo `domain imports another layer: [(Lunar.kt, Za002App), (Lunar.kt, ui.LauncherPalette), (Lunar.kt, data.LogMirror)]`. Trả file về thì test xanh. Ở `0f16da8`, test này sẽ đỏ vì đúng ba phụ thuộc đã gỡ.
- **Ảnh hưởng:** từ nay `domain` không còn kéo được khai báo từ tầng khác vào. Hằng và kiểu dùng chung phải khai ở `domain`, còn tầng ngoài import vào.

**Nợ còn lại cho vòng sau:** `domain/adas` → `detect.*` gồm `Frame`, `LaneDeparture`, `LaneLevel`, `WarnLevel`, `MIN_OBJECT_PX`, `FisheyeEstimate`, `ObjectClass`, `SurroundSide`. Vòng này không sửa. Allowlist 3 repository Compose trong `data/` và phụ thuộc data → ui/CarLayout (round 9) cũng giữ nguyên.

## Kết quả

Các bước chạy theo thứ tự: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`. Số liệu đếm từ XML của app và autocan-sim.

| Chỉ số | v208 | v209 |
|---|---:|---:|
| Test app / autocan-sim | 510 / 1 | 511 / 1 |
| Suite / tổng test | 78 / 511 | 78 / 512 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint của app có 74 Warning và 4 Hint, autocan-sim có 4 Warning. Ba cảnh báo cũ nằm trong file có sửa import nhưng không ở dòng đã sửa: `SdCardPath` ×2 ở TripLog và `UsableSpace` ở VehicleAlertMonitor. Tổng số cảnh báo không đổi. `ThermalAdasPolicyTest` xanh ngay lần đầu, không phải chạy lại. Đã biên dịch `:app:compileDebugAndroidTestKotlin` và xanh, chưa chạy instrumentation.

Không chạm UI, bỏ ảnh emulator. `ui.Home` chuyển chỗ nên byte file đổi, nhưng không giá trị bố cục hay màu nào đổi (xem trên).

`aapt dump badging` xác nhận versionCode 209 (`git rev-list --count HEAD`), versionName 0.1 và native-code arm64-v8a. APK release nặng 10 956 692 byte, bằng v208. Bản release ký bằng khóa debug theo cấu hình dự án. SHA-256 của tệp local và của bản tải lại từ Drive za002-launcher (`rclone hashsum SHA256 --download`) trùng nhau, đều là

`2F50A8079AC964C654DE8EBDDF5565D8E5E68FAFF424A2FF13099E5353AE2854`

Link Drive: https://drive.google.com/open?id=1nJ3e8Sz0Vy1ikrll6sldJMG8tZr0s7Ek
