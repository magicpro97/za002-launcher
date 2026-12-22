# Vòng 19: `DetectGate` chuyển sang Hilt `@Singleton`

Nhánh `reverse-cam-r`, cha `6c93c0b` (vòng 18, v216). Một commit, chưa push. Phần còn lại của vòng 18, cùng khuôn vòng 15–18.

Không đụng: `LiveCanBus` (kể cả hàm top-level `isParkedForTurnCamera()` trong `DetectGate.kt`), `CameraPreviewBridge` (đã là class từ vòng 18), 6 file trộn tầng ở gốc, `DomainImportsTest`, `blindspot`. Không thêm interface.

## Trước / sau

"Chỗ gọi tĩnh" là số dòng có `DetectGate.<member>`, không tính `import`. Đếm lại ở `6c93c0b`: main 69, androidTest 21, unit test 0. Khớp số vòng 18.

| Singleton | Trước | Sau | Chỗ gọi tĩnh đã sửa | Lấy instance ở đâu |
|---|---|---|---:|---|
| `detect.DetectGate` | `internal object`: `consent: Intent?`, `enabled` (mirror `adasEnabled`), `launcherHoldingCamera0` (đều `@Volatile`), `thermalTier`, các StateFlow (`liveFlow`, `sourceFlow`, `previewActiveFlow`, `cameraErrorReasonFlow`) và setter `live`/`source`/`previewActive`/`cameraErrorReason`, `setAnalysisLive`, `reportCameraError` | `@Singleton internal class DetectGate @Inject constructor()`. Chỉ đổi dòng khai báo. Thân class giữ nguyên từng field, `@Volatile`, StateFlow và setter | main 69 (`ScreenCaptureService` 47, `MainActivity` 8, `HomeViewModel` 4, `CarStatusPane` 4, `DetectTestActivity` 3, `HomeScreen` 1, `CameraOverlayHost` 1, `BootHomeGuard` 1), androidTest 21 (`StockReverseTest` 7, `MemoryLeakInstrumentationTest` 6, `CameraUnifiedSyncScreenshotTest` 3, `CameraSignalScreenshotTest` 3, `QuadTileScreenshotTest` 2) | Xem dưới |

Class vẫn `internal` như lúc là `object`. Mọi chỗ dùng đều nằm trong module `app`. `AppEntryPoints` cũng `internal`, `HomeViewModel` có constructor `internal`, field `@Inject` của `MainActivity` là `internal lateinit var`.

### Từng chỗ lấy instance

- **Tham số `@Inject` constructor** (class do Hilt dựng): `HomeViewModel` (4 chỗ, gồm `enabled = prefs.adasEnabled`, `liveFlow`, `thermalTier`), `BootHomeGuard` (`launcherHoldingCamera0` trong `cameraAvailabilityCallback`). Không test nào tự dựng 2 class này. `DetectGate` không có dependency, nên không có vòng phụ thuộc.
- **`@Inject internal lateinit var`**: `MainActivity`. Chỗ dùng sớm nhất là callback `registerForActivityResult` và `onResume`, đều sau `super.onCreate`.
- **Tham số constructor, truyền từ `MainActivity`**: `CameraOverlayHost(detectGate = …)`, cạnh `cameraPreviewBridge`.
- **`appEntryPoints()`** (thêm accessor `detectGate()` vào `di/AppEntryPoints`):
  - `ScreenCaptureService`: `private val detectGate by lazy { appEntryPoints().detectGate() }`, cạnh `cameraPreviewBridge`. Detect thread, handler thread và main đọc chung. `by lazy` mặc định synchronized.
  - `DetectTestActivity` (không phải `@AndroidEntryPoint`): `by lazy`, cạnh `detectionBus` sẵn có.
  - Composable (`AdasArViewport`, `AdasStatusPillLive` trong `CarStatusPane`; `FullScreen360ComposeFallback` trong `HomeScreen`): `val detectGate = LocalContext.current.appEntryPoints().detectGate()` rồi `collectAsStateWithLifecycle()` như cũ. Không thêm tham số composable, không `remember { DetectGate() }`.
  - androidTest: biến cục bộ trong `CameraSignalScreenshotTest`, `QuadTileScreenshotTest`, `CameraUnifiedSyncScreenshotTest`; field trong `MemoryLeakInstrumentationTest` (giữ nguyên lưu/khôi phục `live`/`source` trong `finally`); `by lazy` trong `StockReverseTest`. Đặt ngay cạnh `cameraPreviewBridge` của vòng 18.

