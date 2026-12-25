# Kế hoạch cô lập nghiệp vụ (item 59)

Số dòng dẫn trong tài liệu tính trên cây vòng 32. Đường dẫn bắt đầu từ `app/src/main/java/com/magicpro97/za002launcher/`. Tài liệu này chưa sửa code nào.

## Kết luận

Các vòng 23 đến 32 tách theo tầng nhưng chưa tách theo nghiệp vụ. Từ một triệu chứng trên xe vẫn chưa suy ra được file cần xem, vì ba lý do:

1. **Mỗi tín hiệu được chọn nguồn ở nhiều chỗ.** Tốc độ có 5 quy tắc chọn, rải ở 7 file.
2. **`LiveCanBus` là hộp chung.** Nó giữ trạng thái của số, tốc độ, xi nhan, làn, vật sát xe và trạng thái đỗ (`Vf3UsbCan.kt:67-147`). 21 file dùng nó.
3. **Log không ghi nguồn.** Dòng `cam turn ... gear=R` (`MainActivity.kt:1130`) không cho biết R đến từ USB, MCU hay Settings.

Đề nghị làm tín hiệu xe trước (nhóm A), rồi camera và khung ứng dụng trong `MainActivity` (B, C), cuối cùng là chẩn đoán (D). Trong nhóm A, số và lùi làm sau cùng.

## 1. Nghiệp vụ hiện nằm ở đâu

| Nghiệp vụ | Nguồn vào | Trạng thái đang ở | Ai đọc | Dính với |
|---|---|---|---|---|
| **Tốc độ** | USB frame, Settings `car_speed_value`, GPS | `CarSignals.kt:102`; `Vf3UsbCan.kt:104`; `ui/HomeViewModel.kt:149-160,483-514` | Home, bong bóng, ADAS, khóa khi lái, nhật ký chuyến, cảnh báo, biển tốc độ | Số, ADAS, GPS |
| **Số và lùi** | USB frame, Settings `key_can_gear`, broadcast `REVSTATUS` | `Vf3UsbCan.kt:110-126,150-157`; `CarSignals.kt:106`; `Za002App.kt:59-72` | 11 file, 44 chỗ đọc cờ lùi, riêng `MainActivity` 21 chỗ | Camera, ADAS, khung ứng dụng, boot, TPMS |
| **Trạng thái lái** (khóa khi chạy) | USB frame, tốc độ Settings, cờ lùi | `Vf3UsbCan.kt:77-95`; `domain/DrivingState.kt:22`; `CarSignals.kt:283` | Cài đặt, hiệu chỉnh camera, TripLog, VehicleAlertMonitor, Address | Tốc độ, số |
| **Khí hậu** | USB frame, AIDL AutoCan, broadcast `ACTION_AIR_INFO`, trợ năng, bộ nhớ đệm | `CarSignals.kt:94,143-181,203-211,286-303,383-393`; `CanAccessibilityService.kt:22` | Home, `CarProbe` | Pin (chung poll), chẩn đoán (`CarProbe.kt:318-361` chứa quy tắc đọc trường) |
| **Pin kéo** | USB frame, Settings `car_battery_volume`, MCU AIDL, trợ năng | `CarSignals.kt:98,182-200,312-343,361-382` | Home | Khí hậu, tốc độ (chung `readMirrors`) |
| **Ắc quy 12 V** | MCU, `BATTERY_CHANGED` | `activitycenter/VehicleHealthMonitor.kt:195` | Trung tâm hoạt động, TripLog, cảnh báo | Đã tách riêng, có ghi `source` |
| **Phanh tay** | USB frame, broadcast `PARKING` | `CarSignals.kt:110,212-219` | Home | Khí hậu (chung receiver) |
| **Xi nhan, cửa, đèn** | Chỉ USB frame | `Vf3UsbCan.kt:104-108`; `ui/HomeViewModel.kt:1140` | Camera hông, ADAS, thanh trạng thái | Camera (`MainActivity.kt:548-564`) |
| **Truyền USB-CAN** | Cổng nối tiếp | `Vf3UsbCan.kt:205-741` | Mọi tín hiệu trên | `emitDecoded` (`:633-697`) ghi thẳng cho 6 nghiệp vụ |
| **Camera** (chọn màn, 360, hông) | Số, xi nhan, cảnh báo nguy hiểm, chạm tay, app 360 gốc | `MainActivity.kt:161-180,515-564,1102-1393`; `detect/DetectGate.kt:142` | Lớp phủ, dịch vụ camera, Home | Số, xi nhan, khung ứng dụng, ADAS |
| **ADAS** | Khung camera, tốc độ, số, xi nhan | `detect/ScreenCaptureService.kt` 2 135 dòng, `detect/DetectGate.kt:244` | HUD, âm báo | Camera (chung service), tốc độ tự đọc Settings |
| **Khung ứng dụng** | Chạm tay, khôi phục sau boot | `MainActivity.kt:184-235,1427-1480,1728-1871,1974-1992`; `ui/HomeViewModel.kt:164-176,683,966`; `AppPane.kt` | Home | Số (không mở khung khi lùi), camera |
| **Màn hình chính, boot** | Vai trò HOME, broadcast ACC | `BootHomeGuard.kt`; `MainActivity.kt:917-968,1482-1503`; `FullscreenHomeOverlay.kt` | Khung ứng dụng | Số, camera |
| **Media** | MediaSession, thông báo | `MediaSession.kt:35,133` | Home | Trung tâm thông báo |
| **Địa chỉ, biển tốc độ, thời tiết** | GPS, mạng | `data/Address.kt`, `data/WeatherRepository.kt` | Home, thanh lái | Trạng thái lái (`data/Address.kt:593`), chẩn đoán (hàm log trong `CarProbe.kt:219-272`) |
| **Áp suất lốp** | BLE | `activitycenter/TpmsRepository.kt` 1 832 dòng | Trung tâm hoạt động, TripLog | Số (`:702`) |
| **Quay, chụp màn hình** | Nút trong trung tâm hoạt động | `activitycenter/ScreenToolsService.kt`; `MainActivity.kt:1652-1706` | Dọn dẹp hằng ngày | Đã tách trạng thái ở vòng 32 |
| **Chẩn đoán** | Mọi kênh của hãng | `CarProbe.kt` 1 397 dòng, `AirScan.kt`, `ProbeReceiver.kt`, `DiagnosticSsh.kt` | Log | `CarProbe` chỉ chạy ở bản debug (`ui/HomeViewModel.kt:135`) nhưng ghi ngược vào khí hậu (`CarProbe.kt:694,1098`) |
| **Cài đặt đã lưu** | DataStore | `data/CarPrefsRepository.kt` 1 212 dòng | Mọi nơi | Gộp khóa của camera, ADAS, khung ứng dụng, mẫu xe |

