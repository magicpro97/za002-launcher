# Item 62 · Vòng 2 · Màn kẻ vạch

Nhánh `item62`, cha `14dd7b1`. Nút Vạch thân xe cạnh Cắt mép cam trong chế độ 2×2. Mở ở Sau, hiện mẫu khi chưa lưu. Lưu bật riêng camera đang chọn, Tắt xóa khóa, chuyển camera bỏ bản kéo chưa lưu. Cảnh báo kẻ cao có thể bỏ sót vật thật sát xe.

| Tệp main | Thêm | Xóa |
|---|---:|---:|
| MainActivity.kt | 10 | 2 |
| ui/BodyLineEditor.kt | 121 | 0 |
| ui/HomeUiState.kt | 3 | 0 |
| ui/LauncherSettingsDialog.kt | 8 | 0 |
| res/values/strings.xml | 6 | 0 |
| Tổng | 148 | 2 |

Dùng CameraGlTextureView với SETTINGS_QUAD, SINGLE, useRearBiasForSingle=false. Tỷ lệ từ kích thước nguồn, ROI và góc xoay thực, để GL không cắt mép. Đọc config qua bridge đang có. MainActivity yêu cầu preview khi mở editor kể cả lúc ADAS tắt, dùng callback quyền camera không bật ADAS. Không thay đổi yield, mapping, insets, giao diện Home hoặc bộ lọc vòng 1.

## Gate

Trên cùng mã nguồn, chạy theo thứ tự. Lần 1 dừng ở JVM, ThermalAdasPolicyTest.monitorFallsBackToSysfsWhenHalUnavailableAndLogsUnavailableOnce dòng 103 chờ REDUCED nhưng còn SUSPENDED. Test dùng delay thực, từng lỗi ở vòng 23. Không sửa test hoặc mã nhiệt. Chạy lại từ đầu.

| Lệnh | Exit lần 1 | Exit lần 2 |
|---|---:|---:|
| ./gradlew lintDebug --quiet | 0 | 0 |
| ./gradlew testDebugUnitTest --rerun-tasks --quiet | 1 | 0 |
| ./gradlew assembleRelease --quiet | — | 0 |
| ./gradlew :app:compileDebugAndroidTestKotlin --quiet | — | 0 |

JUnit XML trước và sau 81 suite / 542 test (541 app, 1 autocan-sim), lần cuối 0 thất bại / 0 lỗi / 0 bỏ qua, DomainImportsTest 4/4. Lint SARIF trước và sau 0 lỗi / 78 cảnh báo / 4 gợi ý, cùng mã cảnh báo theo tệp. Chỉ biên dịch instrumentation.

| Compose release --rerun | Cha | Vòng 2 |
|---|---:|---:|
| restartable / skippable | 95 / 95 | 96 / 96 |
| stable / unstable params | 436 / 2 | 438 / 2 |
| stable / unstable / runtime classes | 143 / 105 / 24 | 143 / 105 / 24 |

Thêm BodyLineEditor, cả actions và onClose stable. Replay xem vòng 1, kết quả ước lượng Python, không kiểm được hết báo nhầm thân xe.

## Emulator za002_ref

API 36, 1600×720, 160 dpi. Cài lần lượt hai debug x86_64 bằng adb install -r, fakeSignals=true, fakeSpeed=0 để vào cài đặt khi đỗ. SDK ở F: thiếu system image nên dùng emulator từ SDK trong LocalAppData. Lần mở sau cập nhật am start -W báo timeout, sau đó Home hiện và thao tác bình thường, lần khởi động lạnh kế tiếp trả ok.

Home uiautomator trước và sau đều 227 node. So toàn bộ thuộc tính có đúng một khác biệt ở text thời gian [1068,182][1314,204] từ trống thành “vừa xong”. Chuẩn hóa riêng nhãn này thì chênh lệch 0 node. Hai XML tại F:/Code/item62-check/home-before.xml và F:/Code/item62-check/home-after.xml.

- F:/Code/item62-check/settings.png
- F:/Code/item62-check/front.png
- F:/Code/item62-check/rear.png
- F:/Code/item62-check/left.png
- F:/Code/item62-check/right.png

Ảnh là nguồn camera giả lập. Kéo chấm giữa Sau theo đường chéo, chỉ y đổi từ 93 sang 75. Lưu ghi đúng adas_body_line_REAR = 42:72:88:75:90:78:45, khởi động lại còn bật, Tắt trở về mẫu và không còn khóa vạch. Chưa kiểm bốn vạch qua khởi động lại trên xe, tọa độ so với log kept/reject, vật thật sát xe hoặc việc giảm báo nhầm.

## APK

Bản gate trên snapshot 8ad9b0c trước khi thêm báo cáo, versionCode 233, arm64-v8a, chữ ký v2 hợp lệ, SHA-256 `1e1c7eac8b4f1376299794c74447be11ebdf1774bd101f00ab181c1c6ae1eb5c`. Gradle dùng SHA Git trong tên tệp. Ba khóa API bản đồ trống vì không có khóa trong repo gốc. Không xác nhận được khóa bản v229.
