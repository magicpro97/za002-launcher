# Vòng 15: `Http`, `TripLog`, `CanAccessibilityBridge` chuyển từ `object` sang Hilt `@Singleton`

Nhánh `reverse-cam-r`, cha `d2687f7` (vòng 14). Một commit, chưa push. Vòng này chỉ làm 3 object nhỏ của nhóm data/activitycenter. Chưa đụng các object ở `detect`.

## Trước / sau

"Chỗ gọi" là số lần dùng tên object ở dạng tĩnh, không tính dòng khai báo và `import`. Số này đếm ở `d2687f7` bằng `grep -rnw <Tên> app/src --include=*.kt`.

| Object | Trước | Sau | Chỗ gọi tĩnh đã sửa | Lấy instance ở đâu |
|---|---|---|---:|---|
| `data.Http` | `internal object`, giữ `var cacheDir`, `var shared: HttpClient?` | `@Singleton class Http @Inject constructor()`, các method `internal` | 7 | Constructor: `DefaultWeatherRepository`, `AddressProvider` → 3 nguồn speed-limit, `CarProbe`. Tham số: `Context.netDiag2(client)`, `Context.weatherTransports(http, …)`, `httpCall(http, …)`. App Startup `HttpClientInitializer` dùng `appEntryPoints().http()` |
| `activitycenter.TripLog` | `internal object`, một hàm `start` | `@Singleton internal class TripLog @Inject constructor()` | 1 | Tiêm vào constructor của `HomeViewModel` |
| `CanAccessibilityBridge` | `internal object`, giữ `MutableStateFlow` `climate` (acOn/temp/fan) và `battery` | `@Singleton class CanAccessibilityBridge @Inject constructor()` | 3 | `CanAccessibilityService` thành `@AndroidEntryPoint`, có `@Inject lateinit var bridge`. `CarSignals` nhận bridge qua constructor, do `VehicleRuntimeFactory` truyền vào |

Các số khác với đề bài (40/5/3). Đề bài đếm theo chuỗi con nên dính `HttpMethod`, `HttpReply`, `HttpClient` và các chữ "TripLog" trong log/chú thích. Đếm theo từ (`-w`) thì ra 10/6/4 dòng, trừ khai báo và import còn 7/1/3.

**`TripLog` không có state ở cấp object.** Đề bài ghi `var trip/lastFrame/parkedSince/drops`, nhưng ở `d2687f7` không có các field đó. `tracker`, `nextPrune`, `nextTick` là biến cục bộ trong coroutine mà `start()` chạy. Vẫn chuyển sang `@Singleton` như đề bài yêu cầu. Ngữ nghĩa giữ nguyên: mỗi lần `HomeViewModel` gọi `start` vẫn chạy một vòng lặp, như trước.

### Vì sao chọn như vậy

- **`Http` giữ `install(context)` thay vì lấy `@ApplicationContext` qua constructor.** Đề bài yêu cầu giữ nguyên logic reset `cacheDir`. Giữ `install` thì `cacheDir`/`shared`, cache 4 MB, timeout 8 s/10 s/12 s và thứ tự App Startup (`CrashLogger` → `HttpClient` → `Housekeeping`) đều không đổi một ký tự. Ba hằng timeout chuyển ra thành `private const` cấp file, cùng giá trị. Class là `public` vì `AppModule` (public) nhận nó làm tham số `@Provides`. Mọi method vẫn `internal` như trước, vì `HttpReply` là `internal`.
- **`CanAccessibilityService` dùng được `@AndroidEntryPoint`.** `AccessibilityService` kế thừa `android.app.Service`, và Hilt hỗ trợ mọi `Service`. Vì vậy không cần `EntryPointAccessors`. Dòng `applicationLog()` sẵn có không đổi.
- **UI không nhận instance nào.** Bridge chỉ đi tới `CarSignals`, sau đó UI đọc `CarSignals.climate/battery` trong `HomeViewModel` như cũ. Không composable nào nhận `Http`, `TripLog` hay bridge.
- **Đúng 1 instance mỗi process.** Cả 3 class đều có `@Singleton` và được cấp từ `SingletonComponent`, không ai gọi constructor bằng tay trong `src/main`. Riêng test `AddressTest` gọi `Http()` để dựng danh sách nguồn speed-limit, nhưng không có request nào chạy.

### Đụng vào file trộn tầng

