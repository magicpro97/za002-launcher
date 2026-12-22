# Vòng 22: callback CAN/GPS → Flow có test (Phần A). Phần B (tách 6 file) dời sang vòng 23

Nhánh `reverse-cam-r`, cha `6589899` (vòng 21, v219). Một commit, chưa push. Không đụng nhánh `adas-near`.

## Tách vòng

Ngưỡng 150 dòng main. Phần A đứng riêng được và tốn **+60 / −59 dòng code main** (không tính `import`, KDoc, comment, dòng trống; numstat thô +84 / −68 ở 8 file). Phần B phải chuyển hàng trăm dòng logic thuần ra khỏi 6 file (ước lượng ở cuối), nên A + B chắc chắn quá 150. Theo đề: commit A ở vòng 22, gửi `question` cho vòng 23.

## Phần A: CAN

Trước vòng này, `LiveCanBus` có 4 trường `@Volatile var` do luồng USB CAN gán thẳng, nơi khác đọc thẳng. Đây là các chỗ "set field" mà đề nói tới. `gear`/`reversing` đã chạy trên `MutableStateFlow<ReverseInputs>` (có `reverseChanges`), `driving`/`laneDriving` đã là `StateFlow`, nên giữ nguyên.

| Trường | Trước | Sau |
|---|---|---|
| `speedKmh` | `@Volatile var Int?` | `StateFlow<Int?>` |
| `leftSignal` / `rightSignal` | `@Volatile var Boolean` | `StateFlow<Boolean>` |
| `parkedFrameAtMs` | `@Volatile var Long` (`private set`) | `StateFlow<Long>` |

- Ghi: `updateMotion(speedKmh, leftSignal, rightSignal)` (mới) và `updateParkedFrame` (đã có). `clear()` reset cả 4 như cũ.
- `Vf3UsbCan.emitDecoded`: tốc độ và xi-nhan giờ ghi trong một lệnh `updateMotion` ở chỗ trước đây gán `speedKmh`. Trước đó xi-nhan được ghi sau đoạn cập nhật `gear`. Đoạn `gear` không đọc tốc độ hay xi-nhan, còn bên đọc (`ScreenCaptureService`) đọc từng giá trị riêng ở luồng khác, nên thứ tự mới không đổi gì.
- `CarSignals.stop()`: `updateMotion(null, false, false)` + `gear = null` (trước là 4 lệnh gán).
- Chỗ đọc thêm `.value`: `ScreenCaptureService` 4, `DetectGate.isParkedForTurnCamera` 1, `DiagnosticState` 1.
- Giá trị và ngữ nghĩa không đổi: vẫn đọc giá trị mới nhất, không có cache mới. `StateFlow` gộp giá trị trùng liên tiếp, nhưng mọi bên đọc hiện tại chỉ dùng `.value`.

## Phần A: GPS

Cả hai nguồn location vốn đã là `callbackFlow` (`Context.gpsSpeed()` và `AddressProvider.addressFixes()`), nhưng chưa có test vì `LocationManager`/`Location` là Android. Đã gom phần khung callback → Flow vào một hàm thuần coroutines để test được trên JVM:

- `data/ListenerFlow.kt` (mới, 26 dòng): `listenerFlow(register: (sink) -> unregister?)`. Đây là `callbackFlow`; `awaitClose(unregister)` gỡ listener khi collector bị hủy hoặc lỗi. Nếu `register` trả `null` hoặc ném `SecurityException`/`IllegalArgumentException` thì flow kết thúc rỗng, không crash. Logic giống hệt hai bản `try/close/return@callbackFlow` cũ.
- `gpsSpeed()` và `addressFixes()` dùng hàm này. Mỗi hàm chỉ còn phần Android: dựng `LocationListenerCompat`, gọi `requestLocationUpdates`, trả lambda `removeUpdates`.
- `domain.displaySpeed(mps, mph, correctionPercent)` (mới, thuần): công thức m/s → km/h → mph → % hiệu chỉnh → ≥ 0, chép nguyên từ listener cũ. `Context.speedFrom` (vốn không ai gọi, chưa xoá) giờ gọi hàm này thay vì giữ bản sao thứ ba.
- `gpsSpeed` có thêm `@SuppressLint("MissingPermission")`. Lint không thấy `SecurityException` được bắt trong `listenerFlow` nên báo lỗi; project đã dùng cách suppress này ở `TpmsRepository`/`VehicleAlertMonitor`.
- Một khác biệt nhỏ: `getSystemService` và 2 lần đọc Settings (đơn vị, hiệu chỉnh) giờ chạy khi gọi `gpsSpeed()`, không còn chạy khi bắt đầu collect. `HomeViewModel` gọi `runtimeFactory.gpsSpeedFlow().collect` liền nhau, mỗi lần quyền thay đổi lại gọi mới, nên thực tế không khác.

