# Vòng 31b • AIDL AutoCan thành Flow

Nhánh `refactor-r25-carsignals`, nền `24f89f7` (vòng 31a).

| File main | Thêm | Xóa | Nội dung |
|---|---:|---:|---|
| data/AutoCanLink.kt | 69 | 6 | Nhận thêm `ServiceConnection` và callback, phát `events: Flow<AirEvent>` |
| CarSignals.kt | 20 | 55 | Thu Flow. Phần xử lý khung khí hậu giữ nguyên dòng |
| **Tổng** | **89** | **61** | **150 dòng** |

`AirEvent` có ba loại: `Frame` (khung khí hậu), `Linked` (đã đăng ký xong, để đọc thêm AIDL trên luồng riêng), `Lost` (service chết, xóa khí hậu). Bắt đầu thu thì bind, hủy thu thì hủy đăng ký và unbind.

Các điểm giữ nguyên:

- Khung khí hậu được xử lý ngay trên luồng Binder gọi vào, xong rồi lời gọi của AutoCan mới trả về.
- Bind, unbind và thử lại vẫn ở HandlerThread. Nhịp thử lại 1 đến 30 giây không đổi.
- Buffer không giới hạn, không conflate, không debounce.
- `start()` gọi lại thì không bind hai lần. `stop()` không cho bind lại.

Khác biệt nhỏ, chỉ khi có lỗi hoặc đúng lúc khởi động và dừng:

- Nếu xử lý một khung bị ngoại lệ, trước đây Binder trả ngoại lệ về AutoCan. Giờ ghi dòng probe `binder call air event`. Cả hai cách launcher đều không chết và khung sau vẫn nhận được, có test.
- Khung tới sau khi đã hủy thu bị bỏ qua. Trước đây nó còn ghi được vào trạng thái đã dừng.
- Sự kiện tới đúng lúc Flow chưa kịp chờ thì do HandlerThread xử lý, như vòng 30.

## Test

- `CarSignalsAidlTest` thêm 1 test lỗi khung, thành 10 test. Cả 10 xanh trên code cũ rồi mới sửa.
- `VendorFlowTest` 2 test: collector đang bận vẫn nhận đủ 1 000 sự kiện, đúng thứ tự, cho cả broadcast và AIDL. Thử đổi sang buffer 64 thì cả 2 test đỏ.

## Kết quả gate

Test JVM 587 (586 + 1), 0 lỗi. `DomainImportsTest` 4/4, `ThermalAdasPolicyTest` 4/4. Lint release app 0 lỗi, 70 cảnh báo, 4 gợi ý. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh. Compose: composable 96/96 và tham số 438/2 giữ nguyên. Class stable 147 thành 148, unstable 109 thành 110, runtime 24 thành 25, do ba lớp `AirEvent` mới; không class cũ nào đổi nhãn.

## Kiểm trên emulator, so với v244

AVD `za002_ref` API 36, `-read-only`, 1600×720. APK release arm64 v244, rồi cài đè APK release dựng từ mã nguồn vòng này. AutoCan Sim đã cài sẵn trong AVD nên đường AIDL là thật.

| Kiểm | v244 | vòng 31b |
|---|---|---|
| Home đứng yên, GPS giả 35 km/h | | 0 pixel khác, 230 node, chỉ khác một tên class do R8 rút gọn |
| Bind AutoCan, đăng ký, khung đầu 22.5 / 24.0 / quạt 3 | có | giống hệt |
| Broadcast phanh tay bật, tắt và khí hậu | có | cùng dòng probe, cùng thứ tự |
| REVSTATUS bật mở camera lùi, HUD hiện R | có | có. Chỉ khác ảnh camera giả đang chuyển động và một icon thông báo |
| Giết tiến trình AutoCan Sim | tự bind lại | tự bind lại, màn hình sau đó 0 pixel khác |
| Crash | 0 | 0 |

Chưa kiểm: xe thật, USB-CAN thật, xi nhan thật, instrumentation, thời gian khung hình.

## Đối chiếu Done means của item 59

| Mục | Trạng thái | Bằng chứng |
|---|---|---|
| Không còn singleton tĩnh thay DI | **Chưa đạt** | `AppLog.shared` 0 kết quả. Còn `Za002App.trimCallbacks` và `ScreenToolsService.activeRecordingUri` |
| Tầng domain/data/ui rõ ràng, có test JVM | **Chưa đạt** | Domain sạch, `DomainImportsTest` 4/4. `WeatherRepository` hết import gói gốc. `CarPrefsRepository` còn 17 import từ `detect`. `AutoCanLink` import 8 ký hiệu từ gói gốc (hằng AutoCan và hàm log binder trong `CarProbe.kt`). Gói gốc còn 21 file |
| Callback CAN/GPS chuyển Flow, có test | **Đạt một phần** | GPS, USB-CAN, AIDL khí hậu, broadcast khí hậu và phanh tay đã là Flow, có test. Còn `REVSTATUS` trong `Za002App` và callback chẩn đoán của `AirScan`. Kết nối MCU chỉ giữ binder cho poll, không phát sự kiện |
| Profile Compose có số đo trước/sau | **Đạt** với số đo trình biên dịch | Đo mỗi vòng, composable không đổi từ vòng 25. Chưa đo lúc chạy |
| Mỗi vòng build + test xanh, lint 0 | **Đạt** cho vòng 25 đến 31b | Vòng 27 có một lần đỏ `ThermalAdasPolicyTest` do hẹn giờ thật, chạy lại xanh |
| UI emulator không đổi | **Đạt** cho Home và màn lùi | Bảng trên. Các màn khác chưa so |

## Cần thử trên xe

| Triệu chứng | Commit liên quan | Lùi về |
|---|---|---|
| Tốc độ, số, phanh tay, cửa từ USB-CAN sai hoặc chập chờn | vòng 26 `8668420`, vòng 27 `c76a3aa` | `0daf668` |
| Mất khí hậu đã nhớ sau khi khởi động lại | vòng 26 `8668420`, vòng 28 `86496eb` | `0daf668` |
| Rút USB-CAN, tốc độ không chuyển sang GPS; pin hoặc số R dự phòng sai | vòng 29 `412adfd` | `86496eb` |
| Phanh tay hoặc khí hậu qua broadcast không cập nhật | vòng 30 `c1a904f` | `412adfd` |
| Khí hậu AutoCan đứng im, không nối lại sau khi AutoCan chết | vòng 31a `24f89f7`, vòng 31b (commit này) | `c1a904f` |
