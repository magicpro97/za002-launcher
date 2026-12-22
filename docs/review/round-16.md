# Vòng 16: `Stock360Handover` và `CameraGlEngine.shared` chuyển sang Hilt `@Singleton`

Nhánh `reverse-cam-r`, cha `2fb5107` (vòng 15). Một commit, chưa push. Vòng này chỉ làm 2 singleton tĩnh nhỏ của nhóm `detect`. Không đụng `DetectGate`, `CameraPreviewBridge`, `LauncherWindow`, `DetectionBus`, `LiveCanBus`, 6 file trộn tầng ở gốc, `DomainImportsTest`, `blindspot`. Không thêm interface.

## Trước / sau

"Chỗ gọi tĩnh" là số lần dùng `Stock360Handover.<hàm>` hoặc `CameraGlEngine.shared`, không tính khai báo và `import`. Đề bài ghi 25/34 là đếm chuỗi con (dính `import`, kiểu tham số, tag log "CameraGlEngine", các `CameraGlEngine()` trong test).

| Singleton | Trước | Sau | Chỗ gọi tĩnh đã sửa | Lấy instance ở đâu |
|---|---|---|---:|---|
| `detect.Stock360Handover` | `internal object`, giữ `nextToken/token/active/owners/onIdle`, mọi hàm `@Synchronized` | `@Singleton internal class Stock360Handover @Inject constructor()`, thân class không đổi một dòng (vẫn `@Synchronized`) | main 23 (`MainActivity` 17, `ScreenCaptureService` 6), androidTest 3, unit test 2 | `MainActivity`: `@Inject internal lateinit var stock360`. `ScreenCaptureService`: `by lazy { appEntryPoints().stock360Handover() }`. androidTest: `context.appEntryPoints().stock360Handover()`. `Stock360HandoverTest`: `Stock360Handover()` mới cho mỗi test |
| `detect.gl.CameraGlEngine` | `internal class`, companion `val shared by lazy { CameraGlEngine() }` | `@Singleton internal class CameraGlEngine @Inject constructor()`, xoá `shared`. Thân class, GL thread, lifecycle không đổi | main 7 (`MainActivity` 2, `CameraOverlayHost` 2, `CameraGlTextureView` 2 default, `ScreenCaptureService` 1), androidTest 6 | Xem dưới |

Cả hai vẫn `internal`. `AppEntryPoints` là `internal interface`, `MainActivity` dùng `@Inject internal lateinit var` như `BootHomeGuard` sẵn có, nên không cần `public`.

### `CameraGlEngine`: từng call site

- **`MainActivity`** (đã `@AndroidEntryPoint` từ trước): `@Inject internal lateinit var glEngine: dagger.Lazy<CameraGlEngine>`, gọi `glEngine.get().setLauncherVisible(…)`. Dùng `dagger.Lazy` vì constructor của engine khởi động `HandlerThread("camera-gl")`. Inject thẳng sẽ dựng thread ngay ở `super.onCreate`. Cũ là `by lazy` nên thread chỉ khởi động ở lần dùng đầu. `dagger.Lazy` trên binding `@Singleton` vẫn trả đúng instance của component, giữ nguyên thời điểm khởi động.
- **`ScreenCaptureService`**: `private val glEngine by lazy { appEntryPoints().cameraGlEngine() }`, giống hệt cách `resourceManager`/`appLog` ngay trên nó đang lấy. **Không gắn `@AndroidEntryPoint`, khác đề bài.** Lý do: `ScreenCaptureTeardownTest` (androidTest) dựng `ScreenCaptureService()` bằng tay, chỉ gọi `attachBaseContext` rồi `onCreate()`. Với `@AndroidEntryPoint`, `Hilt_ScreenCaptureService.onCreate` gọi `ServiceComponentManager`, mà nó đọc `service.getApplication()`. Trường này chỉ có khi framework gọi `Service.attach`, nên test sẽ chết ở runtime (compile vẫn xanh, nên gate không bắt được). Entry point qua `applicationContext` thì chạy được cả hai đường. Kết quả vẫn là instance `@Singleton` của `SingletonComponent`.
- **`CameraTargetTextureView`** (custom View, chỉ tạo bằng code, không có XML nào inflate nó): tham số constructor đổi thành `val engine: CameraGlEngine = context.appEntryPoints().cameraGlEngine()`. Đây là cách "`EntryPointAccessors` 1 dòng trong view". View này đã gọi `context.applicationLog()` (cũng qua `appEntryPoints()`), nên không thêm kiểu truy cập mới. Tham số vẫn để test truyền engine riêng (`CameraGlEngineInstrumentationTest`). `engine` đổi từ `private val` sang `val` để `FullScreen360OverlayView` đọc được.
- **`FullScreen360OverlayView`** (trong `CameraOverlayHost.kt`): 2 chỗ `CameraGlEngine.shared.fullSourceSize` thành `cameraTexture.engine.fullSourceSize`. View này kế thừa `CameraHudLayout`, đã có sẵn `cameraTexture`, nên dùng đúng engine mà texture của nó vẽ lên. Không đổi constructor, không đổi `CameraOverlayHost`, `HomeScreen` hay test.
- **Composable `CameraGlTextureView`**: default `engine = CameraGlEngine.shared` thành `engine = LocalContext.current.appEntryPoints().cameraGlEngine()`. Không `remember { CameraGlEngine() }`, không có chỗ nào tạo instance mới. 4 nơi gọi (`CarStatusPane` ×2, `HomeScreen`, `TurnCameraCalibrationDialog`) không truyền engine và không phải sửa. Tham số `engine` đã có từ trước (chỉ `AutomotiveSafetyEvidenceTest` truyền engine riêng). Vòng này không thêm composable nào nhận engine.