Không thêm interface. Không thêm dependency (dùng `kotlinx-coroutines-test` đã có sẵn trong `testImplementation`).

## Test mới (4)

| Test | Kiểm |
|---|---|
| `Vf3UsbCanTest.liveCanBusMotionFlowsKeepLatestAndStopWithTheCollector` | collector nhận `null, 10, 25` (giá trị trùng bị gộp); `.value` và collector đến sau đều thấy 25; xi-nhan đúng; `clear()` phát `null` và reset xi-nhan; sau `cancel()` collector không nhận thêm gì |
| `data.ListenerFlowTest.fixesReachTheCollectorAndCancelUnregistersOnce` | `FakeGps` (sink giả, m/s) phát 10 → 36 km/h, 0 → 0; hủy collector thì unregister đúng 1 lần, không còn listener; `displaySpeed` mph + 10 % = 24, hiệu chỉnh −200 % ra 0 |
| `…refusedOrMissingProviderCompletesEmptyInsteadOfCrashing` | `register` ném `SecurityException`, ném `IllegalArgumentException`, hoặc trả `null`: flow rỗng, không ném |
| `…failingCollectorStillUnregisters` | collector ném lỗi: lỗi về đúng chỗ gọi, listener vẫn được gỡ |

Test cũ sửa theo API mới, giữ nguyên assert: `HiltSingletonsTest` (đọc `.value`, `bus.updateMotion(...)`), `TurnSignalCameraControllerTest` (`parkedFrameAtMs.value`).

## Rò rỉ / cache

- CAN: 4 trường giờ là `StateFlow` thuộc instance `@Singleton`. `clear()` (gọi từ `Vf3UsbCan.stop`/detach/stale và `CarSignals.stop`) reset như trước. Collector chỉ có trong test; trong app vẫn đọc `.value`, không tạo coroutine mới nên không có gì để rò.
- GPS: listener luôn được gỡ khi collector hủy hoặc lỗi (có test). Đường cũ cũng đã làm vậy; giờ được khoá bằng test.
- Không thêm cache nào. Không gỡ cache nào.

## Số dòng

| File (main) | trước | sau | code +/− |
|---|---:|---:|---:|
| `Vf3UsbCan.kt` (`LiveCanBus`, `emitDecoded`) | 959 | 969 | +21 / −13 |
| `CarSignals.kt` (`stop`, `speedFrom`, `gpsSpeed`) | 669 | 649 | +9 / −33 |
| `data/Address.kt` (`addressFixes`) | 844 | 838 | +3 / −7 |
| `data/ListenerFlow.kt` | — | 26 | +15 / 0 |
| `domain/Location.kt` (`displaySpeed`) | 25 | 36 | +6 / 0 |
| `detect/ScreenCaptureService.kt` | 2129 | 2129 | +4 / −4 |
| `detect/DetectGate.kt` | 314 | 314 | +1 / −1 |
| `DiagnosticSsh.kt` | 174 | 174 | +1 / −1 |
| **Tổng main** | | | **+60 / −59** |

Thêm `@SuppressLint` (+1 dòng, +1 `import`) sau khi đếm; tổng code là +61 / −59.

