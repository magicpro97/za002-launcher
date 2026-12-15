# Item 38.1 — Chế độ đêm

Cài đặt Launcher → **Chế độ đêm**: **Tự động**, **Sáng**, **Tối**. Tự động dùng giờ địa phương của máy: từ 18:00 (gồm) đến 06:00 (không gồm). Không cần khởi động lại. Bản cài đè cùng chữ ký giữ DataStore; không gỡ bản cũ trước khi cập nhật.

Xuất/Nhập cấu hình giữ các khóa hiệu chuẩn hiện có và thêm `night_mode`. Tệp thiếu khóa dùng `AUTO`; giá trị khác `AUTO`, `DAY` hoặc `NIGHT` bị từ chối trước khi ghi. Đổi chế độ không đổi thiết lập camera, giao diện lớp phủ camera gốc hay cơ chế nhường camera.

## Ảnh và kiểm tra emulator

- [DAY](home-day.png) · [NIGHT](home-night.png) — ảnh PNG gốc từ `adb exec-out screencap -p`, cùng màn Home, `emulator-5554`, 1600×720, cùng phút 21:47. Chín vùng `pane:*` trùng giới hạn trong cây accessibility. Đổi Sáng → Tối bằng Cài đặt, PID không đổi (`21902`).
- Luma trung bình từ các pixel PNG (Pillow RGB→L, thang 0–255): **231,09 → 36,68**. Đây là chỉ số ảnh emulator, không phải độ sáng tấm nền hoặc số đo từ DVR trên xe.
- Cài đè bản chưa có `night_mode`: tệp DataStore cũ vẫn giống từng byte; AUTO lên giao diện tối theo giờ emulator. Cài đè lần nữa khi đang lưu `NIGHT`: DataStore vẫn giống từng byte và Home tối sau khi khởi động.
- Kiểm tra bằng bộ chọn tài liệu Android: xuất NIGHT → đổi DAY → nhập lại → `NIGHT`; log `Launcher configuration imported: 12 settings`. Nhập `{}` → `AUTO`; log `Launcher configuration imported: 1 settings`.

## Tương phản WCAG

Bảng từ `ContrastTest.launcherContrastTable`, dùng trực tiếp màu `Theme.kt` và phép tính WCAG trong `Contrast.kt`. Màu nền NIGHT là `#16181B` để chữ `#E8EAED` đạt 14,76:1, dưới 15:1. Trắng ngà/xám cho thông tin, vàng cho cảnh báo, đỏ cho nguy hiểm; hình xe, icon app và ảnh/biển báo giữ màu gốc.

| Mode | Pair | Foreground | Background | WCAG | Minimum |
| --- | --- | --- | --- | ---: | ---: |
| DAY | Primary / home | #000000 | #EDF1F7 | 18.53:1 | 7.0:1 |
| DAY | Primary / app card | #000000 | #FFFFFF | 21.00:1 | 7.0:1 |
| DAY | Primary / panel | #000000 | #D9E1EC | 15.93:1 | 7.0:1 |
| DAY | Secondary / home | #4A5568 | #EDF1F7 | 6.64:1 | 4.5:1 |
| DAY | Secondary / panel | #4A5568 | #D9E1EC | 5.71:1 | 4.5:1 |
| DAY | Action label / selected fill | #FFFFFF | #2A6D9C | 5.58:1 | 4.5:1 |
| DAY | Warning border / home | #B45309 | #EDF1F7 | 4.43:1 | 3.0:1 |
| DAY | Warning border / banner | #B45309 | #D9E1EC | 3.81:1 | 3.0:1 |
| DAY | Danger border / home | #C81E2B | #EDF1F7 | 5.04:1 | 3.0:1 |
| DAY | Danger border / banner | #C81E2B | #D9E1EC | 4.33:1 | 3.0:1 |
| NIGHT | Primary / home | #E8EAED | #16181B | 14.76:1 | 7.0:1 |
| NIGHT | Primary / app card | #E8EAED | #16181B | 14.76:1 | 7.0:1 |
| NIGHT | Primary / panel | #E8EAED | #24272B | 12.44:1 | 7.0:1 |
| NIGHT | Secondary / home | #A9AFB8 | #16181B | 8.06:1 | 4.5:1 |
| NIGHT | Secondary / panel | #A9AFB8 | #24272B | 6.79:1 | 4.5:1 |
| NIGHT | Action label / selected fill | #E8EAED | #42464B | 7.89:1 | 4.5:1 |
| NIGHT | Warning border / home | #F2C94C | #16181B | 11.21:1 | 3.0:1 |
| NIGHT | Warning border / banner | #F2C94C | #24272B | 9.45:1 | 3.0:1 |
| NIGHT | Danger border / home | #FF7478 | #16181B | 6.79:1 | 3.0:1 |
| NIGHT | Danger border / banner | #FF7478 | #24272B | 5.73:1 | 3.0:1 |

## Build

`./gradlew testDebugUnitTest lintDebug assembleRelease`: **BUILD SUCCESSFUL**, 314 unit test (313 app + 1 AutoCan Sim), không lỗi/bỏ qua. `NightModeTest` kiểm bốn biên giờ, hai giá trị ghi đè, round-trip, tệp thiếu khóa và dữ liệu không hợp lệ.

- APK arm64: `app/build/outputs/apk/release/za002-launcher-v0.1-arm64-v8a-release-d1d7e7d.apk`
- SHA-256: `bbec63ea6ebc2f9f4da442328c18c083b94704acd9f58cef7165697926e986e6`

## Kiểm tra trên xe

1. Kiểm tra độ chói/mức đọc được của LCD thật dưới nắng và trong đêm, với độ sáng màn hình đang dùng khi lái xe; emulator không đo được độ chói vật lý.
2. Kiểm tra firmware có tự đổi màu thanh trạng thái/điều hướng đang ẩn hay không, kể cả lúc vuốt hiện tạm. Chế độ đêm chỉ điều khiển giao diện launcher, không yêu cầu Android đổi chủ đề hệ thống.
