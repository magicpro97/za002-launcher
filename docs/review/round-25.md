# Vòng 25 • Tách phần đọc Settings và xử lý tín hiệu xe

Nhánh `refactor-r25-carsignals`, nền `cc5d8ce` (v244). `CarSignals.kt` giảm từ 650 xuống 599 dòng. Cả trước và sau, UI nhận 7 `StateFlow` gồm climate, battery, canSpeed, gear, parking, usbFrame và usbStatus. Import Compose duy nhất là `@Immutable` cho `ClimateState`, giữ ở gói gốc theo vòng 23.

## Phạm vi

| File main | Thêm | Xóa | Nội dung |
|---|---:|---:|---|
| CarSignals.kt | 7 | 58 | Gọi hàm đã tách, tiếp tục duyệt extras đến giá trị hợp lệ đầu tiên |
| domain/CarSignalValues.kt | 45 | 0 | Chuyển nguyên văn resolveCanSpeed, gearText, tempText và tách mcuFlag khỏi Intent |
| data/CarSettings.kt | 23 | 0 | Chuyển nguyên văn readSettingsInt, readBatteryPercent và khóa pin |
| AirScan.kt | 1 | 0 | Import |
| Za002App.kt | 2 | 0 | Import |
| detect/ScreenCaptureService.kt | 2 | 2 | Import |
| **Tổng** | **80** | **60** | **140 dòng tính cả import, chú thích và dòng trống** |

Test JVM dùng lại các trường hợp tốc độ CAN và số xe. Thêm 3 test trong `CanSignalsLogicTest` cho ưu tiên chuỗi nhiệt độ, định dạng số dự phòng và các kiểu giá trị cờ phanh tay. `GearTextTest` và `MemoryLeakInstrumentationTest` chỉ đổi import. Giữ nguyên `DomainImportsTest` và `compose-stability.conf`.

## Còn lại của item 59

- Vòng 26 có thể tách bộ nhớ đệm khí hậu (SharedPreferences và encode/decode) sang data. Codec đang dùng trực tiếp `ClimateState`, đưa thẳng vào domain sẽ tạo phụ thuộc ngược.
- Phần I/O còn trong CarSignals gồm GPS, quyền vị trí, mở màn hình hãng, AIDL, broadcast và lịch poll. GPS đã dùng `listenerFlow`, USB-CAN có `vf3FrameFlow`. Còn kiểm tra vòng đời đăng ký và hủy callback AutoCan/MCU khi tách tiếp. Phần assembler và plausibility của Vf3UsbCan nêu ở vòng 24 nằm ngoài vòng này.
- Chưa rà toàn bộ singleton/DI, chưa chạy instrumentation, so sánh UI trên emulator hay thử xe. Không sửa UI, cam lùi, Back ở Home, cảnh báo điểm mù hoặc cách hiển thị tốc độ trung tâm.

## Kết quả gate

Chạy lại toàn bộ sau khi nhận bàn giao, một lệnh: `gradlew --continue testDebugUnitTest --rerun lintRelease :app:compileDebugAndroidTestKotlin assembleRelease`, BUILD SUCCESSFUL.

| Chỉ số | v244 | vòng 25 |
|---|---:|---:|
| Test JVM (app + autocan-sim) | 559 | 562 (561 + 1) |
| Thất bại / lỗi / bỏ qua | | 0 / 0 / 0 |
| Lint release app: lỗi / cảnh báo / gợi ý | | 0 / 72 / 4 |

`DomainImportsTest` 4/4 và `ThermalAdasPolicyTest` 4/4 xanh ngay lần đầu. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh. Hai task này báo UP-TO-DATE vì đầu ra đã có từ lần dựng trước trên cùng mã nguồn.

`baseline-prof.txt` còn 3 dòng trỏ tới `CarSignalsKt` cho `gearText`, `readSettingsInt` và `readBatteryPercent`. Các dòng này không còn khớp hàm nào nên ba hàm đó không được biên dịch trước, không ảnh hưởng hành vi. Tệp do công cụ sinh, cập nhật ở lần sinh profile kế tiếp.
