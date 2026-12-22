# Vòng 6 · item 59 · v204

Từ `03d746c` (v202), tách GPS và CAN thành hai commit. Gradle lấy versionCode từ số commit. Chỉ build APK release ở v204.

| Chỉ số trong app/src/main/java | v202 | v204 |
|---|---:|---:|
| Chỗ tạo LocationListenerCompat | 3 | 2 |
| Listener tự quản lý ngoài callbackFlow | 2 | 0 |
| Override onLocationChanged | 0 | 0 |
| Khối callbackFlow | 1 | 2 |
| Điểm tryEmit trong emitDecoded | 0 | 1 |

Address dùng chung một listener cho GPS (2 giây, 25 m) và mạng (5 giây, 40 m). Mỗi nguồn đăng ký độc lập. Khi dừng, hủy job để awaitClose gỡ listener. Giữ cách chọn vị trí gần nhất, xử lý onFix trên main và gpsSpeed riêng (1 giây, 0,1 m).

CAN phát Vf3CanFrame ngay khi giải mã thành công, trước bộ lọc. SharedFlow không replay, giữ tối đa tám khung chờ và bỏ khung cũ nhất khi đầy. Giữ nguyên parser, vòng đọc serial, LiveCanBus và StateFlow cho UI. Không thêm dependency hoặc interface.

Không sửa UI nên không chụp emulator. Bỏ qua kiểm tra biển 89 vì ảnh vòng 5 chụp trước khi Valhalla/TomTom trả giới hạn tốc độ theo vị trí, không phải hồi quy v202.

## Kiểm chứng

Đếm XML của app và autocan-sim sau `gradlew testDebugUnitTest lintDebug`. Mốc v202 theo round-5.md.

| Chỉ số | v202 | v204 |
|---|---:|---:|
| Test app / autocan-sim | 506 / 1 | 508 / 1 |
| Suite / tổng test | 77 / 507 | 77 / 509 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

Vf3UsbCanTest dùng cùng hàm tạo SharedFlow với production. Khi phát liền 10 khung, consumer chậm nhận đúng khung 3–10 theo thứ tự. Khi không có consumer, 1 000 lần tryEmit đều trả true, replayCache rỗng. XML ghi 2 ms cho toàn bộ test này. Không đặt ngưỡng thời gian cố định trong test để tránh phụ thuộc tải máy. Chưa thử GPS hoặc USB trên xe.

Vòng 7 nên dùng Macrobenchmark trong module baselineprofile để đo thời gian khung hình trước và sau tối ưu Compose trên cùng thiết bị và kịch bản.
