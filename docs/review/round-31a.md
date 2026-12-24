# Vòng 31a • Vòng bind và thử lại AutoCan sang data

Nhánh `refactor-r25-carsignals`, nền `c1a904f` (vòng 30). Tách làm hai phần vì chuyển cả AIDL một lần sẽ quá 150 dòng.

`bind`, `unbind`, `retryLater` cùng trạng thái `bound`, `retryMs`, `service` chuyển nguyên văn từ `CarSignals.kt` sang lớp `AutoCanLink` trong `data/AutoCanLink.kt`. `ServiceConnection` và callback vẫn ở `CarSignals`, chưa đổi cách nhận.

| File main | Thêm | Xóa |
|---|---:|---:|
| data/AutoCanLink.kt | 78 | 0 |
| CarSignals.kt | 10 | 55 |
| **Tổng** | **88** | **55** |

`CarSignalsAidlTest` (9 test, đã xanh trên code trước vòng 30) xanh lại sau khi sửa: bind lại sau 1, 2, 4, 8, 16, 30, 30 giây, về 1 giây khi nối được, hủy bind trước khi bind lại, không bind lại sau `stop()`.

## Kết quả gate

Test JVM 584 (583 + 1), 0 lỗi. `DomainImportsTest` 4/4, `ThermalAdasPolicyTest` 4/4. Lint release app 0 lỗi, 70 cảnh báo, 4 gợi ý. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh. Compose: composable 96/96, tham số 438/2, class stable 147 và runtime 24 giữ nguyên. Class unstable 108 thành 109 vì có thêm lớp I/O `AutoCanLink`, không composable nào nhận lớp này.
