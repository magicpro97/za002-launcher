# Vòng 20: `LiveCanBus` chuyển sang Hilt `@Singleton`

Nhánh `reverse-cam-r`, cha `d915b56` (vòng 19, v217). Một commit, chưa push. Singleton tĩnh cuối, cùng khuôn vòng 15–19.

Không đụng: 6 file trộn tầng ở gốc (chỉ sửa dòng truy cập tĩnh), callback CAN/GPS → Flow, `DomainImportsTest`, `blindspot`, nhánh `adas-near`. Không thêm interface.

## Phạm vi trong `Vf3UsbCan.kt`

| Kiểu trong file | Trước | Sau |
|---|---|---|
| `LiveCanBus` | `internal object`, không phụ thuộc | `@Singleton internal class LiveCanBus @Inject constructor()`. Chỉ đổi dòng khai báo (+ import `javax.inject`). Thân giữ nguyên: `@Volatile` (`parkedFrameAtMs`, `speedKmh`, `leftSignal`, `rightSignal`), StateFlow `laneDriving`/`driving`, `reverseInputs` + `reverseChanges`, `clear()` |
| `Vf3UsbCan` | đã là class (dựng trong `CarSignals`) | `class Vf3UsbCan internal constructor(context, liveCanBus, probe)`. 12 dòng `LiveCanBus.` → `liveCanBus.`. Thread, receiver USB, backoff không đổi |
| `Vf3FrameAssembler`, `Vf3Plausibility`, `ReverseCanLogBudget` | class thuần | không đổi |
| `ReverseInputs`, `Vf3CanFrame`, `UsbCanStatus` | data class | không đổi |

File không còn `object` nào. `LiveCanBus` không cần `Context` hay `UsbManager` (USB nằm ở `Vf3UsbCan`), nên constructor rỗng.

**Visibility.** `LiveCanBus` vẫn `internal` (lộ `LaneDrivingSnapshot`/`DrivingSample` đều `internal`). Vì vậy các constructor public nhận nó phải hạ xuống `internal constructor`: `Vf3UsbCan`, `CarSignals`, `AddressProvider`. Class vẫn public. Trong `AppModule` (object public), 2 hàm `provideTpmsRepository` và `provideVehicleRuntimeFactory` thành `internal fun`. Hilt/KSP sinh code bình thường (compile + assemble xanh).

## Trước / sau

"Chỗ gọi tĩnh" là số dòng có `LiveCanBus.<member>`, không tính `import` và KDoc. Đếm thật ở `d915b56`: **main 81** (dưới ngưỡng 150), androidTest 23, unit test 20, cộng 8 lời gọi hàm top-level `isParkedForTurnCamera()` (main 7, androidTest 1) vốn đọc `LiveCanBus` bên trong. Số ~142 của vòng 18 là đếm cả `import`/KDoc/unit test; số thật là 124 dòng tĩnh.

| File (main) | Dòng tĩnh | Lấy instance |
|---|---:|---|
| `MainActivity` | 20 (+3 `isParkedForTurnCamera`) | `@Inject internal lateinit var liveCanBus` (dùng sớm nhất trong `onCreate` sau `super`) |
| `ScreenCaptureService` | 14 | `private val liveCanBus by lazy { appEntryPoints().liveCanBus() }` cạnh `detectGate` |
| `Vf3UsbCan` | 12 | tham số constructor |
| `CameraOverlayHost` (`FullScreen360OverlayView`) | 7 | field `context.appEntryPoints().liveCanBus()` trong View, theo tiền lệ `CameraHudLayout.cameraPreviewBridge` cùng file. Không đổi chữ ký View (4 chỗ dựng giữ nguyên) |
| `CarSignals` | 6 | tham số constructor (factory `AppModule` truyền) |
| `DiagnosticSsh` (`DiagnosticState`) | 4 | `@Inject` constructor |
| `BootHomeGuard` | 3 | `@Inject` constructor |
| `Za002App` | 3 | `@Inject internal lateinit var` (dùng sau `super.onCreate()`) |
| `HomeViewModel` | 3 (+2) | `@Inject` constructor; truyền tiếp cho `VehicleAlertMonitor` |
| `OemSteeringReceiver` | 2 | tham số constructor, `MainActivity` truyền |
| `TpmsRepository` | 1 | constructor phụ (dùng bởi `AppModule`) nhận `liveCanBus`, truyền `gearProvider = { liveCanBus.gear }` |
| `TripLog` | 1 | `@Inject constructor(liveCanBus)` |
| `VehicleAlertMonitor` | 1 | tham số constructor |
| `Address` (`AddressProvider`) | 1 | tham số constructor (factory) |
| `DetectGate.kt` `isParkedForTurnCamera()` | 1 | đổi thành extension `LiveCanBus.isParkedForTurnCamera()`; caller gọi `liveCanBus.isParkedForTurnCamera()` |
| `DrivingBubble` (`DrivingBubbleHost`) | 1 | tham số constructor, `MainActivity` truyền |
| `OverlayWindow` (`SceneView`) | 1 | field `context.appEntryPoints().liveCanBus()` cạnh `detectionBus` sẵn có (`OverlayWindow` là `object` ngoài phạm vi) |
| **Tổng main** | **81 (+7)** | |

`appEntryPoints()`: thêm accessor `liveCanBus()` vào `di/AppEntryPoints`. Dùng ở `ScreenCaptureService`, `FullScreen360OverlayView`, `OverlayWindow.SceneView`, composable `TurnCameraCalibrationDialog` (`LocalContext.current.appEntryPoints().liveCanBus()`, không thêm tham số composable), và androidTest: biến cục bộ trong `CameraSignalScreenshotTest`, `CameraUnifiedSyncScreenshotTest`; field trong `MemoryLeakInstrumentationTest` (cũng truyền vào `Vf3UsbCan(context, liveCanBus)`); `by lazy` trong `StockReverseTest`. Đặt cạnh `detectGate` của vòng 19.

