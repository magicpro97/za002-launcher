# Vòng 30 • Broadcast khí hậu và phanh tay thành Flow

Nhánh `refactor-r25-carsignals`, nền `412adfd` (vòng 29).

| File main | Thêm | Xóa | Nội dung |
|---|---:|---:|---|
| data/BroadcastFlow.kt | 26 | 0 | `Context.broadcastFlow`, dựng trên `listenerFlow` |
| CarSignals.kt | 28 | 39 | Bỏ `BroadcastReceiver`, thu Flow và gọi cùng phần xử lý cũ |
| **Tổng** | **54** | **39** | |

Các điểm giữ nguyên:

- Receiver đăng ký trên HandlerThread, nhận sự kiện trên luồng chính như trước.
- Flow thu bằng `Dispatchers.Unconfined`: sự kiện được xử lý ngay trên luồng gọi `onReceive`, xong rồi `onReceive` mới trả về.
- Buffer không giới hạn, không conflate, không debounce. `callbackFlow` mặc định bỏ sự kiện khi đầy 64, nên phải đặt rõ.
- Đăng ký lỗi vẫn ghi cùng dòng probe và được thử lại ở lần `start()` sau.
- Hủy đăng ký chạy trên HandlerThread, đúng một lần.

Một khác biệt hẹp: nếu broadcast tới đúng lúc `registerReceiver` vừa xong mà Flow chưa kịp chờ, sự kiện nằm trong buffer và được HandlerThread xử lý ngay sau đó, thay vì luồng chính. Sự kiện không mất và các biến nhận giá trị đều an toàn đa luồng.

## Test khóa hành vi

`CarSignalsBroadcastTest` (5 test) và `CarSignalsAidlTest` (9 test, dùng cho vòng 31) xanh trên code cũ `412adfd` trước khi sửa, rồi xanh lại sau khi sửa. Test loạt 1 000 sự kiện kiểm từng giá trị ngay khi `onReceive` trả về, đúng thứ tự, đúng luồng. Thử đổi `Unconfined` thành `Default` thì cả 5 test đỏ.

## Ngoài phạm vi

Receiver `REVSTATUS` trong `Za002App` (số R từ MCU) chưa đổi. Nó không thuộc `CarSignals`, gọi thẳng `LiveCanBus.setMcuReverse` trên luồng chính và kích hoạt camera lùi.

## Kết quả gate

Test JVM 584 (583 + 1), 0 lỗi. `DomainImportsTest` 4/4, `ThermalAdasPolicyTest` 4/4. Lint release app 0 lỗi, 70 cảnh báo, 4 gợi ý. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh. Compose: bằng vòng 29, composable 96/96, tham số 438/2, class 147/108/24.
