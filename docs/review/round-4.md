# Vòng 4 · item 59 · v201

Cha `39bc0f9` (v200). Chuyển riêng AirScan sang Hilt @Singleton với @Inject constructor nhận @ApplicationContext và AppLog. ProbeReceiver lấy cùng instance cho hai lệnh qua AppEntryPoints. Mỗi phiên vẫn tạo Handler trên main, đăng ký receiver và bind AIDL. stop gỡ tick, receiver, callback và binding, ghi tổng kết rồi xóa bộ đếm và ngắt ghi log của phiên. Application context thuộc vòng đời Hilt. Không đổi UI hay thành phần hiển thị nên không chụp emulator. Chưa kiểm AIDL trên xe.

## Kiểm kê app/src/main/java

| Chỉ số | v200 | v201 |
|---|---:|---:|
| Dòng khớp git grep -F 'companion object' | 32 | 32 |
| Object/companion có trạng thái chạy | 18 | 17 |
| Trong đó giữ Context, Handler hoặc callback ở release (*) | 8 | 7 |
| Nếu tính thêm hook kiểm thử của ScreenCaptureService | 9 | 8 |
| @EntryPoint | 1 | 1 |

Đếm mỗi object có tên hoặc companion một lần, kể cả khi giữ gián tiếp qua job, closure hoặc shared instance. Không tính StateFlow đơn thuần là listener. Không tính class do DI quản lý, biến cấp tệp, dữ liệu cấu hình cố định hoặc object ẩn danh nằm trong instance. Dấu * chỉ nhóm có tham chiếu sống ở release. Dòng theo v200, trừ khi ghi rõ. P1 ưu tiên vòng đời và giải phóng tài nguyên, P2 trạng thái chia sẻ, P3 tiện ích hoặc kiểm thử.

| Tệp và dòng | State | Bên dùng chính | Mức và hướng xử lý |
|---|---|---|---|
| AirScan.kt:87 → 91 * | Context, Handler, log, receiver, AIDL, số lượt | ProbeReceiver | P1 đã inject |
| BootHomeGuard.kt:41 * | Context, main Handler, scope, receiver, camera callback | Za002App, BootRestoreReceiver, MainActivity, HomeViewModel | P1 vòng 5 inject, test cài một lần và khi lùi |
| ResourceManager.kt:47 * | Job giữ app và Handler, weak Activity, nhiệt | Za002App, MainActivity, ScreenCaptureService | P1 inject monitor và kiểm tra startOnce |
| DiagnosticSsh.kt:23 * | executor, server giữ ctx qua callback, pending, status | Za002App, BootRestoreReceiver, MainActivity | P1 inject, kiểm tra tắt và bật lại |
| Za002App.kt:94 * | danh sách trimCallbacks | Address, NotificationCenter, BootHomeGuard | P2 inject registry, kiểm tra gỡ callback |
| DetectGate.kt:137 CameraPreviewBridge * | reconcileCamera trỏ service, preview, cấu hình | ScreenCaptureService, MainActivity, CameraOverlayHost | P1 tách sau khi test hủy service |
| Stock360Handover.kt:4 * | token, owners, onIdle | MainActivity, ScreenCaptureService | P1 inject cùng luồng bàn giao camera |
| CameraGlEngine.kt:783 * | shared giữ HandlerThread và Handler dòng 207–225, EGL | CameraGlTextureView, ScreenCaptureService | P1 hoãn tới vòng GL, test giải phóng |
| ScreenCaptureService.kt:216 | hook trước inference và hai bộ đếm test | StockReverseTest, service | P3 giữ hook debug |
| ScreenToolsService.kt:573 | activeRecordingUri | service, HousekeepingWorker | P2 chuyển vào repository khi có test dọn tệp đang ghi |
| CanAccessibilityService.kt:16 CanAccessibilityBridge | climate, battery flows | service, CarSignals | P2 inject khi tách nguồn tín hiệu |
| Vf3UsbCan.kt:86 LiveCanBus | tốc độ, số, xi nhan, lùi, frame | Vf3UsbCan, CarSignals, TripLog, BootHomeGuard | P2 inject theo nhóm nguồn và người đọc |
| Http.kt:56 | cacheDir, HttpClient | LauncherInitializers, WeatherRepository, Address, CarProbe | P2 inject client sau khi kiểm thứ tự startup |
| TpmsRepository.kt:178 TpmsDebugOverride | state giả | TpmsRepository | P3 giữ cho debug |
| DetectGate.kt:237 | consent Intent, trạng thái camera, nhiệt, lỗi | HomeViewModel, MainActivity, ScreenCaptureService | P2 tách cùng CameraPreviewBridge |
| ScreenCaptureService.kt:113 LauncherWindow | foreground, pane, visible | MainActivity, BootHomeGuard, service | P2 inject khi tách cửa sổ |
| ScreenCaptureService.kt:174 DetectionBus | frame, lane, generation | service, OverlayWindow, HomeScreen | P2 inject khi tách pipeline |
| OverlayRenderer.kt:16 | ThreadLocal DrawScratch | OverlayWindow, CarStatusPane | P3 giữ bộ đệm vẽ |

