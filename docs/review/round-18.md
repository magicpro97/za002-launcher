# Vòng 18: `CameraPreviewBridge` chuyển sang Hilt `@Singleton`

Nhánh `reverse-cam-r`, cha `72a3997` (vòng 17). Một commit, chưa push.

**Phạm vi đã thu hẹp theo quyết định của chủ.** Giao việc ban đầu gồm cả `DetectGate` lẫn `CameraPreviewBridge`. Đếm thật thì có 154 dòng `main` truy cập tĩnh (DetectGate 69, CameraPreviewBridge 85), cộng 53 dòng androidTest, vượt ngưỡng 150 dòng `main`. Đã gửi `question`, chủ chọn **B**: vòng 18 chỉ làm `CameraPreviewBridge`, còn `DetectGate` để vòng 19, cùng khuôn này.

Không đụng: `DetectGate`, `LiveCanBus`, 6 file trộn tầng ở gốc, `DomainImportsTest`, `blindspot`. Không thêm interface.

## `DetectGate` còn lại cho vòng 19

`internal object DetectGate` giữ nguyên: **69 dòng main + 21 dòng androidTest** còn truy cập tĩnh. Các file vòng này có sửa mà vẫn dùng `DetectGate` thì để y như cũ, không đổi nửa vời: `MainActivity`, `ScreenCaptureService`, `CameraOverlayHost`, `HomeViewModel`, `CarStatusPane`, `HomeScreen`, `MemoryLeakInstrumentationTest`, `CameraSignalScreenshotTest`, `StockReverseTest`, `CameraUnifiedSyncScreenshotTest`.

```sh
grep -rnE '\bDetectGate\.' app/src/main | grep -v ':import ' | wc -l         # 69
grep -rnE '\bDetectGate\.' app/src/androidTest | grep -v ':import ' | wc -l  # 21
grep -rn 'object DetectGate' app/src | wc -l                               # 1
```

## Trước / sau

"Chỗ gọi tĩnh" là số dòng có `CameraPreviewBridge.<member>`, không tính `import`, có tính KDoc/comment.

| Singleton | Trước | Sau | Chỗ gọi tĩnh đã sửa | Lấy instance ở đâu |
|---|---|---|---:|---|
| `detect.CameraPreviewBridge` | `internal object`: `verifiedReverseSteering`, các `@Volatile` (`arModeActive`, `requestedSideOverlay`, `turnCameraDvrLayout`, `fullScreen360Open/Angle`, `quadCalibrationPreviewOpen`, `cameraDemand`, `reconcileCamera`), `reverseDraw`, các StateFlow (`turnCameraTrial`, `surroundPreview`, `sideCamPreview`, `fullScreen360Preview`, `cameraSize`, `quadConfig`) | `@Singleton internal class CameraPreviewBridge @Inject constructor()`. Thân class không đổi dòng nào: mọi field, `@Volatile`, StateFlow, setter `cameraWidth/Height` đều giữ nguyên | main 85 (`MainActivity` 30, `ScreenCaptureService` 18, `CameraOverlayHost` 12, `HomeViewModel` 5, `LauncherSettingsDialog` 5, `CarStatusPane` 4, `TurnCameraCalibrationDialog` 3, `QuadCameraLayout` 3, `HomeScreen` 2, `DetectGate.kt` 1 (`SideCamPreviewFrame.bitmapFor`), `OemSteeringReceiver` 1, `DiagnosticSsh` 1), androidTest 32, unit test 6 | Xem dưới |

Class vẫn `internal`, giống lúc là `object`. Gom được trong module `app`: entry point `AppEntryPoints` cũng là `internal`, `HomeViewModel` có constructor `internal`. Field `@Inject` ở `MainActivity` là `internal lateinit var`, vì property public không được mang kiểu internal.

### Từng chỗ lấy instance

