# Vòng 24: tách tầng `Vf3UsbCan` (đợt 1): bộ giải mã frame sang `domain/`

Nhánh `reverse-cam-r`, cha `73d9868` (vòng 23, v221). Một commit, chưa push. Không đụng nhánh `adas-near`.

## Phạm vi

`Vf3UsbCan.kt` (969 dòng) không có state Compose (`mutableStateOf`/`State`). Chỉ có `@Immutable UsbCanStatus`, giữ tại chỗ như đã chốt. File trộn 4 tầng: model frame, bộ giải mã thuần, state `LiveCanBus` (Hilt) và reader USB/receiver (Android I/O). Muốn tách hết phần thuần thì phải chuyển khoảng 260 dòng, quá ngân sách 150. Vòng này chỉ chuyển cụm giải mã: nó đứng riêng được và các phần còn lại đều phụ thuộc vào nó.

| Phần | Trước | Sau |
|---|---|---|
| `Vf3CanFrame` (data class nguyên thuỷ, không `@Immutable`) | gốc, `Vf3UsbCan.kt` | `domain/Vf3Frame.kt` |
| `VF3_USB_HEADER_BYTES`, `VF3_USB_MIN_PAYLOAD`, `VF3_USB_MIN_FRAME` | gốc | `domain/Vf3Frame.kt` |
| `vf3Sync`, `ByteArray.hasVf3Checksum()` | gốc, `private` | `domain/Vf3Frame.kt`, `internal`, vì `Vf3FrameAssembler` (còn ở gốc) vẫn dùng |
| `parseVf3CanFrame` + KDoc | gốc. KDoc bị đặt nhầm trên `ReverseCanLogBudget` | `domain/Vf3Frame.kt`, KDoc về đúng hàm |
| `isUsbCanFrameStale` | gốc | `domain/DrivingState.kt`, cạnh `USB_CAN_STALE_TIMEOUT_MS` mà nó vốn dùng |
| `VF3_USB_BAUD`, `VID_*`, `selectVf3UsbDevice` (dùng `UsbDevice`), `useVf3UsbPort`, `vf3FrameFlow`, `UsbCanStatus`, `LiveCanBus`, `ReverseInputs`, `Vf3FrameAssembler`, `Vf3Plausibility`, `ReverseCanLogBudget`, class `Vf3UsbCan` | gốc | **giữ nguyên** |

Code chuyển nguyên văn, chỉ đổi gói và mở `private` → `internal` cho 2 ký hiệu. Logic giải mã (offset byte, active-low phanh tay, fan 1..4/8..5, checksum `0xec`) không đổi. Nhánh này không có type-3 hay b4/b5 radar nên không có gì phải giữ thêm. `DomainImportsTest` và `compose-stability.conf` không đổi. `domain/Vf3Frame.kt` không có import nào.

Chỗ gọi chỉ thêm hoặc đổi `import`: `Vf3UsbCan.kt`, `CarSignals.kt`, `ui/HomeViewModel.kt`, `ui/DrivingStatusBar.kt`. Test: `Vf3UsbCanTest`, `HiltSingletonsTest`, `ui/HomeUiStateTest`. androidTest `MemoryLeakInstrumentationTest` gọi bằng tên đầy đủ nên sửa 1 dòng: `…za002launcher.parseVf3CanFrame` → `…za002launcher.domain.parseVf3CanFrame`.

## Số dòng main

| File | dòng trước | dòng sau | numstat thô trừ `import` | code (bỏ KDoc/comment/trống) |
|---|---:|---:|---:|---:|
| `Vf3UsbCan.kt` | 969 | 838 | +0 / −137 | +0 / −99 |
| `domain/Vf3Frame.kt` (mới) | — | 129 | +129 / 0 | +95 / 0 |
| `domain/DrivingState.kt` | 46 | 53 | +7 / 0 | +5 / 0 |
| `CarSignals.kt`, `ui/HomeViewModel.kt`, `ui/DrivingStatusBar.kt` | | | chỉ `import` | 0 |
| **Tổng** | | | **+136 / −137** | **+100 / −99** |

