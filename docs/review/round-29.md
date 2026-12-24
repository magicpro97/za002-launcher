# Vòng 29 • GPS và quyền vị trí sang data, quy tắc poll thành hàm thuần

Nhánh `refactor-r25-carsignals`, nền `86496eb` (vòng 28).

| File main | Thêm | Xóa | Nội dung |
|---|---:|---:|---|
| data/GpsSpeed.kt | 47 | 0 | `gpsSpeed`, `hasFineLocation`, `hasCoarseLocation` và 2 khóa đơn vị, nguyên văn |
| domain/CarSignalValues.kt | 6 | 0 | `batteryReading` (Settings, MCU, trợ năng), `mirrorPollMs` (1 giây, hoặc 2 giây khi có USB) |
| CarSignals.kt | 5 | 51 | Gọi các hàm trên |
| MainActivity.kt, WeatherRepository.kt, AppModule.kt | 3 | 3 | Chỉ import. `WeatherRepository` không còn import quyền vị trí từ gói gốc |
| **Tổng** | **61** | **54** | |

Xóa `speedFrom` vì không nơi nào gọi. Vòng lặp poll vẫn chạy trên HandlerThread như cũ, cùng nhịp và cùng thứ tự đọc.

## Test khóa hành vi

`CarSignalsPollTest` chạy chính lớp `CarSignals` với Handler có đồng hồ ảo. Sáu test này xanh trên code cũ `86496eb` trước khi sửa, rồi xanh lại sau khi sửa:

- Tốc độ và số đọc đúng nhịp 1 giây, không sớm hơn 1 ms. CAN mất thì trả null để GPS thay.
- Số R từ Settings bật `reversing`, kể cả khi USB đang có dữ liệu. Khi có USB, nhịp là 2 giây và không đọc tốc độ, pin.
- Pin ưu tiên Settings, rồi MCU, rồi trợ năng. Giá trị ngoài 0 đến 100 bị bỏ.
- MCU từ chối quyền thì hỏi lại lần sau. MCU lỗi giao dịch thì bỏ hẳn binder đó.
- Khí hậu từ trợ năng chỉ điền thêm và được lưu cache.
- `stop()` dừng poll và xóa số đọc.

Phần đã có test từ trước và không sửa: ưu tiên CAN rồi GPS, giữ số 10 giây (`ModelImportTest`), hạn 5 giây của USB (`Vf3UsbCanTest`, `DrivingStateTest`), hủy listener GPS đúng một lần (`ListenerFlowTest`), số R và xi nhan (`HiltSingletonsTest`, `TurnSignalCameraControllerTest`).

`src/test/java/android` có 5 lớp giả nhỏ (Handler, Bundle, Intent, Settings, PackageManager) thay stub rỗng của android.jar. Handler giả không làm gì khi test không bật đồng hồ, giống stub. 564 test cũ vẫn xanh với các lớp này.

Chưa có test JVM gọi `gpsSpeed` thật, vì `Context.getSystemService(Class)` là hàm final trong stub. Đường GPS thật được kiểm trên emulator ở báo cáo vòng cuối.

## Kết quả gate

Test JVM 570 (569 + 1), 0 lỗi. `DomainImportsTest` 4/4, `ThermalAdasPolicyTest` 4/4. Lint release app 0 lỗi, 70 cảnh báo, 4 gợi ý. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh. Compose bằng vòng 28: composable 96/96, tham số 438/2, class 147/108/24.