`AirScan` thuộc **chẩn đoán**: nó chỉ đếm sự kiện của các kênh khí hậu, không cấp số cho màn hình. `REVSTATUS` thuộc **số và lùi**, không thuộc `Za002App`.

## 2. Quy tắc chọn nguồn đang chạy

Phải giữ nguyên các quy tắc này khi tách. Đây là phần dễ làm hỏng nhất, vì nhìn qua thì tưởng trùng nhau.

**Tốc độ**

| Nơi dùng | Quy tắc hiện tại | File |
|---|---|---|
| Số giữa màn hình | USB, rồi Settings, rồi GPS, rồi giữ số cuối 10 giây | `ui/HomeViewModel.kt:498-513`, `domain/DrivingState.kt:38` |
| ADAS (2 chỗ lặp lại) | USB, rồi Settings. Không dùng GPS, không giữ số | `detect/ScreenCaptureService.kt:1278,1323-1327` và `:1892-1896` |
| Khóa khi lái | Số lớn hơn giữa USB thô và USB đã lọc trong 5 giây, rồi Settings | `Vf3UsbCan.kt:87-95`, `domain/DrivingState.kt:22` |
| Xe có đang chạy (biển tốc độ) | USB trong 5 giây, rồi quãng GPS | `data/Address.kt:593-603` |
| Nhật ký chuyến, cảnh báo | Chỉ USB | `activitycenter/TripLog.kt:238`, `activitycenter/VehicleAlertMonitor.kt:44` |

**Số và lùi**

| Nơi dùng | Quy tắc hiện tại | File |
|---|---|---|
| Cờ lùi, mở camera | `REVSTATUS` bật, hoặc số USB là R, hoặc không có số USB và Settings là R | `Vf3UsbCan.kt:150-157` |
| Vào R từ USB | Khung thô đầu tiên có R là bật ngay, không chờ lọc | `Vf3UsbCan.kt:643` |
| Rời R từ USB | Cần hai khung thô liên tiếp cùng số khác | `Vf3UsbCan.kt:652` |
| Chữ số trên Home | Cờ lùi thì R, rồi USB, rồi Settings | `ui/HomeViewModel.kt:231-239,1156` |
| Chữ số trên thanh lái | Như trên, nhưng USB cũ quá 5 giây thì hiện gạch | `ui/DrivingStatusBar.kt:75-81` |
| TPMS | Chỉ số USB | `activitycenter/TpmsRepository.kt:702` |