Mỗi chiều dưới 150. Đây là chuyển nguyên văn, nên một dòng được đếm hai lần (xoá một chỗ, thêm chỗ khác). Nếu luật tính tổng hai chiều thì vòng này là 273 dòng thô (199 dòng code), và cụm giải mã không thể chia nhỏ hơn mà vẫn biên dịch được (`parseVf3CanFrame` cần `Vf3CanFrame`, hằng header và checksum). Ghi rõ để coordinator quyết cách đếm cho vòng 25.

## Test

Không thêm test, vì không có nhánh hành vi mới. Phần vừa chuyển đã có test, chạy lại xanh: 13 test giải mã/assembler/stale cũ trong `Vf3UsbCanTest`, `HomeUiStateTest`, `HiltSingletonsTest`. `DomainImportsTest` xanh với 2 file domain mới hoặc đã đổi.

## Độ ổn định Compose, trước / sau

`./gradlew :app:compileReleaseKotlin --rerun`. "Trước" là vòng 23 (`9af0580`), "sau" là commit code `8652f5d`. `compose-stability.conf` không đổi.

| Chỉ số | trước | sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số `stable` / `unstable` | 435 / 2 | **435 / 2** |
| Class stable / unstable / runtime | 143 / 104 / 22 | **143 / 104 / 22** |
| `Vf3CanFrame` | stable (gốc) | stable (`domain`, cùng module nên trình biên dịch vẫn suy ra được) |
| `UsbCanStatus` | stable (`@Immutable`) | stable (`@Immutable`, giữ tại chỗ) |

## Kết quả gate

Chạy đúng thứ tự, cả bốn exit 0 ngay lần đầu: `gradlew lintDebug --quiet`, `gradlew testDebugUnitTest --rerun-tasks --quiet`, `gradlew assembleRelease --quiet`, `gradlew :app:compileDebugAndroidTestKotlin --quiet`.

| Chỉ số | v221 | v222 |
|---|---:|---:|
| Test app / autocan-sim | 525 / 1 | 525 / 1 |
| Suite / tổng test | 80 / 526 | 80 / 526 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Lint: app 74 Warning + 4 Hint, autocan-sim 4 Warning. `ThermalAdasPolicyTest` xanh ngay lần đầu. Chưa chạy instrumentation/emulator/xe.

`aapt dump badging`: versionCode 222 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. APK release 10 956 692 byte. SHA-256 tệp local = bản tải lại từ Drive (`rclone hashsum SHA256 --download`):

`4D83FDA36BD50C87C0A488AF1E5AE71C2FA314655233DD4EE9804E38A2B5190B`

Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-8652f5d.apk`, build từ commit code `8652f5d`. Commit sau đó được amend để thêm báo cáo này nên hash cuối khác; cây mã nguồn giữ nguyên, versionCode vẫn 222.

Link Drive: https://drive.google.com/open?id=1HvcdB7LujsUOHFfEzdJtm6od8okqBoNz (mở không cần đăng nhập, trả 200, tiêu đề trang là tên tệp)

## Còn lại cho vòng 25

- `Vf3UsbCan.kt`: `Vf3FrameAssembler` (~56 dòng), `Vf3Plausibility` (~39), `ReverseCanLogBudget` (~20) sang `domain/Vf3Frame.kt`, đều thuần. `LiveCanBus` + `ReverseInputs` (~75) ra file riêng ở gốc: đây là state Hilt, phụ thuộc `detect.LaneDrivingSnapshot` nên không vào `domain/` được. Khi đó `Vf3UsbCan.kt` chỉ còn reader USB.
- `CarSignals`: `ClimateState` (`@Immutable`, ở lại), encode/decode khí hậu, `resolveCanSpeed`, `gearText`, helper `Context.read*`.
- Merge `adas-near` (yêu cầu mới) làm ngay sau vòng này, commit riêng, báo cáo `round-24-merge.md`. Merge sẽ đụng `Vf3UsbCan.kt`/`Vf3Frame.kt` vì `adas-near` có giải mã b4/b5.
