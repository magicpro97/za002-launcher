# Vòng 28 • ClimateState và cache khí hậu sang domain

Nhánh `refactor-r25-carsignals`, nền `c76a3aa` (vòng 27). Chủ đã duyệt bỏ `@Immutable`, với điều kiện đo lại Compose.

`ClimateState`, `encodeClimate` và `decodeClimate` chuyển nguyên văn sang `domain/Climate.kt`, bỏ `@Immutable`. `CarSignals.kt` không còn import Compose nào. Định dạng cache không đổi.

| File main | Thêm | Xóa |
|---|---:|---:|
| domain/Climate.kt | 38 | 0 |
| CarSignals.kt | 3 | 39 |
| CanAccessibilityService.kt, CarProbe.kt | 2 | 0 |
| ui/HomeScreen.kt, ui/HomeUiState.kt, ui/HomeViewModel.kt | 3 | 3 |
| **Tổng** | **46** | **42** |

## Số đo Compose

Đo hai lần bằng `:app:compileReleaseKotlin --rerun`:

| Chỉ số | vòng 27 | chỉ bỏ `@Immutable` | có thêm dòng cấu hình |
|---|---:|---:|---:|
| Composable restartable / skippable | 96 / 96 | 96 / 96 | 96 / 96 |
| Tham số stable / unstable | 438 / 2 | 438 / 2 | 438 / 2 |
| Class stable / unstable / runtime | 147 / 108 / 24 | **146 / 108 / 25** | 147 / 108 / 24 |

Khi chỉ bỏ `@Immutable`, `ClimateState` vẫn stable nhưng `AccessibilityCanReading` chứa nó chuyển từ stable sang runtime. Không trả lại `@Immutable` được trong domain vì `DomainImportsTest` cấm import `androidx`. Thay vào đó khai báo `ClimateState` trong `app/compose-stability.conf`, đúng cách repo đã dùng cho `CarModel` và `SideRiskSummary`. Sau đó mọi chỉ số bằng vòng 27, `app-composables.txt` và `.csv` giống hệt.

## Kết quả gate

Test JVM 564 (563 + 1), 0 lỗi. `DomainImportsTest` 4/4, `ThermalAdasPolicyTest` 4/4. Lint release app 0 lỗi, 70 cảnh báo, 4 gợi ý. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh. Không thêm test vì `ClimateCacheTest`, `CanSignalsLogicTest` và `CarProbeTest` đã phủ, chỉ đổi import.