## Đối chiếu phạm vi

| Tệp và dòng | State và nơi dùng | Quyết định |
|---|---|---|
| CarProbe.kt:591, CarSignals.kt:140, MediaSession.kt:147 MediaWatcher, Address.kt:440 AddressProvider | Context, thread/Handler và callback theo từng instance, cache địa chỉ. VehicleRuntimeFactory tạo cho HomeViewModel (AppModule.kt:113–121) | P2 giữ factory, tránh kéo dài vòng đời |
| NotificationCenter.kt:385,528 và ScreenToolsState.kt:162 | cache, cancelHandler, state và toast cho MediaListener, HomeViewModel và service | P2 đã có DI AppModule.kt:83–92, companion chỉ là khóa |
| FullscreenHomeOverlay.kt:60, OemSteeringReceiver.kt:54 | cửa sổ và receiver thuộc MainActivity | P2 giữ theo Activity, companion dòng 16 và 97 của OemSteeringReceiver.kt không giữ receiver |
| AppLog.kt:62,181, BugSnapshot.kt:13, TripLog.kt:223 | AppLog đã inject, BugSnapshot dùng định dạng cố định, TripLog.start tạo state trong scope của HomeViewModel | P3 giữ nguyên |
| QuadCameraLayout.kt:657 | AtomicBoolean cấp tệp của loadIviCameraMapOnce | P3 xem lại khi tách cấu hình camera |

Các companion còn lại giữ hằng, khóa, dữ liệu cấu hình, hàm tạo hoặc Parcelable.Creator. Giữ nguyên.

## Diff và kiểm chứng

| Tệp | Thêm | Xóa |
|---|---:|---:|
| AirScan.kt | 37 | 24 |
| ProbeReceiver.kt | 5 | 3 |
| di/AppEntryPoints.kt | 6 | 2 |
| test/AirScanRoundsTest.kt | 30 | 0 |
| docs/review/round-4.md | 72 | 0 |

`gradlew testDebugUnitTest lintDebug :app:assembleRelease` thành công. Số v200 từ round-3.md. Đếm v201 từ build/test-results/testDebugUnitTest/*.xml và build/reports/lint-results-debug.xml của cả hai module. Hai test mới kiểm tra số vòng cuối khi ghi tổng kết và reset với giới hạn tối thiểu một vòng.

| Chỉ số | v200 | v201 |
|---|---:|---:|
| Test app / autocan-sim | 502 / 1 | 504 / 1 |
| Suite / test | 76 / 503 | 77 / 505 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |
| APK release (byte) | 10 956 692 | 10 956 692 |

`aapt dump badging` xác nhận versionCode 201, versionName 0.1, arm64-v8a. Bản release dùng khóa debug theo cấu hình dự án. SHA-256 local và bản tải lại từ Drive za002-launcher cùng là

`D5C18F3C0F3061ED711DDB45BA9076EDAF86EF51DD2BB2D2B7258933F9C7AAEE`
