# Vòng 26 • Bộ ghép frame VF3 sang domain, SharedPreferences khí hậu sang data

Nhánh `refactor-r25-carsignals`, nền `0daf668` (vòng 25).

## Phạm vi

| File main | Thêm | Xóa | Nội dung |
|---|---:|---:|---|
| domain/Vf3Frame.kt | 57 | 0 | `Vf3FrameAssembler` chuyển nguyên văn, không import gì |
| Vf3UsbCan.kt | 1 | 60 | Bỏ lớp trên, sửa import |
| data/CarSettings.kt | 7 | 0 | `readClimateFrame`, `saveClimateFrame` |
| CarSignals.kt | 6 | 13 | Bốn chỗ đọc/ghi SharedPreferences gọi hai hàm trên |
| **Tổng** | **71** | **73** | **144 dòng, đếm cả hai chiều như vòng 25** |

Khóa đã lưu giữ nguyên: tệp `car_climate_last`, khóa `frame`, chuỗi năm trường `ac|trái|phải|quạt|hướng gió`, `?` là không có số đọc. Ghi vẫn dùng `apply()`.

Chưa làm vì vượt ngân sách:

- `Vf3Plausibility` là logic thuần, chuyển thêm khoảng 80 dòng.
- `encodeClimate`/`decodeClimate` phụ thuộc `ClimateState` ở gói gốc, nên muốn vào domain phải chuyển cả `ClimateState`. Vòng 23 đã chốt model `@Immutable` ở lại, xem đề xuất vòng 28.

## Test

Thêm 2 test vào `ClimateCacheTest`. Test thứ nhất đọc chuỗi mà bản cũ đã lưu rồi ghi lại vào đúng tệp và khóa, tên tệp và khóa viết thẳng trong test. Test thứ hai kiểm tra máy cài mới chưa có dữ liệu. `Vf3UsbCanTest` chỉ thêm import. Bộ ghép frame dùng lại test cũ: cắt ở mọi vị trí, nhiễu, sai checksum, hết hạn 250 ms.

## Kết quả gate

| Chỉ số | vòng 25 | vòng 26 |
|---|---:|---:|
| Test JVM (app + autocan-sim) | 562 | 564 (563 + 1) |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint release app: lỗi / cảnh báo / gợi ý | 0 / 72 / 4 | 0 / 70 / 4 |

`DomainImportsTest` 4/4, không đổi allowlist. `ThermalAdasPolicyTest` 4/4 xanh ngay lần đầu. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh.

Compose, `:app:compileReleaseKotlin --rerun` trên `0daf668` và trên vòng này:

| Chỉ số | trước | sau |
|---|---:|---:|
| Composable restartable / skippable | 96 / 96 | 96 / 96 |
| Tham số stable / unstable | 438 / 2 | 438 / 2 |
| Class stable / unstable / runtime | 147 / 108 / 24 | 147 / 108 / 24 |

`app-composables.txt` và `.csv` giống hệt. `app-classes.txt` chỉ đổi gói của `Vf3FrameAssembler`.

## Đối chiếu Done means của item 59

| Mục | Trạng thái | Bằng chứng |
|---|---|---|
| Không còn singleton tĩnh thay DI | **Chưa đạt** | `git grep "AppLog\.shared"` ra 0 kết quả. `Http.shared` là field private của lớp `@Singleton`, không phải đường tĩnh. Còn 2 trạng thái tĩnh: `Za002App.trimCallbacks` (NotificationCenter và Address dùng) và `ScreenToolsService.activeRecordingUri` (HousekeepingWorker dùng). `ScreenCaptureService` còn 3 biến tĩnh chỉ cho test. |
| Tầng domain/data/ui rõ ràng, có test JVM | **Chưa đạt** | Domain sạch, `DomainImportsTest` 4/4. `CarPrefsRepository` trong data còn 17 import từ `detect`, `WeatherRepository` import `hasFineLocation` từ gói gốc. Gói gốc còn 21 file Kotlin (bản đầu của báo cáo ghi nhầm 93). |
| Callback CAN/GPS chuyển Flow, có test | **Chưa đạt** | GPS tốc độ và GPS địa chỉ đã dùng `listenerFlow` (`ListenerFlowTest` 3/3). Frame USB-CAN đã dùng `vf3FrameFlow` (`Vf3UsbCanTest` 17/17). AIDL AutoCan, broadcast khí hậu và phanh tay, MCU vẫn là callback ghi thẳng vào `MutableStateFlow`. |
| Profile Compose có số đo trước/sau | **Đạt** với số đo trình biên dịch | Bảng trên. Thời gian khung hình lúc chạy thì chưa kiểm. |
| Mỗi vòng build + test xanh, lint 0 | **Đạt** cho vòng 26 | Bảng gate. Lint 0 lỗi, còn 70 cảnh báo. |
| UI emulator không đổi | **Chưa kiểm** | Vòng này không chạy emulator. Không file nào trong `ui/` thay đổi. |

## Khảo sát phần còn lại của CarSignals, chưa sửa

- **GPS.** Đã là Flow. Chỉ cần chuyển `gpsSpeed` và `hasFineLocation`/`hasCoarseLocation` sang data, việc này gỡ luôn import ngược của `WeatherRepository`. `speedFrom` không còn nơi nào gọi, đề nghị xóa.
- **Broadcast.** Khí hậu và phanh tay chung một receiver. Có thể thêm một Flow broadcast trong data dựa trên `listenerFlow`. Cần giữ hai điểm: đăng ký lỗi phải ghi probe như hiện nay (`listenerFlow` nuốt `SecurityException`), và dữ liệu khí hậu vẫn đi qua `absorbCan` với `RANK_PUSH`.
- **Poll Settings/MCU.** Tách phần quyết định giá trị (pin lấy Settings, rồi MCU, rồi trợ năng; nhịp 1 giây hoặc 2 giây khi có USB) thành hàm thuần có test, trước khi đổi vòng lặp Handler sang coroutine. Phải cập nhật số mirror trước khi rẽ nhánh USB vì cam lùi dùng giá trị này.
- **AIDL AutoCan.** Rủi ro cao nhất, nên làm cuối. Tách một nguồn trong data lo bind, đăng ký, thử lại 1 đến 30 giây và hủy, phát sự kiện khung khí hậu hoặc mất kết nối. Test bằng binder giả: hủy đúng một lần, bỏ khung trắng, mất kết nối thì thử lại. `stop()` hiện đóng luôn HandlerThread nên một `CarSignals` không khởi động lại được, cần giữ hợp đồng này.

## Đề xuất thứ tự

1. Vòng 27: `Vf3Plausibility` và `ReverseCanLogBudget` sang domain, khoảng 125 dòng.
2. Vòng 28: `ClimateState` cùng encode/decode sang domain, bỏ `@Immutable`. Các field đều nguyên thủy hoặc `String` và cùng module nên trình biên dịch dự kiến vẫn suy ra stable như `Vf3CanFrame`, phải đo lại. Việc này đổi quyết định ở vòng 23 nên cần chủ đồng ý.
3. Vòng 29: GPS và quyền vị trí sang data, tách hàm thuần của poll.
4. Vòng 30: broadcast. Vòng 31: AIDL.