**Đúng 1 instance mỗi process.** `src/main` và `src/androidTest` không có `LiveCanBus()`. Mọi đường lấy từ cùng `SingletonComponent`. Chỉ unit test JVM tự dựng instance riêng (4 chỗ: `HiltSingletonsTest` 2, `Vf3UsbCanTest` 1, `TurnSignalCameraControllerTest` 1).

**Một thay đổi ngữ nghĩa nhỏ chỉ ở test:** constructor chính `DefaultTpmsRepository` có mặc định `gearProvider = { LiveCanBus.gear }`, giờ là `{ null }`. Đường production duy nhất (constructor phụ) truyền `{ liveCanBus.gear }` nên hành vi app không đổi. Test TPMS không truyền `gearProvider` trước đây đọc object tĩnh (luôn null trong JVM test), nay đọc null, như cũ.

## Không còn đường gọi tĩnh

```sh
grep -rn 'object LiveCanBus' app/src | wc -l                                             # 0
grep -rnE '\bLiveCanBus\.' app/src | grep -v ':import ' | grep -v 'fun LiveCanBus\.' | wc -l   # 0  (main, androidTest, test)
grep -rn 'LiveCanBus()' app/src/main app/src/androidTest | wc -l                         # 0
```

Dòng duy nhất bị lọc là khai báo extension `detect/DetectGate.kt:134 internal fun LiveCanBus.isParkedForTurnCamera()`. Khai báo class: `Vf3UsbCan.kt:97 internal class LiveCanBus @Inject constructor() {`. 2 KDoc `[LiveCanBus.reversing]`/`[LiveCanBus.reverseChanges]` viết lại thành tham chiếu không tĩnh. Import `LiveCanBus` bị bỏ ở `CameraOverlayHost`, `OverlayWindow`, `ScreenCaptureService` và 4 androidTest vì hết dùng.

## Test

- `HiltSingletonsTest` 7 → 8 test: `formerObjectsAreHiltSingletons` thêm `LiveCanBus` (`@Singleton`, không `INSTANCE`, không `shared$delegate`). Mới: `liveCanBusKeepsReverseAndDrivingStateOnTheInstance` — mirror Settings "R" tự nó bật reverse; USB gear thắng mirror; MCU reverse độc lập; `reverseChanges.first()` theo đúng trạng thái; `updateParkedFrame` chỉ giữ mốc khi P + 0 km/h; `updateDriving` bỏ gear chưa xác nhận; `updateLaneDriving`; instance khác không thấy state; `clear()` reset driving/lane/gear/speed/xi-nhan/mốc đỗ nhưng giữ mirror (như cũ). Không USB, không mock.
- `Vf3UsbCanTest`, `TurnSignalCameraControllerTest`: dùng `val liveCanBus = LiveCanBus()` thay object, giữ nguyên assert.

## Độ ổn định Compose, trước / sau

`./gradlew :app:compileReleaseKotlin --rerun`. "Trước" là `d915b56`, "sau" là commit code `47363ee`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` (toàn app) | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 146 / 102 / 21 | 144 / 103 / 22 |
| class `LiveCanBus` | stable (`object`) | unstable (class có `@Volatile var`) |
| class `activitycenter.TripLog` | stable | runtime (giữ field `liveCanBus`) |

`app-composables.txt` diff rỗng. `app-composables.csv` chỉ cột `calls` của `TurnCameraCalibrationDialog` 12 → 13 (đọc `LocalContext.current`). Không composable nào nhận `LiveCanBus` hay `TripLog` làm tham số, nên không thêm vào `compose-stability.conf`.

## Kết quả

Chạy đúng thứ tự, cả bốn exit 0: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, `gradlew :app:compileDebugAndroidTestKotlin --quiet`.

| Chỉ số | v217 | v218 |
|---|---:|---:|
| Test app / autocan-sim | 519 / 1 | 520 / 1 |
| Suite / tổng test | 79 / 520 | 79 / 521 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint: app 74 Warning + 4 Hint, autocan-sim 4 Warning. `ThermalAdasPolicyTest` xanh ngay lần đầu. Chưa chạy instrumentation/emulator/xe.

`aapt dump badging`: versionCode 218 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 688 byte. SHA-256 tệp local = bản tải lại từ Drive (`rclone hashsum SHA256 --download`):

`6F26A9E4CBF23593FE0E9B83C773ED0DBB73CB7B8E79F209FA3996E8A6740E27`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-47363ee.apk`, build từ commit code `47363ee`. Sau đó commit được amend để thêm báo cáo này nên hash commit cuối khác; cây mã nguồn y hệt, chỉ thêm `docs/review/round-20.md`. versionCode vẫn 218.

Link Drive: https://drive.google.com/open?id=1oQVEChzQjGAa2_6OFzF2sdPzbzA0tOX3 (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Còn thiếu / ghi chú

- UI/USB-CAN thật chưa chạy trên emulator/xe. Hành vi giữ nguyên, chỉ đổi cách lấy instance.
- `@Preview` dựng `TurnCameraCalibrationDialog` có thể không render trong IDE vì đọc `appEntryPoints()`, giống vòng 16–19.
- `clear()` không reset `mirroredGear`/`mcuReverse` — hành vi có từ trước, test mới chỉ ghim lại, không sửa.
- Callback CAN/GPS → Flow và tách 6 file trộn tầng để vòng sau.
