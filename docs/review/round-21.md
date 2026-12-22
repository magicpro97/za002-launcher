# Vòng 21: `BugSnapshot`, `TpmsDebugOverride`, `OverlayWindow` chuyển sang Hilt `@Singleton`

Nhánh `reverse-cam-r`, cha `cb7ebdb` (vòng 20, v218). Một commit, chưa push. Cùng khuôn vòng 15–20.

Không đụng: `LiveCanBus`, `DetectGate`, `CameraPreviewBridge` (đã Hilt), các `object` toán/migration thuần, 6 file trộn tầng (chỉ sửa dòng truy cập tĩnh), callback CAN/GPS → Flow, `DomainImportsTest`, `blindspot`, nhánh `adas-near`. Không thêm interface.

## Phạm vi: 3 đổi, 2 giữ `object` (coordinator duyệt trước khi code)

Đề bài gọi cả 5 là "object có state". Đọc code ở `cb7ebdb` thì chỉ 3 cái có state hoặc phụ thuộc Android. Hai cái còn lại là hằng + hàm thuần. Đã hỏi coordinator, coordinator chọn: đổi 3, giữ 2.

| Object | Trước | Sau | Lý do |
|---|---|---|---|
| `data.BugSnapshot` | `internal object`, `writeBundle` `@Synchronized` (khoá trên object) | `@Singleton internal class BugSnapshot @Inject constructor()`. Thân giữ nguyên, `@Synchronized` giờ khoá trên instance duy nhất | Khoá ghi bundle là state dùng chung giữa SSH và nút Activity Center |
| `activitycenter.TpmsDebugOverride` | `internal object`, `@Volatile var state: TpmsUiState?` | `@Singleton internal class TpmsDebugOverride @Inject constructor()`, thân giữ nguyên | State debug cho screenshot test |
| `detect.OverlayWindow` | `object`, `add`/`remove` + `class SceneView` lồng | `@Singleton class OverlayWindow @Inject constructor()`, thân giữ nguyên (vẫn nhận `Context` trong `add`/`remove`, `SceneView` vẫn lồng, không `inner`) | Bám `WindowManager`/`Context`; không state riêng nhưng là điểm add/remove overlay toàn app |
| `activitycenter.VehicleAlerts` | `internal object` | **giữ nguyên** | Chỉ có `const val DISK_BYTES`, kiểu lồng bất biến (`Id`, `Severity`, `Alert`, `Streak`, `Sample`, `Readings`) và hàm thuần `evaluate()`. State thật nằm ở `VehicleAlertMonitor` (đã là class, dựng trong `HomeViewModel`) |
| `detect.OverlayRenderer` | `object` | **giữ nguyên** | Chỉ có `const val` màu/alpha, `colorFor()`, `draw()` thuần trên `Canvas`, cache `ThreadLocal<DrawScratch>` theo luồng (không phải state app). Composable đọc qua hàm `DrawScope` private thuần |

**Vì sao không đổi 2 cái kia.** `const val` không được nằm trong class thường, phải vào `companion object`, nên `OverlayRenderer.LANE_HOLD`/`VehicleAlerts.DISK_BYTES` vẫn là truy cập tĩnh. Kiểu lồng vẫn gọi là `VehicleAlerts.Readings`. Muốn grep `X.` = 0 thì phải kéo const/kiểu ra top-level (đổi API nội bộ) và luồn instance vào 10 hàm `DrawScope` trong `CarStatusPane`, không mang lại gì vì không có state. Xếp 2 cái này vào nhóm toán thuần cùng `CameraGlMath`, `CameraGlShaders`, `ReverseGuidelineMath`…; **không đụng lại ở vòng sau**.

Số dòng tĩnh của 2 object giữ nguyên (không đổi trong vòng này, `X.` bỏ `import`):

| Object | main | androidTest | unit test |
|---|---:|---:|---:|
| `VehicleAlerts` | 3 (`VehicleAlertMonitor`) + 2 `import` kiểu lồng | 0 | 3 |
| `OverlayRenderer` | 11 (`CarStatusPane` 10, `OverlayWindow.SceneView` 1) | 2 (`DetectEvidenceTest`, `DetectSoakTest`) | 9 (`DetectMapTest` 3, `ContrastTest` 6) |

## Trước / sau: chỗ gọi tĩnh

Đếm thật ở `cb7ebdb`, số dòng `X.<member>`, không tính `import`/KDoc. Tổng main của 3 object đổi: **8** (cả 5 object: 22), xa dưới ngưỡng 150.

| Object | File | Dòng tĩnh | Lấy instance |
|---|---|---:|---|
| `OverlayWindow` | `ScreenCaptureService` | 3 | `private val overlayWindow by lazy { appEntryPoints().overlayWindow() }` cạnh `liveCanBus` |
| | `DetectTestActivity` | 2 | `by lazy { appEntryPoints().overlayWindow() }` cạnh `detectGate` (activity không `@AndroidEntryPoint`) |
| `BugSnapshot` | `DiagnosticSsh` | 1 | tham số `@Inject` constructor |
| | `MainActivity` | 1 | `@Inject internal lateinit var bugSnapshot` |
| `TpmsDebugOverride` | `TpmsRepository` (`DefaultTpmsRepository`) | 1 | constructor chính thêm `debugOverride: TpmsDebugOverride? = null`; constructor phụ (dùng bởi `AppModule.provideTpmsRepository`) nhận `debugOverride` bắt buộc và truyền tiếp. `emitState` đọc `debugOverride?.state` |
| **Tổng main** | | **8** | |
| `TpmsDebugOverride` | androidTest `TpmsScreenshotTest` | 4 | biến cục bộ `context.appEntryPoints().tpmsDebugOverride()` |
| `BugSnapshot` | unit `BugSnapshotTest` | 3 | field `BugSnapshot()` |