**Các tín hiệu khác**

- Pin: USB, Settings, MCU, trợ năng (`ui/HomeViewModel.kt:1153`, `domain/CarSignalValues.kt:48`).
- Phanh tay: USB, rồi broadcast (`ui/HomeViewModel.kt:1157`).
- Khí hậu: có USB thì AC, quạt, hướng gió lấy từ USB, nhiệt độ lấy từ nguồn dự phòng. Trong nguồn dự phòng, AIDL và broadcast thắng giá trị đọc thêm (`ui/HomeViewModel.kt:1140-1150`, `CarSignals.kt:286`).

**Điểm lệch tìm thấy, chưa sửa:**

1. TPMS không biết xe đang lùi khi R đến từ MCU hoặc Settings.
2. `CarSignals.stop()` xóa mọi giá trị trừ phanh tay (`CarSignals.kt:255-281`).
3. Xi nhan tới camera hông đi qua `StateFlow` ghép ở ViewModel (`MainActivity.kt:548`), nên trạng thái quá ngắn có thể bị gộp.
4. Camera lùi chỉ mở khi `MainActivity` đang tồn tại, vì nơi nghe cờ lùi là `MainActivity.kt:515`. R tới sớm hơn thì được giữ lại và camera mở khi Activity tạo xong.

## 3. Đích

Mỗi nghiệp vụ có đúng ba phần, cùng tên gói ở mỗi tầng:

| Phần | Chỗ | Việc |
|---|---|---|
| Quy tắc | `domain/<nghiệp vụ>/` | Hàm thuần: vào là các ứng viên, ra là giá trị và nguồn. Mỗi quy tắc ở mục 2 có tên riêng, ví dụ `displaySpeed`, `adasSpeed`, `lockSpeed` |
| Chủ | `data/<nghiệp vụ>/` | Một lớp `@Singleton` giữ `StateFlow`, đọc I/O, là nơi duy nhất được ghi |
| Người đọc | `ui`, `detect`, `activitycenter` | Chỉ đọc, không tự chọn nguồn |

Kiểu dùng chung duy nhất là `Reading<T>(value, source, atMs)` trong `domain/Reading.kt`. Không thêm interface (mỗi chủ chỉ có một bản cài đặt, test dùng Android giả đã có từ vòng 29). Không thêm module Gradle, vì test chặn import đã đủ và module sẽ làm chậm build.

**Log.** Khi nguồn đổi, chủ ghi đúng một dòng vào nhật ký sẵn có:

`src speed usb->gps value=35 ageMs=5010`

Nguồn không đổi thì không ghi, nên không tăng log theo nhịp khung. Riêng số và lùi ghi cả ba ứng viên: `src gear settings->mcu value=R usb=- settings=D mcu=true`.

**Từ triệu chứng tới file, sau khi xong:**

| Triệu chứng | Tìm trong log | Xem |
|---|---|---|
| Tốc độ sai hoặc đứng | `src speed` | nguồn đúng, giá trị sai: `data/speed`. Nguồn sai: `domain/speed` |
| Vào R không mở camera | `src gear`, rồi `cam decision` | không có dòng R: `data/gear`. Có R mà không mở: `domain/camera` |
| Khí hậu không đổi | `src climate`, `air ...` | `data/climate` |
| Khung ứng dụng không khôi phục | `restore pane` (đã có) | `pane` |

## 4. Thứ tự vòng

Mỗi dòng là một hoặc nhiều commit, mỗi commit tối đa 150 dòng main đếm cả thêm và xóa. Số dòng là ước tính từ độ dài đoạn cần chuyển.

### Nhóm A: tín hiệu xe

