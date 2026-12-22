# Vòng 17: `DetectionBus` và `LauncherWindow` chuyển sang Hilt `@Singleton`

Nhánh `reverse-cam-r`, cha `28f96f6` (vòng 16). Một commit, chưa push. Vòng này bỏ 2 `object` tĩnh còn lại trong `detect/ScreenCaptureService.kt`. Không đụng `DetectGate`, `CameraPreviewBridge`, `LiveCanBus`, 6 file trộn tầng ở gốc, `DomainImportsTest`, `blindspot`. Không thêm interface.

## Trước / sau

"Chỗ gọi tĩnh" là số lần dùng `DetectionBus.<member>` / `LauncherWindow.<member>` trong code, không tính `import`. Riêng KDoc có 4 chỗ (`[DetectionBus.frames]` ×3, `[LauncherWindow.foreground]` ×1) và 1 comment trong `MainActivity`, cũng sửa để grep ra 0.

| Singleton | Trước | Sau | Chỗ gọi tĩnh đã sửa | Lấy instance ở đâu |
|---|---|---|---:|---|
| `detect.DetectionBus` | `object`, giữ `_frames`, `_laneDeparture`, `generation`, hàm `@Synchronized` | `@Singleton class DetectionBus @Inject constructor()`. Thân class không đổi một dòng (`publish`/`publishLane`/`beginSession`/`ownsSession` vẫn `@Synchronized`, `latest` vẫn đọc/ghi `_frames`) | main 32 (`ScreenCaptureService` 16, `CarStatusPane` 7, `CameraOverlayHost` 2, `DetectTestActivity` 2, `HomeScreen` 2, `OverlayWindow` 1, `LauncherSettingsDialog` 1, `Za002App` 1), androidTest 20 | Xem dưới |
| `detect.LauncherWindow` | `object`, `@Volatile visible/appPane/panePackage`, `foreground: StateFlow` | `@Singleton class LauncherWindow @Inject constructor()`. Thân không đổi (`setForeground` vẫn ghi cả `visible` lẫn `_foreground`) | main 47 (`MainActivity` 29, `BootHomeGuard` 5, `OverlayWindow` 5, `DiagnosticSsh` 2, `ScreenCaptureService` 2, `Za002App` 2, `DrivingBubble` 1, `HomeViewModel` 1) | Xem dưới |

Cả hai vẫn `public` như lúc là `object` (không có modifier). Các member `internal` của `DetectionBus` giữ `internal`. Không phải đổi visibility nào.

### Từng chỗ lấy instance

- **`@Inject` constructor** (class đã do Hilt dựng): `BootHomeGuard` (`launcherWindow`), `DiagnosticState` (`launcherWindow`), `HomeViewModel` (`launcherWindow`). Không test nào tự dựng 3 class này.
- **`@Inject lateinit var`** (đã `@AndroidEntryPoint`/`@HiltAndroidApp`): `MainActivity` (`launcherWindow`, `detectionBus`), `Za002App` (`launcherWindow`, `detectionBus`). Không có chỗ dùng nào trước `super.onCreate`.
- **Tham số constructor**, truyền từ field `@Inject` của `MainActivity`: `CameraOverlayHost(detectionBus = …)`, `DrivingBubbleHost(launcherWindow = …)`. Hai host này chỉ được dựng ở `MainActivity`, như cách `appLog` đang được truyền.
- **`appEntryPoints()`** (thêm accessor `detectionBus()`, `launcherWindow()` vào `di/AppEntryPoints`):
  - `ScreenCaptureService`: `private val detectionBus by lazy { appEntryPoints().detectionBus() }`, `launcherWindow` tương tự. Giữ nhất quán với vòng 16 (không `@AndroidEntryPoint`, lý do `ScreenCaptureTeardownTest` như `round-16.md`). Detect thread, handler thread và UI đều đọc chung field này; `by lazy` mặc định synchronized.
  - `DetectTestActivity` (không phải `@AndroidEntryPoint`): `by lazy { appEntryPoints().detectionBus() }`.
  - `OverlayWindow.add/remove` (object helper nhận `context`): `context.appEntryPoints().launcherWindow()`. `OverlayWindow.SceneView` (custom View): 2 field `context.appEntryPoints()…` dựng một lần trong View.
  - Composable (`CarCenteredQuadViewport`, `AdasArLiveOverlay`, `DetectMapCanvas`, `AdasStatusPillLive`, `SideCamComposeFallback`, `FullScreen360ComposeFallback`, `AdasDiagnosticStatusLine`, `DetectScreen`): `val detectionBus = LocalContext.current.appEntryPoints().detectionBus()` rồi `collectAsStateWithLifecycle()` như cũ. Đúng kiểu `CameraGlTextureView` vòng 16. Không `remember { DetectionBus() }`, không thêm tham số composable.
  - androidTest: `context.appEntryPoints().detectionBus()` (5 file).

**Đúng 1 instance mỗi process.** `src/main` và `src/androidTest` không có `DetectionBus()` hay `LauncherWindow()` nào. Mọi đường đều lấy từ cùng `SingletonComponent`. Chỉ `HiltSingletonsTest` (JVM) tự dựng instance riêng để test logic. Không chỗ nào đổi ngữ nghĩa state.

