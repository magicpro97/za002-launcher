# Merge `adas-near` vào `reverse-cam-r`: một APK chung

Theo yêu cầu "merge cả 2 build vào 1 apk". Commit merge riêng (không amend vòng 24), cha 1 `936c551` (vòng 24, v222), cha 2 `a631e9a` (`adas-near`). Chưa push.

## Đã merge gì

`git merge --no-ff a631e9a`, merge-base `72a3997`. Kéo vào 6 commit:

| Commit | Nội dung |
|---|---|
| `a0f4f66` | docs: near-range ADAS 5 whys and plan |
| `876e729` | `Tracker`: latch giữ track đã xác nhận cho bằng chứng LARGE/LARGE_UP/CURB ≤ 3 m |
| `06ba366` | `Warning`: tile cạnh LARGE_UP lên 0,90 |
| `7e380b2` | `FrameDetector`: `dropSideDuplicates`, bỏ box LARGE_UP chứa box thường cùng tile cạnh |
| `384598e` | docs: near-field channel plan |
| `a631e9a` | near-field từ byte radar CAN b4/b5: `domain/adas/NearField.kt`, `LiveCanBus.nearField`, chip VẬT SÁT XE trong `CarStatusPane`, `strings.xml` |

**Không** kéo `fb5a405` (docs: ego mask plan, chỉ thêm `docs/adas-mask-plan.md`). Commit này nằm trên `adas-near` sau `a631e9a`, nhưng yêu cầu ghi đỉnh là `a631e9a` nên merge đúng commit đó. Muốn thêm thì chỉ cần `git merge fb5a405`, không có xung đột vì chỉ là docs.

## Xung đột và cách giải

Git tự merge `FrameDetector.kt`, `ScreenCaptureService.kt` (truyền `nearEvidence` vào 3 `Tracker.update`), `Tracker.kt`, `Warning.kt`, `NearField.kt`, `strings.xml`, `TrackerTest`, `WarningFilterTest` và 6 file docs, không có xung đột. Có 2 file xung đột, 1 file merge sạch nhưng không biên dịch được. Cả ba đều do cùng một lý do: `adas-near` viết trên `LiveCanBus` dạng `object` tĩnh và trên bộ giải mã còn nằm trong `Vf3UsbCan.kt`, còn `reverse-cam-r` đã chuyển `LiveCanBus` sang Hilt (vòng 20), `speedKmh`/xi-nhan sang `StateFlow` (vòng 22) và bộ giải mã sang `domain/` (vòng 24). Không có chỗ nào hai bên mâu thuẫn hành vi, nên không phải hỏi.

| File | Xung đột | Giải |
|---|---|---|
| `Vf3UsbCan.kt`: import | HEAD import bộ giải mã từ `domain` (đã bỏ `USB_CAN_STALE_TIMEOUT_MS`); `adas-near` thêm `NearField`, `NearFieldGate` | Giữ cả hai: import `domain.*` của HEAD + `domain.adas.NearField`/`NearFieldGate`. Bỏ `USB_CAN_STALE_TIMEOUT_MS` vì không còn dùng |
| `Vf3UsbCan.kt`: class `LiveCanBus` | Git tự gộp: thêm `nearFieldGate`, `nearField`, `updateNearField`; `clear()` reset near-field và giữ `updateMotion(null, …)` của HEAD | Giữ nguyên kết quả tự gộp |
| `Vf3UsbCan.kt`: `emitDecoded` | HEAD: `liveCanBus.reversing` (instance), xi-nhan đã nạp trong `updateMotion`. `adas-near`: `LiveCanBus.updateNearField(b4, b5, …)` + 2 dòng gán `LiveCanBus.leftSignal/rightSignal` | Giữ dòng log reverse của HEAD. Thêm `liveCanBus.updateNearField(b4, b5, gear-hoặc-R, max(raw, parsed) speed, now)`, đúng vị trí và đối số của `adas-near`, chỉ đổi `LiveCanBus.` → `liveCanBus.`. Bỏ 2 dòng gán xi-nhan vì `updateMotion` của HEAD đã ghi cùng giá trị (`turnLeft && !hazard`, `turnRight && !hazard`) |
| `Vf3UsbCanTest.kt` | Cả hai bên cùng thêm test ở cuối file | Giữ đủ: 1 test `liveCanBusMotionFlows…` của HEAD + 3 test near-field của `adas-near`. Trong `nearFieldRunsOnlyInReverse…`, đoạn kiểm `LiveCanBus.updateNearField/nearField/clear` tĩnh (bọc `try/finally clear`) đổi sang `val bus = LiveCanBus()`. Assert giữ nguyên: confirm sau 3 frame ra `NearField(front = 0b1000)`, sau `clear()` ra `NearField.NONE` |
| `ui/CarStatusPane.kt` (Git merge sạch, nhưng không biên dịch được) | `adas-near` đọc `LiveCanBus.nearField` tĩnh | `LocalContext.current.appEntryPoints().liveCanBus().nearField.collectAsStateWithLifecycle()`, cùng cách file này đang lấy `detectionBus`/`detectGate`. Bỏ `import LiveCanBus` |