## Độ ổn định Compose, trước / sau

`./gradlew :app:compileReleaseKotlin --rerun`. "Trước" lấy số vòng 21 (cây mã nguồn `6589899` y hệt `54aa329`, chỉ khác file báo cáo). "Sau" là commit code `2e8fe1b`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 142 / 105 / 22 | **143 / 104 / 22** |
| class `LiveCanBus` | unstable (`@Volatile var`) | **stable** (chỉ còn `val` flow) |

## Kết quả gate

Chạy đúng thứ tự, cả bốn exit 0: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, `gradlew :app:compileDebugAndroidTestKotlin --quiet`.

Lần chạy lint đầu thất bại (1 lỗi `MissingPermission` ở `gpsSpeed`, xem trên). Sau khi suppress, chạy lại cả bốn bước từ đầu và đều xanh.

| Chỉ số | v219 | v220 |
|---|---:|---:|
| Test app / autocan-sim | 521 / 1 | 525 / 1 |
| Suite / tổng test | 79 / 522 | **80 / 526** |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint: app 74 Warning + 4 Hint, autocan-sim 4 Warning. `ThermalAdasPolicyTest` xanh ngay lần đầu. Chưa chạy instrumentation/emulator/xe.

`aapt dump badging`: versionCode 220 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 692 byte. SHA-256 tệp local = bản tải lại từ Drive (`rclone hashsum SHA256 --download`):

`C29A72D8DCECA2507174514759FFA87A5DF6D3DF6CAD748518B9F3D2DF63F43D`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-2e8fe1b.apk`, build từ commit code `2e8fe1b`. Commit sau đó được amend để thêm báo cáo này nên hash cuối khác; cây mã nguồn giữ nguyên, versionCode vẫn 220.

Link Drive: https://drive.google.com/open?id=1PbQBRFY5a8CKQWRfyRx0Znmxb5uh3W50 (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Phần B: dự kiến cho vòng 23 (chưa làm)

Cả 6 file đều có đúng 1 `import androidx.compose`. Không file nào có `@Composable`. Chỗ trộn tầng thật:

| File | Compose ở đâu | Logic thuần lẫn với I/O (ước lượng phải chuyển) |
|---|---|---|
| `DiagnosticSsh` | `status = mutableStateOf` trong lớp SSH I/O | đổi sang `StateFlow`, UI `ActivityCenterSheet` dùng `collectAsState` (~5 dòng) |
| `Vf3UsbCan` | `@Immutable UsbCanStatus` | `Vf3CanFrame`, `parseVf3CanFrame`, `Vf3FrameAssembler`, `Vf3Plausibility`, `ReverseCanLogBudget`, `ReverseInputs`, `LiveCanBus` (~400 dòng) tách khỏi reader USB |
| `CarSignals` | `@Immutable ClimateState` | `ClimateState`/encode/decode, `resolveCanSpeed`, `gearText` (~80); helper `Context.read*` (~40) |
| `QuickLaunchApps` | `@Immutable QuickAppsConfig` | gần như cả file thuần (176), có phụ thuộc `data.DefaultAppGridRepository` |
| `ModelImport` | `@Immutable ImportedModel` | cả file thuần (91) |
| `MediaSession` | `@Immutable NowPlaying` | `SessionInfo`/`pickSession`/`NowPlaying` (~30) tách khỏi `MediaListener`/`MediaWatcher` |

Ước lượng: chuyển khoảng 700–800 dòng (diff thô gấp đôi vì vừa thêm vừa xoá), cộng 40–80 dòng sửa import/chỗ gọi. Nếu chuyển model vào `domain/` thì phải bỏ `@Immutable` (`DomainImportsTest` cấm `androidx`), tức phải khai 5 class đó trong `compose-stability.conf` để không tụt stability. Đề cần quyết trước khi làm. Có thể phải tách tiếp: vòng 23 làm `DiagnosticSsh` + `ModelImport` + `QuickLaunchApps` + `MediaSession`, vòng 24 làm `Vf3UsbCan` + `CarSignals`.