`CarSignals.kt` thuộc nhóm "6 file trộn tầng ở gốc" (vòng 9). Vòng này buộc phải sửa nó 3 dòng: thêm tham số constructor `a11y: CanAccessibilityBridge` và đổi 2 chỗ đọc `CanAccessibilityBridge.battery/climate` thành `a11y.…`. Đây là nơi duy nhất đọc bridge. Nếu không sửa thì vẫn còn đường gọi tĩnh. Không tách file, không đổi import Compose, không đổi tầng. Không đụng 5 file trộn tầng còn lại và `blindspot`.

## Không còn đường gọi tĩnh

```sh
grep -rnE "\bHttp\.(call|install|getText|callBlocking)|\bTripLog\.start|\bCanAccessibilityBridge\.(publish|climate|battery)" app/src --include=*.kt | wc -l   # 0
grep -rnE "object (Http|TripLog|CanAccessibilityBridge)\b" app/src | wc -l                                                                          # 0
```

Sau commit, `grep -rnw` các tên này chỉ còn khai báo class, kiểu trong tham số/field, `import`, và chữ "TripLog" trong tag log/chú thích có từ trước.

**Test mới `HiltSingletonsTest` (2 test, JVM thuần):**
- `formerObjectsAreHiltSingletons`: cả 3 class mang `javax.inject.Singleton` (retention RUNTIME) và không còn field tĩnh `INSTANCE`. Nếu ai đổi lại thành `object` hoặc bỏ annotation thì test đỏ.
- `bridgeStateIsPerInstanceAndKeepsLastGoodReading`: `publish` bỏ qua climate rỗng và pin ngoài 0..100, giữ số đọc tốt gần nhất, và state nằm ở instance (instance thứ hai vẫn null).

Test không dựng graph Hilt để chứng minh "1 instance". Muốn vậy cần `hilt-android-testing` cùng Robolectric hoặc instrumentation, mà dự án không có trong `testImplementation`. Việc giữ đúng 1 instance được bảo đảm bằng scope `@Singleton`, và test chốt chính annotation đó.

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun` với reports đã bật từ vòng 12. Cột "trước" là `d2687f7`, khớp số của vòng 14. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` (toàn app) | 435 | **435** |
| Class stable / unstable / runtime | 152 / 96 / 21 | 151 / 97 / 21 |
| class `data.Http` | stable (`object`) | unstable (`var cacheDir`, `var shared`) |

`app-composables.txt` và `app-composables.csv` diff rỗng. Diff trạng thái class chỉ có đúng một dòng là `data.Http`. Lúc là `object`, compiler xếp nó stable. Giờ là class có `var`, compiler xếp đúng là unstable. Không thêm `Http` vào `compose-stability.conf`, vì nó thật sự mutable và không composable nào nhận nó. Làm đúng hướng "không truyền instance vào composable". `TripLog` và bridge không xuất hiện trong report, giống như lúc còn là object.

## Kết quả

Chạy theo đúng thứ tự `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`. Số đếm từ XML của app và autocan-sim.

| Chỉ số | v212 | v213 |
|---|---:|---:|
| Test app / autocan-sim | 512 / 1 | 514 / 1 |
| Suite / tổng test | 78 / 513 | 79 / 515 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Thêm 1 suite và 2 test (`HiltSingletonsTest`). `AddressTest` sửa 4 dòng để truyền `http = Http()`. Lint app ra 74 Warning và 4 Hint, autocan-sim ra 4 Warning, bằng vòng 14. `ThermalAdasPolicyTest` xanh ngay lần đầu. `:app:compileDebugAndroidTestKotlin` xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator.** Vòng này không đổi composable nào (diff composables rỗng). Hành vi HTTP, trip log và a11y giữ nguyên, chỉ đổi cách lấy instance.

`aapt dump badging` cho versionCode 213 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release nặng 10 956 692 byte, bằng v212. SHA-256 của tệp local và của bản tải lại từ Drive (`rclone hashsum SHA256 --download`) trùng nhau:

`699FF73A9255D0932107C0B3E3EFE01CD6E7D14D03417E5B4D523686FDB1879A`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-87c7a2a.apk`. APK được build từ commit code `87c7a2a`. Sau đó commit này được amend để thêm báo cáo, nên hash cuối khác. Cây mã nguồn y hệt, chỉ thêm `docs/review/round-15.md`. versionCode vẫn là 213.

Link Drive: https://drive.google.com/open?id=16phkyFdBYKgEvsLICZZj4v42p4b35l0y (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Ghi chú

- `Http.getText` và `Http.callBlocking` không có ai gọi, đây là code chết có từ trước. Vòng này giữ nguyên, chỉ báo lại.
- Không có file lỗi hoặc bị hủy.
