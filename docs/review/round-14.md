# Vòng 14 · item 59 · v212

Vòng này gỡ phụ thuộc cuối cùng `domain → detect`. Tính từ `7e316ba` (v211), không file nào trong `domain/**` import `…za002launcher.detect.`, và allowlist `domain/adas → detect.*` trong `DomainImportsTest` đã bị xoá. Cách làm giống vòng 11 và 13: phần thuần chuyển sang `domain`, còn phần dính tầng khác (`CameraViewAngle`) ở lại `detect` dưới dạng extension. Không có giá trị, nhãn tiếng Việt hay ngưỡng cảnh báo nào đổi.

Luật tầng sau vòng này:
- `domain/**` chỉ import trong `domain`. **Không còn allowlist.**
- `data/**` không import Compose và không import `ui` (như vòng 12/13).
- `ui/**` được import cả `domain` lẫn `data`.

## Symbol chuyển chỗ

Tất cả vào **một file mới `domain/adas/AdasTypes.kt`**. Đặt lại vào từng file domain cũ thì không ít dòng hơn: các symbol này rải ở 6 file `detect/` khác nhau và cùng được `Warning.kt`, `Tracker.kt`, `AdasHudLogic.kt` đọc, nên gom một chỗ là gọn nhất.

| Symbol | Trước | Sau (`domain/adas/AdasTypes.kt`) |
|---|---|---|
| `ObjectClass(displayName, realHeightM)` + companion `COCO_INDEX` | `detect/ObjectClasses.kt` (public, `COCO_INDEX` internal) | giữ nguyên chữ từng dòng, kể cả KDoc |
| `WarnLevel` | `detect/ObjectClasses.kt` | giữ nguyên |
| `LaneLevel` | `detect/Lane.kt` | giữ nguyên |
| `MIN_OBJECT_PX = 21f` | `detect/FrameDetector.kt` (`const val`) | giữ nguyên |
| `FisheyeEstimate(metres, sigmaM, source)` + `Source` | `detect/Vf3Fisheye.kt` | giữ nguyên |
| `LaneDepartureSide`, `LaneDeparture(side, episodeAtMs)` | `detect/LaneDepartureTracker.kt` (`internal`) | giữ `internal` |
| `SurroundSide` | `detect/SurroundAdasScheduler.kt`, enum có member `toCameraViewAngle()` | enum thuần 4 giá trị |
| `SideRiskSummary` | `detect/SurroundAdasScheduler.kt`, `@Immutable` | bỏ `@Immutable` (domain không import androidx), giữ thân |
| `SurroundSnapshot` | `detect/SurroundAdasScheduler.kt`, `@Immutable` | bỏ `@Immutable`, giữ thân |
| `interface AdasFrame` | — | **mới**, xem phần `Frame` |

`detect/ObjectClasses.kt` chỉ chứa `ObjectClass` và `WarnLevel` nên bị xoá hẳn. So nội dung cũ với đoạn tương ứng trong `AdasTypes.kt` thì giống từng dòng.

`toCameraViewAngle()` ở lại `detect/SurroundAdasScheduler.kt` dưới dạng `fun SurroundSide.toCameraViewAngle()`, cùng 4 nhánh `when`. `CameraViewAngle`/`CameraMap` không sang domain. Trong `detect` cùng package nên chỗ gọi không đổi chữ nào. Riêng `ui/CarStatusPane` phải thêm `import …detect.toCameraViewAngle`, cùng kiểu `ui.swatch` ở vòng 13.

`SideRiskSummary`/`SurroundSnapshot` không nằm trong danh sách task gợi ý. Chúng phải sang vì `AdasHudLogic` đọc `frame.surround.{front,left,right,rear}.{objectCount,level,closestRoundedM}`, nên kiểu của `surround` phải nằm trong domain. Cả hai thuần: chỉ dùng `SurroundSide`, `WarnLevel`, `Track` (đã ở domain) và `roundToInt`. Các hàm tính `evaluateSideRisk`, `buildSurroundSnapshot` và hằng `BSD_*` ở lại `detect`.

Nơi gọi: 93 dòng `import …domain.adas.X` được thêm hoặc đổi từ `detect.X`, trải trên 39 file (`detect/` main 13, `ui/` 2, test 15, androidTest 6, domain 3). 24 dòng `import …detect.X` bị bỏ: 9 dòng trong domain, phần còn lại là các dòng đổi sang `domain.adas`. Trong `detect/` trước đây cùng package nên không có import, giờ phải thêm. Script kiểm lại: không file nào có import `domain.adas.X` mà X chỉ xuất hiện trong comment.

## `Frame` và `LaneFit`