**Đúng 1 instance mỗi process.** `src/main` không còn `CameraGlEngine()` hay `Stock360Handover()` nào. Mọi đường (`@Inject` của activity, `dagger.Lazy`, `appEntryPoints()` của service, view, composable, test) đều lấy từ cùng một `SingletonComponent`. `ScreenCaptureService` không khai báo `android:process`, nên chạy chung process với `MainActivity`, như lúc còn `object`/companion. Các `CameraGlEngine()` trong androidTest là engine riêng của fixture, có từ trước, không đổi.

## Không còn đường gọi tĩnh

```sh
grep -rn 'object Stock360Handover' app/src | wc -l          # 0
grep -rn 'CameraGlEngine\.shared' app/src | wc -l           # 0
grep -rn 'by lazy { CameraGlEngine' app/src | wc -l         # 0
grep -rnE '\bStock360Handover\.[a-z]' app/src | wc -l       # 0
grep -rn 'CameraGlEngine()' app/src/main | wc -l            # 0
grep -rn 'Stock360Handover()' app/src/main | wc -l         # 0
```

## Test

Thêm vào `HiltSingletonsTest` (không tạo bộ mới):

- `formerObjectsAreHiltSingletons`: danh sách thêm `Stock360Handover` và `CameraGlEngine`. Kiểm `@Singleton`, không có field tĩnh `INSTANCE`, và mới thêm: không có field `shared$delegate` (field tĩnh mà companion `by lazy` sinh ra). Đổi lại thành `object` hoặc trả lại `shared` là test đỏ. Đọc annotation/field không khởi tạo class, nên không cần Android.
- `handoverStateLivesOnTheInstanceThroughBeginAndCancel` (mới): `begin` → `blocked` và `isPending(token)` đúng → `begin` lần hai bị chặn → instance khác không bị chặn (state nằm ở instance, không ở class) → `cancel` → hết `blocked`, hết `isPending` → `begin` lại được.

**Không test "2 lần resolve cùng instance".** Muốn vậy phải dựng graph Hilt, cần `hilt-android-testing` cùng Robolectric hoặc instrumentation, mà `testImplementation` không có (giống vòng 15). `CameraGlEngine` cũng không dựng được trên JVM: constructor tạo `HandlerThread`/`Handler(looper)`, với android.jar stub thì ném lỗi. Việc 1 instance được bảo đảm bằng scope `@Singleton` trong `SingletonComponent`, và test chốt chính annotation đó.

`Stock360HandoverTest` đổi `val gate = Stock360Handover` thành `Stock360Handover()`, mỗi test có instance riêng. Logic test không đổi.

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun` (reports bật từ vòng 12, không tắt). "Trước" là `2fb5107`, "sau" là commit code `d917fa1`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` (toàn app) | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 151 / 97 / 21 | 150 / 98 / 21 |
| class `detect.Stock360Handover` | stable (`object`) | unstable (class có `var`) |

`app-composables.txt` diff rỗng. Trong `app-composables.csv` chỉ một ô đổi: cột `calls` của `CameraGlTextureView` từ 1 lên 2, do default giờ đọc `LocalContext.current`. Tham số `engine` vẫn là `CameraGlEngine? = @dynamic`, y như trước, và composable vẫn restartable skippable. Trong `app-classes.txt`, ngoài dòng `Stock360Handover` chỉ có thêm field của `MainActivity` (`glEngine`, `stock360`) và `ScreenCaptureService` (`stock360$delegate`). Cả hai đều không phải class Compose.

`Stock360Handover` từ stable thành unstable giống `Http` ở vòng 15: lúc là `object` compiler xếp stable, giờ là class có `var` nên compiler xếp đúng là unstable. Không thêm vào `compose-stability.conf`, vì nó thật sự mutable và không composable nào nhận nó. `CameraGlEngine` đã unstable từ trước, không đổi.

## Kết quả

Chạy đúng thứ tự `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`. Số đếm từ XML của app và autocan-sim.

| Chỉ số | v213 | v214 |
|---|---:|---:|
| Test app / autocan-sim | 514 / 1 | 515 / 1 |
| Suite / tổng test | 79 / 515 | 79 / 516 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Thêm 1 test vào suite có sẵn. Lint app ra 74 Warning và 4 Hint, autocan-sim ra 4 Warning, bằng vòng 15. `ThermalAdasPolicyTest` xanh ngay lần đầu. `:app:compileDebugAndroidTestKotlin` xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator/xe.** Không composable nào đổi (diff composables rỗng). Hành vi handover và GL giữ nguyên, chỉ đổi cách lấy instance.

`aapt dump badging` cho versionCode 214 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release nặng 10 956 692 byte. SHA-256 của tệp local và của bản tải lại từ Drive (`rclone hashsum SHA256 --download`) trùng nhau:

`80B1A019F34FEED226A6E9192A15C20DA9CE1766926F1B1731AB34CD08920175`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-d917fa1.apk`. APK build từ commit code `d917fa1`. Sau đó commit này được amend để thêm báo cáo, nên hash cuối khác. Cây mã nguồn y hệt, chỉ thêm `docs/review/round-16.md`. versionCode vẫn là 214.

Link Drive: https://drive.google.com/open?id=1Z0qS8QK9tS6bnM1nA44FM5LrMz3BgbFz (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Ghi chú

- Lệch đề bài: `ScreenCaptureService` lấy instance qua `appEntryPoints()` thay vì `@AndroidEntryPoint` + `@Inject`. Lý do ở trên (`ScreenCaptureTeardownTest`). Muốn `@AndroidEntryPoint` thì phải sửa test đó để đi qua `Service.attach`/`ServiceTestRule`.
- Không có file lỗi hoặc bị hủy.