- **Tham số `@Inject` constructor** (class đã do Hilt dựng): `HomeViewModel`, `DiagnosticState`. Không test nào tự dựng 2 class này.
- **`@Inject internal lateinit var`**: `MainActivity`. Không có chỗ dùng nào trước `super.onCreate`.
- **Tham số constructor, truyền từ `MainActivity`**:
  - `CameraOverlayHost(cameraPreviewBridge = …)`.
  - `OemSteeringReceiver(context, appLog, session)`, với `session = cameraPreviewBridge.verifiedReverseSteering`. Receiver chỉ cần `ReverseSteeringSession`, trước đây cũng chỉ đọc đúng field đó.
- **Tham số hàm/class thường**:
  - `CameraHudSource(bridge, …)`, private trong `CameraOverlayHost.kt`.
  - `loadIviCameraMapOnce(appLog, bridge)` / `logIviCameraMapDiagnostics(appLog, bridge, …)`. Truyền bridge chứ không truyền `CameraMap`, nên `quadConfig` vẫn được đọc **sau** lần đọc file như cũ. Người gọi là `ScreenCaptureService`, `HomeViewModel`, và `QuadCameraLayoutTest`.
  - `SideCamPreviewFrame.bitmapFor(expected, turnCameraDvrLayout)`. Data class không giữ được instance, và `src/main` không có ai gọi hàm này, chỉ `TurnCameraGeometryTest` gọi. Test truyền thẳng layout, không còn phải ghi rồi khôi phục state toàn cục trong `try/finally`.
- **`appEntryPoints()`** (thêm accessor `cameraPreviewBridge()` vào `di/AppEntryPoints`):
  - `ScreenCaptureService`: `private val cameraPreviewBridge by lazy { appEntryPoints().cameraPreviewBridge() }`, cạnh `detectionBus`/`launcherWindow` của vòng 17. Detect thread, handler thread và UI đọc chung field này. `by lazy` mặc định synchronized.
  - `CameraHudLayout` (base View của `SideCamOverlayView`, `FullScreen360OverlayView`): `protected val cameraPreviewBridge = context.appEntryPoints().cameraPreviewBridge()`. Đặt ở base để field khởi tạo trước initializer của lớp con (`FullScreen360OverlayView.cameraMap`). Giữ nguyên chữ ký constructor View, nên `HomeScreen` (fallback `AndroidView`) và 2 androidTest không phải đổi. Giống `OverlayWindow.SceneView` vòng 17.
  - Composable (`AdasArViewport`, `SideCamComposeFallback`, `FullScreen360ComposeFallback`, `LauncherSettingsDialog` (khối feed mode), `QuadTileCalibrationEditor`, `QuadTileInsetEditor`, `TurnCameraCalibrationDialog`): `val cameraPreviewBridge = LocalContext.current.appEntryPoints().cameraPreviewBridge()` rồi `collectAsStateWithLifecycle()`/`DisposableEffect` như cũ. Không `remember { CameraPreviewBridge() }`, không thêm tham số composable.
  - androidTest: `context.appEntryPoints().cameraPreviewBridge()`. Đặt là biến cục bộ trong `CameraSignalScreenshotTest`, `QuadTileScreenshotTest`, `CameraUnifiedSyncScreenshotTest`; là field trong `MemoryLeakInstrumentationTest`; là `by lazy` trong `StockReverseTest`, theo kiểu `guard` sẵn có.

**Đúng 1 instance mỗi process.** `src/main` và `src/androidTest` không có `CameraPreviewBridge()` nào. Mọi đường đều lấy từ cùng `SingletonComponent`. Chỉ unit test JVM (`HiltSingletonsTest`, `QuadCameraLayoutTest`) tự dựng instance riêng. Không chỗ nào đổi ngữ nghĩa state.

## Không còn đường gọi tĩnh

```sh
grep -rn 'object CameraPreviewBridge' app/src | wc -l                        # 0
grep -rn 'CameraPreviewBridge\.' app/src | wc -l                             # 0  (cả KDoc, comment, unit test)
grep -rn 'CameraPreviewBridge()' app/src/main app/src/androidTest | wc -l    # 0
```

2 KDoc trong `QuadCameraLayout.kt` từng trỏ `[CameraPreviewBridge.quadConfig]`, nay ghi "the `quadConfig` of [bridge]" (link tới tham số). 1 comment trong `CameraUnifiedSyncScreenshotTest` đổi thành "the CameraPreviewBridge singleton".