`detect.Frame` mang `bitmap: Bitmap?` và `sourceRect: Rect?` nên không sang domain được. Domain sở hữu **`interface AdasFrame`** (public, vì `Frame` public không được có supertype `internal`). Interface chỉ gồm đúng những gì `formatAdasDiagnosticLine` và `selectEmergencyAlert` đọc:

```kotlin
interface AdasFrame {
    val tracks: List<Track>
    val detectMs: Long
    val rawBoxCount: Int
    val filteredBoxCount: Int
    val maxBoxAreaFrac: Float
    val topScore: Float
    val surround: SurroundSnapshot
    val laneLevel: LaneLevel?    // null khi không có lane
    val laneHasPair: Boolean?    // null khi không có lane
}
```

`data class Frame(...) : AdasFrame` thêm `override` cho 7 tham số constructor sẵn có. Tham số, mặc định và thứ tự không đổi, nên `equals`/`copy` giữ nguyên. Thêm 2 getter trong thân: `laneLevel = lane?.level`, `laneHasPair = lane?.hasPair`.

**`LaneFit` ở lại `detect`.** Nó thuần (chỉ `kotlin.math.abs`, không android), nhưng getter `level` kéo theo `LANE_GREEN_OFFSET`/`LANE_YELLOW_OFFSET` và cả họ hằng `LANE_*` trong `Lane.kt`, cùng nhiều chỗ dùng ở `detect`. `AdasHudLogic` chỉ đọc `lane?.hasPair` và `lane?.level`, nên interface lộ đúng hai giá trị đó. `AdasHudLogic` đổi đúng 3 dòng: 2 chữ ký `Frame?` → `AdasFrame?`, và `frame.lane?.hasPair == false … when (frame.lane?.level)` → `frame.laneHasPair == false … when (frame.laneLevel)`. Ngữ nghĩa giữ nguyên: lane null cho null ở cả hai, nên vẫn ra `"–"`.

Mọi chỗ gọi (`ui/CarStatusPane`, test `AdasHudLogicTest`) vẫn truyền `detect.Frame` và không phải sửa. Tính cho riêng bước `Frame`: 13 dòng không phải import (3 ở `AdasHudLogic`, 10 ở khai báo `Frame`: 7 `override`, `: AdasFrame`, 2 getter) và 1 file mới, dưới ngưỡng dừng (20 call site / 2 file mới).

## Không đổi giá trị nào

Đã tách mọi dòng `-`/`+` không phải import trong diff, sort và so. Các dòng chỉ có ở một phía là: KDoc/khai báo được chuyển nguyên văn, từ khoá `override`, `: AdasFrame`, các nhánh `when` của extension có thêm tiền tố `SurroundSide.`, 3 dòng ở `AdasHudLogic` nêu trên, và allowlist trong test. Không có số, chuỗi hay nhãn tiếng Việt nào đổi. `MIN_OBJECT_PX` vẫn `21f`, `realHeightM` vẫn 1.7/1.5/1.45/3.2, `COCO_INDEX` vẫn 6 cặp. KDoc của `SurroundSnapshot` đổi `[Frame]`/`[DetectionBus]` thành `` `Frame` ``/`` `DetectionBus` `` vì domain không còn thấy hai kiểu đó. **File đổi giá trị: không có.**

## Độ ổn định Compose, trước / sau

Đo bằng `./gradlew :app:compileReleaseKotlin --rerun`, dùng reports đã bật từ vòng 12. Cột "trước" là `7e316ba`.
- **S0**: chỉ sửa code, giữ nguyên `compose-stability.conf`.
- **S1**: thêm `domain.adas.SideRiskSummary`, `domain.adas.SurroundSnapshot` và `domain.adas.FisheyeEstimate` vào `compose-stability.conf`, kèm 2 dòng chú thích. Đây là cấu hình được commit.

| Chỉ số | trước | S0 | **S1 (commit)** |
|---|---|---|---|
| Composable restartable / skippable | 95 / 95 | 95 / 95 | **95 / 95** |
| Tham số `stable` (toàn app) | 435 | 434 | **435** |
| Class stable / unstable / runtime | 151 / 96 / 22 | 149 / 96 / 24 | **152 / 96 / 21** |
| `QuadRegionBadge(summary: SideRiskSummary)` | stable | **không stable** | **stable** |
| class `SideRiskSummary` | stable (`@Immutable`) | runtime (`Uncertain(List)`) | **stable** |
| class `SurroundSnapshot` | stable (`@Immutable`) | stable, 4 field runtime | **stable** |
| class `detect.FisheyeReading` | stable | runtime (`Runtime(FisheyeEstimate)`) | **stable** |
| class `domain.adas.Warning` | runtime (`Runtime(FisheyeEstimate)`) | runtime | **stable** |
| enum `WarnLevel`/`LaneLevel`/`ObjectClass`/`SurroundSide`, class `FisheyeEstimate`, `LaneDeparture` | stable | stable | **stable** |