**Đúng 1 instance mỗi process.** `src/main` và `src/androidTest` không có `DetectGate()` nào. Mọi đường đều lấy từ cùng `SingletonComponent`. Chỉ `HiltSingletonsTest` (unit JVM) tự dựng 2 instance riêng để kiểm state theo instance. Không chỗ nào đổi ngữ nghĩa state.

## Không còn đường gọi tĩnh

```sh
grep -rn 'object DetectGate' app/src | wc -l                                   # 0
grep -rnE '\bDetectGate\.' app/src | grep -v ':import ' | wc -l                # 0  (main, androidTest, test)
grep -rn 'DetectGate()' app/src/main app/src/androidTest | wc -l               # 0
```

Dòng khai báo còn lại: `detect/DetectGate.kt:242 internal class DetectGate @Inject constructor() {`. Import `detect.DetectGate` trong `CarStatusPane` bị bỏ vì hết dùng.

## Test

Thêm vào `HiltSingletonsTest` (không tạo bộ mới), 6 → 7 test:

- `formerObjectsAreHiltSingletons`: thêm `DetectGate`. Kiểm `@Singleton`, không có `INSTANCE`, không có `shared$delegate`.
- `detectGateKeepsFlagsAndSourceStateOnTheInstance` (mới): mặc định `enabled = false`, `launcherHoldingCamera0 = false`, `sourceFlow = NONE`; set/get `enabled` (mirror `adasEnabled`) và `launcherHoldingCamera0`; `live`/`source`/`previewActive` đẩy vào StateFlow; `reportCameraError` đặt `CAMERA_ERROR` + lý do và tắt `previewActive`; `live = false` reset `source` về `NONE` và xoá lý do lỗi; instance khác không thấy state. Không dùng `Intent`.

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun` (reports vẫn bật). "Trước" là `6c93c0b`, "sau" là commit code `b64f060`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` (toàn app) | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 147 / 101 / 21 | 146 / 102 / 21 |
| class `detect.DetectGate` | stable (`object`) | unstable (class có `@Volatile var`) |

`app-composables.txt` diff rỗng. Trong `app-composables.csv` chỉ cột `calls` tăng 1 ở 3 composable: `AdasArViewport` (7 → 8), `AdasStatusPillLive` (5 → 6), `FullScreen360ComposeFallback` (6 → 7), do đọc `LocalContext.current` như vòng 17/18. Trong `app-classes.txt`, ngoài dòng class trên chỉ thêm field `detectGate` (hoặc `detectGate$delegate`) của `BootHomeGuard`, `MainActivity`, `CameraOverlayHost`, `DetectTestActivity`, `ScreenCaptureService`, `HomeViewModel`. Không cái nào là composable.

Không thêm vào `compose-stability.conf`. Class thật sự mutable, và không composable nào nhận nó làm tham số. Composable chỉ nhận `State<…>` qua `collectAsStateWithLifecycle()`, như trước.

## Kết quả

Chạy đúng thứ tự `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, cả ba exit 0. Số đếm lấy từ XML của app và autocan-sim.

| Chỉ số | v216 | v217 |
|---|---:|---:|
| Test app / autocan-sim | 518 / 1 | 519 / 1 |
| Suite / tổng test | 79 / 519 | 79 / 520 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint: app 74 Warning + 4 Hint, autocan-sim 4 Warning, bằng vòng 18. `ThermalAdasPolicyTest` xanh ngay lần đầu. `:app:compileDebugAndroidTestKotlin` xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator/xe.** Không composable nào đổi chữ ký. Hành vi gate giữ nguyên, chỉ đổi cách lấy instance.

`aapt dump badging`: versionCode 217 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 692 byte. SHA-256 của tệp local và của bản tải lại từ Drive (`rclone hashsum SHA256 --download`) trùng nhau:

`A45A151F9B544A2B995712E77273868EDC12B55529589EB61067389D4C7431BF`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-b64f060.apk`. APK build từ commit code `b64f060`. Sau đó commit được amend để thêm báo cáo này, nên hash commit cuối khác. Cây mã nguồn y hệt, chỉ thêm `docs/review/round-19.md`. versionCode vẫn 217.

Link Drive: https://drive.google.com/open?id=1E1mxchGYZsNzVCN0wW1UBpIaFdpilDeI (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Ghi chú

- `@Preview` dựng cây có composable đọc `appEntryPoints()` có thể không render trong IDE, giống vòng 16–18. Không ảnh hưởng gate hay APK.
- Không có file lỗi hoặc bị hủy.
