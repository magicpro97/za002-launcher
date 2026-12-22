# Item 62 · Vòng 1 · Lọc và lưu vạch thân xe

Nhánh `item62` từ `b96f510`, sau merge kế hoạch `7f03135` (cha trực tiếp, mã app của v229). Vòng này không có giao diện. Bốn camera mặc định tắt. Dịch vụ đọc cả khi khởi động lại. Chỉ QUAD_2X2 truyền vạch theo tên camera.

| Tệp main | Thêm | Xóa |
|---|---:|---:|
| data/CarPrefsRepository.kt | 22 | 1 |
| detect/BodyLine.kt | 50 | 0 |
| detect/DetectGate.kt | 3 | 1 |
| detect/FrameDetector.kt | 14 | 2 |
| detect/ScreenCaptureService.kt | 5 | 0 |
| domain/adas/Warning.kt | 1 | 1 |
| ui/HomeViewModel.kt | 6 | 0 |
| Tổng | 101 | 5 |

Mỗi cột lấy mẫu giữa cột trên ảnh dựng thẳng, giữ ngang ngoài hai điểm biên. Loại từ 50% trước khi dùng nearRows để bỏ mảnh far và trước NMS. Ô thứ năm của drop đếm BODY, không trừ hai lần khỏi số giữ sau NMS. Không sửa tracker, near-field, map, cắt mép hay nhường Camera2.

## Kiểm

- JVM chọn lọc exit 0, 7 BodyLineTest và 17 WarningFilterTest. Kiểm hình học, 49%/50%, tắt, thống kê, codec, cách ly từng camera, xóa và khôi phục JSON cả bốn.
- Replay là **ước lượng Python/LiteRT**, không chạy FrameDetector Android. Dùng replay46.py với 0.90 và dedup, SSD từ cây này. Mỗi lần suy luận cấp cùng các ứng viên cho hai lượt xử lý. Lượt bật loại ở rows và near_rows trước khi bỏ mảnh far và NMS. Lượt tắt so byte JSONL từng clip với latch-run-03. Lần đầu sai nhãn clip ngày 14 vì ghi thêm tiền tố tên tệp d14_, đã sửa đối số nhãn và chạy lại. Không sửa dữ liệu chuẩn.
- 6/6 JSONL trùng từng byte, 4.412 khung. Vạch mẫu bỏ 0/5.246 box đã giữ (day 2.518, night 232, 07-50-30 338, 11-06-48 165, 17-08-05 584, 17-48-57 1.409). OpenCV có cảnh báo giải mã macroblock H.264, đầu ra vẫn khớp. Clip cũ không tái hiện báo nhầm thân xe, chỉ kiểm được không mất box đã giữ. Chưa thử xe.
- Theo thứ tự, exit 0 từng lệnh `./gradlew lintDebug --quiet`, `./gradlew testDebugUnitTest --rerun-tasks --quiet`, `./gradlew assembleRelease --quiet`, `./gradlew :app:compileDebugAndroidTestKotlin --quiet`. Chỉ biên dịch instrumentation.
- JUnit XML từ 80 suite / 535 test lên 81 / 542 (app 541, autocan-sim 1), lỗi, thất bại và bỏ qua đều 0. DomainImportsTest 4/4. Lint SARIF trước và sau 0 lỗi / 78 cảnh báo / 4 gợi ý, các UseKtx ở FrameDetector và ScreenCaptureService nằm ngoài phần sửa.

| Compose release --rerun | Cha | Vòng 1 |
|---|---:|---:|
| restartable / skippable | 95 / 95 | 95 / 95 |
| stable / unstable params | 436 / 2 | 436 / 2 |
| stable / unstable / runtime classes | 143 / 105 / 23 | 143 / 105 / 24 |

Composables không đổi. BodyLine là runtime do List. APK kiểm trên snapshot mã 9a62083 trước khi thêm báo cáo, versionCode 232, arm64-v8a, ký v2 hợp lệ, SHA-256 `9c0e56ea24a7c86e884409c41d2ecc82d75008b73291a28bdf19cf9e34cbf89b`. Ba khóa API bản đồ trống do repo gốc không có local.properties chứa khóa. Không phát hành vòng này.