Kiểm sau merge: `git diff a631e9a HEAD` trên `domain/`, `FrameDetector.kt`, `res/` không có dòng nào khác liên quan near/latch/0,90/duplicate. Logic ADAS giữ đúng như `adas-near`. `ScreenCaptureService` có 4 chỗ `nearEvidence` như bên `adas-near`.

## Số dòng

Merge so với vòng 24 (`936c551..HEAD`), main: +212 / −10 ở 8 file. Đây là code `adas-near` đi vào: `NearField.kt` +81, `Tracker.kt` +40/−2, `FrameDetector.kt` +36/−3, `Vf3UsbCan.kt` +21, `Warning.kt` +18, `CarStatusPane.kt` +11/−2, `ScreenCaptureService.kt` +4/−3, `strings.xml` +1. Test +215 (`Vf3UsbCanTest` +79, `TrackerTest` +75, `WarningFilterTest` +61), docs +777.

Phần do tay khi giải xung đột, khác với cả hai cha: main 4 dòng (3 chỗ `LiveCanBus.` → `liveCanBus.` trong `emitDecoded`, 1 dòng `CarStatusPane`), bỏ 2 dòng gán xi-nhan trùng, 1 import bỏ. Test 6 dòng (`LiveCanBus()` instance).

## Test

`testDebugUnitTest --rerun-tasks`: **80 suite / 535 test** (app 534, autocan-sim 1), 0 thất bại / 0 lỗi / 0 bỏ qua. 535 = 526 (vòng 24) + 9 test mới của `adas-near` (`Vf3UsbCanTest` 3, `TrackerTest` và `WarningFilterTest` 6), không mất test nào. `ThermalAdasPolicyTest` xanh ngay lần đầu.

## Gate

Chạy đúng thứ tự trên cây đã merge, cả bốn exit 0: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, `gradlew :app:compileDebugAndroidTestKotlin --quiet`.

Lint 0 lỗi / 78 cảnh báo / 4 gợi ý (app 74 Warning + 4 Hint, autocan-sim 4 Warning).

## Độ ổn định Compose, trước / sau

`./gradlew :app:compileReleaseKotlin --rerun`. "Trước" là vòng 24 (`8652f5d`), "sau" là commit merge `189c462`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` | 435 / 2 | **436 / 2** (+1 stable: `QuadRegionBadge(nearField: Boolean)`) |
| Class stable / unstable / runtime | 143 / 104 / 22 | 143 / 105 / 23 |
| `domain.adas.NearField` | — | stable |
| `domain.adas.NearFieldGate` | — | unstable (`var` debounce) |
| `LiveCanBus` | stable | runtime (`Runtime(NearFieldGate)`, vì field `private val nearFieldGate`) |

Không composable nào nhận `LiveCanBus` hay `NearFieldGate` làm tham số. `CarStatusPane` chỉ đọc `nearField` (`StateFlow<NearField>`, stable), nên restartable/skippable và tham số unstable không đổi.

## APK

`aapt dump badging`: versionCode **229** (`git rev-list --count HEAD`; tăng 7 so với v222 vì có thêm 6 commit `adas-near` và 1 merge), versionName 0.1, native-code arm64-v8a. APK release 10 956 760 byte. SHA-256 tệp local = bản tải lại từ Drive (`rclone hashsum SHA256 --download`):

`43CE45341ACB80CADF623584AA485CB0F9D5D1778440983BCCF9A739011FAFFB`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-189c462.apk`, build từ commit merge `189c462`. Commit merge sau đó được amend để thêm báo cáo này (giữ 2 cha) nên hash cuối khác; cây mã nguồn giữ nguyên, versionCode vẫn 229.

Link Drive: https://drive.google.com/open?id=11QJYUdWrX6JLZM0ZjTTLLa9fcvn0fqpY (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Chưa kiểm

- Chưa chạy instrumentation/emulator/xe. Latch, side 0,90, dedupe và chip VẬT SÁT XE chỉ được kiểm bằng unit test JVM của `adas-near` (chạy lại xanh trên cây merge).
- Bố cục bit b4/b5 vẫn "chưa xác minh" như `adas-near` ghi trong `NearField`. Merge không đổi gì phần này.
- `fb5a405` (docs ego mask plan) chưa merge, xem trên.
- Phần còn lại của item 59 (vòng 25: assembler/plausibility/`LiveCanBus` ra khỏi `Vf3UsbCan.kt`, `CarSignals`) giờ làm trên cây đã merge. `LiveCanBus` có thêm `nearField`.