| Vòng | Việc | Commit | Dòng main | Rủi ro |
|---|---|---:|---:|---|
| 33 | `Reading`, ghi log khi đổi nguồn, `BusinessIsolationTest` | 1 | 60 | Thấp |
| 34 | Pin: kết nối MCU và chọn nguồn ra khỏi `CarSignals` | 2 | 200 | Thấp |
| 35 | Phanh tay: chủ riêng, gồm cả ưu tiên USB | 1 | 80 | Thấp |
| 36 | Khí hậu: quy tắc trường từ `CarProbe`, chủ riêng, `AutoCanLink` hết 8 import gói gốc | 4 | 430 | Vừa: thứ hạng nguồn, luồng Binder |
| 37 | `AirScan` sang Flow, vào gói chẩn đoán | 1 | 120 | Thấp |
| 38 | Tốc độ: 5 quy tắc có tên, bỏ 2 bản lặp trong ADAS, chuyển `observeSpeedSources` | 2 | 200 | Vừa: số giữa màn hình chủ đã xác nhận đúng |
| 39 | Xi nhan, cửa, đèn, làn, vật sát xe, trạng thái lái ra khỏi `LiveCanBus` | 3 | 320 | Vừa: khóa khi lái |
| 40 | Số và lùi | 5 | 400 | **Cao** |

Chi tiết vòng 40, tách nhỏ để lùi được từng bước:

- **40a** chỉ thêm test, không sửa main: bật, tắt, lặp lại, thiếu extra, tới ngay sau khi app khởi động, tới khi chưa có Activity, và mọi tổ hợp USB, Settings, MCU.
- **40b** chủ mới giữ `ReverseInputs`; `LiveCanBus.reversing` tạm gọi sang chủ mới nên 44 chỗ đọc chưa đổi.
- **40c, 40d** đổi chỗ đọc theo hai cụm: camera và ADAS, rồi phần còn lại. Sau đó xóa `LiveCanBus`.
- **40e** `REVSTATUS` sang Flow.

### Nhóm B: camera và cài đặt

| Vòng | Việc | Commit | Dòng main | Rủi ro |
|---|---|---:|---:|---|
| 41 | Kiểu dữ liệu camera sang `domain/camera`, `CarPrefsRepository` hết 17 import `detect` | 3 | 400 | Thấp: khóa đã lưu giữ nguyên, có test đọc dữ liệu cũ |
| 42 | Quyết định camera (`MainActivity.kt:1102-1393`) thành hàm thuần và một lớp điều phối | 5 | 650 | **Cao**: camera lùi, app 360 gốc |
| 43 | Tách `CarPrefsRepository` theo nghiệp vụ, vẫn một tệp DataStore | 4 | 550 | Vừa: mất cài đặt nếu sai khóa |

### Nhóm C: khung ứng dụng và phần còn lại của MainActivity

| Vòng | Việc | Commit | Dòng main | Rủi ro |
|---|---|---:|---:|---|
| 44 | Khung ứng dụng: mở, đổi, phóng to, khôi phục | 4 | 560 | Vừa: chạy trên màn hình thật khác emulator |
| 45 | Vai trò HOME và về Home | 1 | 150 | Vừa |
| 46 | Quay màn hình, quyền TPMS, mở thông báo | 3 | 360 | Thấp |

### Nhóm D: chẩn đoán

| Vòng | Việc | Commit | Dòng main | Rủi ro |
|---|---|---:|---:|---|
| 47 | Tách `CarProbe`: hàm log khung ứng dụng, mạng và thời tiết về nghiệp vụ của chúng; phần dò CAN ở lại | 5 | 700 | Thấp: lớp dò chỉ chạy bản debug, nhưng các hàm log và mạng chạy ở bản release |

Tổng 44 commit. Các commit vòng 28 đến 31b mất khoảng 12 đến 15 phút chạy mỗi commit, phần lớn là gate, nên toàn bộ cần khoảng 9 đến 11 giờ, chưa tính thời gian thử trên xe.

**Điểm dừng để thử trên xe:** sau vòng 39 (mọi tín hiệu trừ lùi), sau vòng 40 (lùi), sau vòng 42 (camera).

## 5. Test khóa hành vi

Cách làm giữ như vòng 29 đến 32: test chạy trên code cũ và phải xanh trước, rồi mới chuyển code.