## Test

Thêm vào `HiltSingletonsTest` (không tạo bộ mới), 5 → 6 test:

- `formerObjectsAreHiltSingletons`: thêm `CameraPreviewBridge`. Kiểm `@Singleton`, không có `INSTANCE`, không có `shared$delegate`.
- `cameraPreviewBridgeKeepsRequestsAndTrialOnTheInstance` (mới): giá trị mặc định (`requestedSideOverlay = NONE`, `fullScreen360Open = false`, trial null); set/get `requestedSideOverlay`, `fullScreen360Open`; `setTurnCameraTrial` cập nhật `turnCameraTrial.value` (cùng identity) và set null được; instance khác không thấy state.

Test hành vi `DetectGate.enabled` để vòng 19.

`QuadCameraLayoutTest.iviCameraMapDiagnostics…` giữ nguyên assert, chỉ dùng instance riêng thay vì object toàn cục. `TurnCameraGeometryTest` (androidTest) giữ nguyên 5 assert `bitmapFor`, truyền layout bằng tham số.

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun` (reports vẫn bật). "Trước" là `72a3997`, "sau" là commit code `3248f1b`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` (toàn app) | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 148 / 100 / 21 | 147 / 101 / 21 |
| class `detect.CameraPreviewBridge` | stable (`object`) | unstable (class có `@Volatile var`) |

`app-composables.txt` diff rỗng. Trong `app-composables.csv` chỉ cột `calls` tăng 1 ở 6 composable: `AdasArViewport`, `SideCamComposeFallback`, `FullScreen360ComposeFallback`, `QuadTileCalibrationEditor`, `QuadTileInsetEditor`, `TurnCameraCalibrationDialog`, do đọc `LocalContext.current` như vòng 17. Trong `app-classes.txt`, ngoài dòng class trên chỉ thêm field `cameraPreviewBridge` (hoặc `…$delegate`) của `MainActivity`, `ScreenCaptureService`, `HomeViewModel`, `DiagnosticState`, `CameraOverlayHost`, `CameraHudLayout`. Không cái nào là composable.

Không thêm vào `compose-stability.conf`. Class này thật sự mutable, và không composable nào nhận nó làm tham số. Composable chỉ nhận `State<…>` qua `collectAsStateWithLifecycle()`, như trước.

## Kết quả

Chạy đúng thứ tự `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, cả ba exit 0. Số đếm lấy từ XML của app và autocan-sim.

| Chỉ số | v215 | v216 |
|---|---:|---:|
| Test app / autocan-sim | 517 / 1 | 518 / 1 |
| Suite / tổng test | 79 / 518 | 79 / 519 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint: app 74 Warning + 4 Hint, autocan-sim 4 Warning, bằng vòng 17. `ThermalAdasPolicyTest` xanh ngay lần đầu. `:app:compileDebugAndroidTestKotlin` xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator/xe.** Không composable nào đổi chữ ký. Hành vi bridge giữ nguyên, chỉ đổi cách lấy instance.

`aapt dump badging`: versionCode 216 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 688 byte. SHA-256 của tệp local và của bản tải lại từ Drive (`rclone hashsum SHA256 --download`) trùng nhau:

`C66BAA125136FD8F7F608DDFA73D615F001407CA0002AF8C78D10779261D2857`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-3248f1b.apk`. APK build từ commit code `3248f1b`. Sau đó commit được amend để thêm báo cáo này, nên hash commit cuối khác. Cây mã nguồn y hệt, chỉ thêm `docs/review/round-18.md`. versionCode vẫn 216.

Link Drive: https://drive.google.com/open?id=1jT1iZRmcWnm0APoimlbroS2QBC6Ngskz (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Ghi chú

- `@Preview` dựng cây có composable đọc `appEntryPoints()` có thể không render trong IDE, giống vòng 16/17. Không ảnh hưởng gate hay APK.
- Không có file lỗi hoặc bị hủy.