`appEntryPoints()`: thêm accessor `overlayWindow()` và `tpmsDebugOverride()` vào `di/AppEntryPoints`. Dùng ở `ScreenCaptureService`, `DetectTestActivity`, androidTest `TpmsScreenshotTest`. `AppModule.provideTpmsRepository` thêm tham số `debugOverride: TpmsDebugOverride`.

**Đúng 1 instance mỗi process.** `src/main` và `src/androidTest` không có `BugSnapshot()`, `TpmsDebugOverride()`, `OverlayWindow()`. Mọi đường lấy từ cùng `SingletonComponent`. Chỉ unit test JVM tự dựng (3 chỗ: `BugSnapshotTest` 1, `TpmsRepositoryTest` 2).

**Ngữ nghĩa.** Không đổi trên đường production. Hai chi tiết chỉ ở test/khai báo:
- Constructor chính `DefaultTpmsRepository` (chỉ unit test dùng) mặc định `debugOverride = null`, tức không có override. Trước đây nó đọc object tĩnh, trong JVM test luôn `null` vì không ai gán, nên kết quả như cũ.
- `BugSnapshot.LOGCAT_LIMIT` bỏ chữ `const` (class thường không cho `const val`); vẫn `private val` cùng giá trị.

## Không còn đường gọi tĩnh

```sh
grep -rnE 'object (OverlayWindow|BugSnapshot|TpmsDebugOverride)\b' app/src | wc -l                   # 0
grep -rnE '\b(OverlayWindow|BugSnapshot|TpmsDebugOverride)\.' app/src | grep -v ':import ' | wc -l    # 0  (main, androidTest, test)
grep -rnE '\b(OverlayWindow|BugSnapshot|TpmsDebugOverride)\(\)' app/src/main app/src/androidTest | wc -l   # 0
grep -rnE 'object (VehicleAlerts|OverlayRenderer)\b' app/src | wc -l                                  # 2  (giữ có chủ đích, xem trên)
```

## Test

- `HiltSingletonsTest` 8 test, giữ số: `formerObjectsAreHiltSingletons` thêm `BugSnapshot`, `TpmsDebugOverride`, `OverlayWindow` (`@Singleton`, không `INSTANCE`, không `shared$delegate`). KDoc "Rounds 15-20" → "15-21".
- Mới `TpmsRepositoryTest.debugOverrideReplacesStateOnlyWhileSetOnTheInjectedInstance`: repo thật với fake BLE, BT tắt → `BLUETOOTH_OFF`; gán `debugOverride.state` → `setUnit` phát đúng state đã gán; instance khác `state == null`; gán lại `null` → state thật (BT tắt, đơn vị BAR) quay về. Không mock.
- `BugSnapshotTest` 3 test giữ nguyên assert, dùng `BugSnapshot()` instance (khoá `@Synchronized`, chống trùng giây, prune 10 bundle vẫn được ghim).

## Độ ổn định Compose, trước / sau

`./gradlew :app:compileReleaseKotlin --rerun`. "Trước" là `cb7ebdb`, "sau" là commit code `54aa329`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` (toàn app) | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 144 / 103 / 22 | 142 / 105 / 22 |
| class `BugSnapshot` | stable (`object`) | unstable (field `DateTimeFormatter`/`Regex`) |
| class `TpmsDebugOverride` | stable (`object`) | unstable (`var state`) |
| class `OverlayWindow` | stable | stable |

`app-composables.txt` và `app-composables.csv` diff rỗng. Không composable nào nhận `BugSnapshot` hay `TpmsDebugOverride` làm tham số, nên không thêm vào `compose-stability.conf`.

## Kết quả

Chạy đúng thứ tự, cả bốn exit 0: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, `gradlew :app:compileDebugAndroidTestKotlin --quiet`.

| Chỉ số | v218 | v219 |
|---|---:|---:|
| Test app / autocan-sim | 520 / 1 | 521 / 1 |
| Suite / tổng test | 79 / 521 | 79 / 522 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint: app 74 Warning + 4 Hint, autocan-sim 4 Warning. `ThermalAdasPolicyTest` xanh ngay lần đầu. Chưa chạy instrumentation/emulator/xe.

`aapt dump badging`: versionCode 219 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 692 byte. SHA-256 tệp local = bản tải lại từ Drive (`rclone hashsum SHA256 --download`):

`3C6B6C84F575DBB5C560E4307E2EE4712739235C311685D771F401D934557751`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-54aa329.apk`, build từ commit code `54aa329`. Sau đó commit được amend để thêm báo cáo này nên hash commit cuối khác; cây mã nguồn y hệt, chỉ thêm `docs/review/round-21.md`. versionCode vẫn 219.

Link Drive: https://drive.google.com/open?id=1o7XabLtf4tL9b7je6JVeWhQV36BlJxbe (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Còn thiếu / ghi chú

- Overlay/SSH snapshot/TPMS screenshot chưa chạy trên emulator/xe. Hành vi giữ nguyên, chỉ đổi cách lấy instance.
- `VehicleAlerts`, `OverlayRenderer` giữ `object` thuần có chủ đích, không phải việc còn nợ.
- `OverlayWindow` không có state riêng; nó vẫn đọc `launcherWindow`/`detectionBus`/`liveCanBus` qua `appEntryPoints()` bên trong như cũ (thân giữ nguyên, không đổi thành tham số constructor ở vòng này).
- Callback CAN/GPS → Flow và tách 6 file trộn tầng để vòng sau.