Nhận xét:
- **S0 giảm 1 tham số stable và 2 class stable.** `SideRiskSummary` mất `@Immutable`, và `topTracks: List<Track>` chỉ suy ra được runtime. `FisheyeReading` trước đây cùng file với `FisheyeEstimate` nên compiler suy ra stable. Giờ `FisheyeEstimate` ở file khác, không annotation, nên bị coi là runtime, đúng hiện tượng `Weather`/`CarModel` ở vòng 12/13.
- **S1 không giảm chỉ số nào.** Diff `app-composables.txt` và `app-composables.csv` giữa "trước" và S1 rỗng. Diff trạng thái class (bỏ tiền tố package) chỉ có một dòng: `domain.adas.Warning` từ runtime lên stable. Nó có field `fisheyeEstimate: FisheyeEstimate?`, trước đây là runtime vì `FisheyeEstimate` nằm ở `detect`. Đây là tăng, không phải giảm, và đúng sự thật: `Warning` là `data class` toàn `val` kiểu thuần.
- `SideRiskSummary`/`SurroundSnapshot` vào config là để giữ lời hứa `@Immutable` cũ. `FisheyeEstimate` vào config vì nó thật sự bất biến (`Float`, `Float`, enum). Thiếu nó thì `FisheyeReading` tụt xuống runtime.

## Kiểm tra luật tầng

```sh
grep -rn 'za002launcher.detect' app/src/main/java/com/magicpro97/za002launcher/domain | wc -l   # 0
```

**`DomainImportsTest.domainImportsNoOtherProjectLayer`**: xoá `partition` allowlist `adas/* → detect.*`, xoá `assertEquals` tập 3 file và import `assertEquals` không còn dùng. Test giờ assert danh sách `(file, import)` ra khỏi `domain` là rỗng. Vẫn cùng bộ 4 test, không tạo bộ thứ hai.

**Đã thử ngược:**
- Chèn tạm `import com.magicpro97.za002launcher.detect.WarnLevel` vào `domain/adas/Warning.kt`: biên dịch đỏ `Unresolved reference 'WarnLevel'`, vì `detect.WarnLevel` không còn tồn tại.
- Để test (không phải compiler) bắt được, chèn tạm `import com.magicpro97.za002launcher.detect.Frame` (kiểu còn tồn tại, import thừa vẫn biên dịch được): test đỏ, `4 tests completed, 1 failed`, thông báo `domain imports another layer: [(adas/Warning.kt, detect.Frame)]`.
- Trả file về thì cả 4 test xanh. Ở `7e316ba`, sau khi bỏ allowlist, test này sẽ đỏ vì 9 import ở `AdasHudLogic.kt`, `Tracker.kt`, `Warning.kt`.

Không đụng 6 file trộn tầng ở gốc và `blindspot`.

## Kết quả

Các bước chạy theo thứ tự: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`. Số liệu đếm từ XML của app và autocan-sim.

| Chỉ số | v211 | v212 |
|---|---:|---:|
| Test app / autocan-sim | 512 / 1 | 512 / 1 |
| Suite / tổng test | 78 / 513 | 78 / 513 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Số test không đổi vì vòng này sửa test cũ chứ không thêm test. Lint của app có 74 Warning và 4 Hint, autocan-sim có 4 Warning. `ThermalAdasPolicyTest` xanh ngay lần đầu, không phải chạy lại. Đã biên dịch `:app:compileDebugAndroidTestKotlin` và xanh, chưa chạy instrumentation.

**UI: chưa chạy emulator, chỉ đổi chỗ khai báo và chiều import.** Cách vẽ không đổi, và giá trị/nhãn giống từng ký tự (xem trên).

`aapt dump badging` xác nhận versionCode 212 (`git rev-list --count HEAD`), versionName 0.1 và native-code arm64-v8a. APK release nặng 10 956 692 byte, bằng v211. Bản release ký bằng khóa debug theo cấu hình dự án. SHA-256 của tệp local và của bản tải lại từ Drive za002-launcher (`rclone hashsum SHA256 --download`) trùng nhau, đều là

`79DF37C81B614152B872A4E05877E4AA36AE2304F86B57398E155D744EFCD93B`

Link Drive: https://drive.google.com/open?id=1KiIF5ZLVsg2mGAb94obqvl_451ugYA6- (đã mở không cần đăng nhập, trả 200)
