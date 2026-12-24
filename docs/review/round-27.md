# Vòng 27 • Bộ lọc hợp lý và hạn mức log số lùi sang domain

Nhánh `refactor-r25-carsignals`, nền `8668420` (vòng 26).

`Vf3Plausibility` và `ReverseCanLogBudget` chuyển nguyên văn từ `Vf3UsbCan.kt` sang `domain/Vf3Frame.kt`. So các dòng đã xóa với các dòng đã thêm (bỏ import) thì giống hệt. Không đổi ngưỡng, thời hạn hay số dòng log.

| File main | Thêm | Xóa |
|---|---:|---:|
| Vf3UsbCan.kt | 2 | 61 |
| domain/Vf3Frame.kt | 61 | 0 |
| **Tổng** | **63** | **61** |

Không thêm test, vì hai lớp đã có test sẵn: `Vf3UsbCanTest` (nhiễu một khung, dốc tốc độ, nhảy tốc độ, hết hạn 250 ms, khóa khi rời P) và `ReverseCameraTest` (log chuyển trạng thái, tối đa 25 dòng mỗi lần lùi). Hai file test chỉ đổi import.

## Kết quả gate

| Chỉ số | vòng 26 | vòng 27 |
|---|---:|---:|
| Test JVM (app + autocan-sim) | 564 | 564 (563 + 1) |
| Lint release app: lỗi / cảnh báo / gợi ý | 0 / 70 / 4 | 0 / 70 / 4 |
| Composable restartable / skippable | 96 / 96 | 96 / 96 |
| Tham số stable / unstable | 438 / 2 | 438 / 2 |
| Class stable / unstable / runtime | 147 / 108 / 24 | 147 / 108 / 24 |

Lần chạy đầu đỏ 1 test: `ThermalAdasPolicyTest.monitorFallsBackToSysfsWhenHalUnavailableAndLogsUnavailableOnce`, dòng 64, khi test chạy cùng lúc với R8 và lint. Chạy lại toàn bộ suite một mình thì xanh 564/564. `DomainImportsTest` 4/4. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh.

## So Home trên emulator với v244

AVD `za002_ref` API 36, chạy `-read-only` nên AVD không bị ghi, 1600×720, 160 dpi. Cài APK release arm64 v244 (`cc5d8ce`), sau đó cài đè APK release của vòng này. Mỗi lần đều khởi động lạnh, giờ đặt 10:00, tắt mạng, GPS giả 35 km/h. Trước đó ghi sẵn `car_climate_last.xml` theo định dạng cũ.

| So sánh | Pixel khác | Node khác |
|---|---:|---:|
| v244 với v244 (đối chứng) | 0 | 0 / 230 |
| v244 với vòng 27 | 0 | 0 / 230 |

Sau khi cài đè, khung xe vẫn hiện 22.5, 24.0, AC và quạt 3 từ dữ liệu cũ. Không có crash. Phép so này chỉ phủ màn Home đứng yên, không phủ camera, USB-CAN hay tín hiệu AutoCan.

![Home vòng 27](round-27-home.png)
