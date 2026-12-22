# Vòng 5 · item 59 · v202

Cha `12973e8` (v201). Chỉ chuyển ba object sang class Hilt `@Singleton`. Giữ nguyên BootHomeGuardController, điều kiện cài một lần, timer, kiểm tra khi lùi và chặn khôi phục pane sau crash. BootHomeGuard và ResourceManager nhận AppLog và CoroutineScope dùng SupervisorJob với @IoDispatcher. Monitor giữ startOnce và chu kỳ 3 giây, lấy mẫu mỗi 30 giây. Vòng lặp dừng khi job bị hủy.

DiagnosticSsh nhận AppLog và DiagnosticState qua constructor. SshDiagnostics đọc state khi có yêu cầu. Giữ nguyên xác thực hermes với HERMES, ba root logs/download/pictures và các lệnh ls, cat, tail, screenshot, state, snapshot. Không thêm dependency hoặc interface.

## Kiểm kê theo tiêu chí vòng 4

| Chỉ số trong app/src/main/java | v201 | v202 |
|---|---:|---:|
| Dòng companion object | 32 | 32 |
| Object/companion có trạng thái chạy | 17 | 14 |
| Giữ Context, Handler hoặc callback ở release | 7 | 4 |
| Tính cả hook kiểm thử ScreenCaptureService | 8 | 5 |
| @EntryPoint | 1 | 1 |

| Tệp | Dòng v201 | Dòng v202 | Trạng thái |
|---|---:|---:|---|
| BootHomeGuard.kt | 41 | 41 | Hilt |
| ResourceManager.kt | 47 | 49 | Hilt |
| DiagnosticSsh.kt | 23 | 50 | Hilt |
| Za002App.kt | 94 | 97 | trimCallbacks |
| DetectGate.kt | 137 | 137 | CameraPreviewBridge |
| Stock360Handover.kt | 4 | 4 | onIdle |
| CameraGlEngine.kt | 783 | 783 | shared |

## Diff Kotlin

| Tệp | Thêm | Xóa |
|---|---:|---:|
| androidTest/BootHomeGuardTest.kt | 7 | 5 |
| androidTest/detect/StockReverseTest.kt | 5 | 4 |
| main/BootHomeGuard.kt | 9 | 7 |
| main/BootRestoreReceiver.kt | 4 | 4 |
| main/DiagnosticSsh.kt | 37 | 27 |
| main/MainActivity.kt | 20 | 17 |
| main/ResourceManager.kt | 10 | 6 |
| main/Za002App.kt | 8 | 5 |
| main/detect/ScreenCaptureService.kt | 4 | 3 |
| main/di/AppEntryPoints.kt | 6 | 0 |
| main/di/AppModule.kt | 8 | 0 |
| main/ui/ActivityCenterSheet.kt | 5 | 4 |
| main/ui/HomeViewModel.kt | 4 | 3 |
| test/ResourceManagerTest.kt | 20 | 0 |
| test/SshDiagnosticsTest.kt | 14 | 0 |

## Kiểm chứng

`gradlew testDebugUnitTest lintDebug :app:assembleRelease` thành công. Đếm từ build/test-results/testDebugUnitTest/*.xml và build/reports/lint-results-debug.xml của hai module. Số v201 theo round-4.md.

| Chỉ số | v201 | v202 |
|---|---:|---:|
| Test app / autocan-sim | 504 / 1 | 506 / 1 |
| Suite / tổng test | 77 / 505 | 77 / 507 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |
| APK release (byte) | 10 956 692 | 10 956 688 |

BootHomeGuardControllerTest 9, ResourceManagerTest 5, SshDiagnosticsTest 3. Test mới cho bốn luồng cùng gọi startOnce và snapshot đọc lại số R sau khi state trả P. Test onlyVirtualRootsAndExplicitCapture gọi đủ sáu lệnh qua execute với lambda giả và thư mục tạm. Đã biên dịch compileDebugAndroidTestKotlin, chưa chạy instrumentation, SSH thật hay kiểm trên xe.

SshControl chỉ đổi nơi lấy instance. Không đổi bố cục, chữ hoặc thao tác. Chụp Home sau khi cài debug x86_64 và khởi động lạnh trên za002_ref, 1600×720. So RGB thấy thay đổi đồng hồ, tuổi dữ liệu thời tiết và vùng biển 89 (x 560–607, y 302–349). Ảnh v202 thiếu biển dù logcat đã ghi `speed limit 89 from valhalla` trong các lần chạy. Khởi động lại và gửi lại cùng tọa độ GPS vẫn thấy khác biệt, chưa xác định nguyên nhân. Không sửa logic tốc độ trong vòng này.

![Home v201](round-5-before.png)
![Home v202](round-5-after.png)

`aapt dump badging` xác nhận versionCode 202, versionName 0.1, arm64-v8a. Bản release dùng khóa debug theo cấu hình dự án. SHA-256 local và bản tải lại từ Drive za002-launcher cùng là

`F450F4FFBB96D3ACA0F22A61C80B1EC390CAA4FA92475B72FE8EE187A647D480`
