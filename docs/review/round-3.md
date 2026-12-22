# Vòng 3 · item 59 · v200

Cha `1a7223d` (v199). Hilt giữ một `AppLog` trong `SingletonComponent`. Constructor `@Inject` dùng `@ApplicationContext`, cùng thư mục logs, luồng applog-io và LogMirror như trước. Giữ constructor nhận File cho test. Không đổi định dạng, tên tệp hay nội dung probe.

`VehicleRuntimeFactory` truyền log vào AddressProvider. MainActivity truyền log vào OemSteeringReceiver và CameraOverlayHost. Za002App nhận field injection. HomeViewModel và TPMS đã nhận AppLog. Các thành phần còn lại, kể cả CrashLoggerInitializer trước Application.onCreate, dùng chung `di/AppEntryPoints.kt` qua `EntryPointAccessors.fromApplication`. Không cần ngoại lệ manifest hoặc provider.

## Đếm dòng khớp bằng git grep -F

| Chuỗi | main/java v199 | main/java v200 | test v199 | test v200 |
|---|---:|---:|---:|---:|
| `AppLog.shared(` | 23 | 0 | 0 | 0 |
| `companion object` | 32 | 32 | 2 | 2 |
| `@EntryPoint` | 0 | 1 | 0 | 0 |

Đếm trong `app/src`. Companion của AppLog chỉ giữ hai hằng số điều tiết ghi bản sao.

## Tệp đã đổi

20 tệp Kotlin (+70/−45) tính từ `app/src/main/java/com/magicpro97/za002launcher/`.

- Address.kt, AppLog.kt, BootHomeGuard.kt, BootRestoreReceiver.kt, BugSnapshot.kt, CanAccessibilityService.kt, DiagnosticSsh.kt, MainActivity.kt, OemSteeringReceiver.kt, ProbeReceiver.kt, ResourceManager.kt, Za002App.kt.
- detect/CameraOverlayHost.kt, detect/DetectTestActivity.kt, detect/ScreenCaptureService.kt, detect/gl/CameraGlTextureView.kt.
- di/AppEntryPoints.kt, di/AppModule.kt, startup/LauncherInitializers.kt, work/HousekeepingWorker.kt.
- Bằng chứng trong `docs/review/` gồm round-3.md, [round-3-199.png](round-3-199.png) và [round-3-200.png](round-3-200.png).

## Kiểm chứng

Trên AVD `za002_ref` x86_64, cài debug bằng adb và khởi động lạnh MainActivity thành công ở cả hai bản. Ảnh v199 chụp sau 6 giây. Lần đầu v200 sau 6 giây chưa thấy biển 89. Chạy lại và chụp sau 26 giây, logcat ghi `speed limit 89 from valhalla`. So RGB hai ảnh 1600×720 trong báo cáo, vùng giữa (x từ 560 tới 1039) trùng từng pixel, khác biệt nằm ở đồng hồ và tuổi dữ liệu thời tiết. Đã thấy dòng probe mới trong `files/logs/app-20261222.log`. Chưa kiểm camera trên xe.

`gradlew testDebugUnitTest lintDebug :app:assembleRelease` thành công. Đếm XML trong build/test-results/testDebugUnitTest và build/reports/lint-results-debug.xml của hai module. Cột trước lấy từ báo cáo có sẵn ở checkout v199.

| Chỉ số | v199 | v200 |
|---|---:|---:|
| Test app / autocan-sim | 502 / 1 | 502 / 1 |
| Tổng suite / test | 76 / 503 | 76 / 503 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |
| APK release arm64 (byte) | 10 956 692 | 10 956 692 |

`aapt dump badging` xác nhận versionCode 200, versionName 0.1, arm64-v8a. SHA-256 tệp local và bản tải lại từ thư mục Drive za002-launcher trùng nhau.

`166C043F4E0B1EBAD3477DF8B7580E9F0875EDD8391D3FD6090E842A7139982D`

Không còn chỗ gọi AppLog.shared trong phạm vi vòng này. Các singleton khác nằm ngoài phạm vi.