| Nghiệp vụ | Đã có | Cần thêm trước khi sửa |
|---|---|---|
| Pin, khí hậu, phanh tay | `CarSignalsPollTest`, `CarSignalsBroadcastTest`, `CarSignalsAidlTest`, `VendorFlowTest` | Ghép với USB: `HomeUiStateTest` mới có vài trường hợp của `mergeVehicleWithUsb`, cần đủ tổ hợp |
| Tốc độ | `ModelImportTest` (giữ số), `DrivingStateTest` | Bảng cho cả 5 quy tắc, chuyển USB, Settings, GPS và ngược lại |
| Xi nhan | `TurnSignalCameraControllerTest` | Thứ tự ghi trong `emitDecoded` |
| Số và lùi | `HiltSingletonsTest`, `ReverseCameraTest` | Danh sách ở 40a |
| Camera | `CameraDemandTest`, `Stock360HandoverTest` | Chuỗi sự kiện của `evaluateTurnSignalOverlay` và `applyCameraOverlayVisibility`, hiện chỉ có androidTest gọi qua reflection, không chạy trong gate |
| Khung ứng dụng | `PaneModeTest`, `PaneLaunchAndImeTest`, `PersistenceAndRestoreTest` | Đổi, phóng to, đóng, khôi phục khi đang lùi |
| Cài đặt | `ReverseCameraTest` (một khóa) | Ảnh chụp toàn bộ khóa của v244, đọc lại đúng |

## 6. Đo thế nào là đã cô lập

`BusinessIsolationTest` chạy cùng gate. Nó chứa danh sách ngoại lệ hiện có và chỉ cho phép danh sách ngắn đi.

| Tiêu chí | Vòng 32 | Đích |
|---|---:|---:|
| File dùng `LiveCanBus` | 21 | 0, xóa lớp |
| File đọc khóa tốc độ của Settings | 3 (`CarSignals`, `ScreenCaptureService`, `CarProbe`) | 2, gồm `data/speed` và chẩn đoán |
| Quy tắc chọn tốc độ nằm ngoài `domain/speed` | 5 | 0 |
| Nơi ghi trạng thái lùi | 3 file | 1 |
| `CarSignals.kt` | 419 dòng, 5 nghiệp vụ | dưới 120 dòng, chỉ bật tắt và nhịp poll |
| `Vf3UsbCan.kt` | 741 dòng | khoảng 550, chỉ truyền USB |
| `MainActivity.kt` | 2 030 dòng | khoảng 1 100 |
| `CarProbe.kt` | 1 397 dòng | khoảng 700, chỉ dò CAN |
| `data` import `detect` | 17 | 0 |
| `data` import gói gốc | 41 | 0, trừ `BuildConfig` |
| Import chéo giữa hai nghiệp vụ | không đo được | chỉ các cặp khai báo sẵn, ví dụ camera đọc số |

`MainActivity` không xuống vài trăm dòng được trong kế hoạch này. Phần còn lại là `onCreate` nối giao diện (343 dòng, `:363-705`), vòng đời (209 dòng, `:707-915`), và các hợp đồng xin quyền phải đăng ký trong Activity.

Không nằm trong kế hoạch: `ui/CarStatusPane.kt` (2 838 dòng), `detect/CameraOverlayHost.kt` (1 867), `detect/ScreenCaptureService.kt` (2 135, trừ phần chọn tốc độ), `TpmsRepository.kt` (1 832). Mỗi file chỉ phục vụ một hoặc hai nghiệp vụ nên lỗi vẫn khoanh được. `ScreenCaptureService` gộp camera và ADAS, nên xét lại sau vòng 42.

`MainActivity` giữ một tham chiếu tĩnh có chủ đích là `companion live` (thêm ở v246): Activity mới phải tìm được Activity đang giữ ViewModel và lớp phủ trước khi tạo ViewModel của mình. Không xóa và không đưa vào DI. Kết quả thực hiện ở `isolation-progress.md`.

## 7. Cần chủ quyết

1. **Thứ tự.** Đề nghị A, B, C, D như trên. Nếu lỗi hay gặp nhất trên xe là camera thì có thể làm 41 và 42 ngay sau vòng 40, đúng như bảng.
2. **Bốn điểm lệch ở mục 2.** Đề nghị giữ nguyên trong lúc tách, rồi sửa từng điểm bằng commit riêng nếu chủ muốn. Điểm 1 (TPMS) và 3 (xi nhan bị gộp) có thể thấy được khi lái.
3. **`REVSTATUS` khi đăng ký lỗi (40e).** Hiện nay nếu Android từ chối đăng ký receiver, app dừng ngay lúc khởi động (`Za002App.kt:60`). `broadcastFlow` sẽ nuốt lỗi đó và app chạy tiếp mà không có R từ MCU. Đề nghị giữ cách cũ, tức vẫn để lỗi nổi lên. Đường nhận bình thường không đổi: receiver và Flow cùng chạy trên luồng chính trong `onCreate`, nên không có khoảng hở lúc khởi động như ở vòng 30.
4. **Dòng log `src ...`.** Đây là thay đổi duy nhất người dùng có thể thấy, chỉ nằm trong nhật ký.