## Không còn đường gọi tĩnh

```sh
grep -rn 'object DetectionBus' app/src | wc -l      # 0
grep -rn 'object LauncherWindow' app/src | wc -l    # 0
grep -rn 'DetectionBus\.' app/src | wc -l           # 0  (cả KDoc)
grep -rn 'LauncherWindow\.' app/src | wc -l         # 0  (cả KDoc)
grep -rn 'LauncherWindow\.visible' app/src | wc -l  # 0
grep -rn 'DetectionBus()' app/src/main app/src/androidTest | wc -l    # 0
grep -rn 'LauncherWindow()' app/src/main app/src/androidTest | wc -l  # 0
```

## Test

Thêm vào `HiltSingletonsTest` (không tạo bộ mới), 3 → 5 test:

- `formerObjectsAreHiltSingletons`: thêm `DetectionBus`, `LauncherWindow`. Kiểm `@Singleton`, không có `INSTANCE`, không có `shared$delegate`.
- `detectionBusDropsStaleSessionsAndClearsOnBegin` (mới): `beginSession()` 2 lần → generation tăng 1, `ownsSession` đúng/sai; session cũ `publish`/`publishLane` bị bỏ; session mới publish được (`frames.value`, `latest`, `laneDeparture.value`); `beginSession()` reset cả frame lẫn lane; instance khác không thấy state.
- `launcherWindowForegroundUpdatesFlagAndFlow` (mới): `appPane`/`panePackage` mặc định null; `setForeground(false/true)` đổi cả `visible` lẫn `foreground.value`; instance khác vẫn `visible = false`.

`DetectionOwnershipTest` (androidTest) giữ nguyên logic, chỉ lấy bus qua `appEntryPoints()`.

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun` (reports vẫn bật). "Trước" là `28f96f6`, "sau" là commit code `11c7b60`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` (toàn app) | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 150 / 98 / 21 | 148 / 100 / 21 |
| class `detect.DetectionBus` | stable (`object`) | unstable (class có `var generation`) |
| class `detect.LauncherWindow` | stable (`object`) | unstable (class có `@Volatile var`) |

`app-composables.txt` diff rỗng. Trong `app-composables.csv` chỉ cột `calls` của 8 composable kể trên tăng 1, do đọc `LocalContext.current` (giống `CameraGlTextureView` vòng 16). Trong `app-classes.txt`, ngoài 2 dòng trên chỉ thêm field `launcherWindow`/`detectionBus` (hoặc `…$delegate`) của `MainActivity`, `Za002App`, `ScreenCaptureService`, `DetectTestActivity`, `BootHomeGuard`, `DiagnosticState`, `HomeViewModel`, `CameraOverlayHost`, `DrivingBubbleHost`, `OverlayWindow.SceneView`. Không cái nào là composable.

Không thêm vào `compose-stability.conf`: 2 class thật sự mutable, và không composable nào nhận chúng làm tham số. Composable chỉ nhận `State<Frame?>`/`State<LaneDeparture?>` qua `collectAsStateWithLifecycle()`, như trước.

## Kết quả

Chạy đúng thứ tự `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, cả ba exit 0. Số đếm từ XML của app và autocan-sim.

| Chỉ số | v214 | v215 |
|---|---:|---:|
| Test app / autocan-sim | 515 / 1 | 517 / 1 |
| Suite / tổng test | 79 / 516 | 79 / 518 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint app 74 Warning + 4 Hint, autocan-sim 4 Warning, bằng vòng 16. `ThermalAdasPolicyTest` xanh ngay lần đầu (4/4). `:app:compileDebugAndroidTestKotlin` xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator/xe.** Không composable nào đổi chữ ký. Hành vi bus/cửa sổ giữ nguyên, chỉ đổi cách lấy instance.

`aapt dump badging`: versionCode 215 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 692 byte. SHA-256 tệp local và bản tải lại từ Drive (`rclone hashsum SHA256 --download`) trùng nhau:

`AB7B7670BC851CDDA5F90B8D7037110C3F3868CF9A303A7CEEF0AD59E97A3EF8`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-11c7b60.apk`. APK build từ commit code `11c7b60` (build lại sau khi commit, để tên và versionCode khớp). Sau đó commit được amend để thêm báo cáo này, nên hash cuối khác. Cây mã nguồn y hệt, chỉ thêm `docs/review/round-17.md`. versionCode vẫn 215.

Link Drive: https://drive.google.com/open?id=1IcBP9ezGBbLgD_qTmbB5YYBhJF-fde3H (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Ghi chú

- `@Preview ScreenPreview` (`HomeScreen.kt`) dựng cây có composable đọc `appEntryPoints()`. Trong preview của IDE, `LocalContext` không phải app Hilt nên có thể không render được. Vòng 16 (`CameraGlTextureView`) cũng vậy. Không ảnh hưởng gate hay APK.
- Không có file lỗi hoặc bị hủy.
