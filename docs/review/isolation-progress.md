# Kết quả cô lập nghiệp vụ, vòng 33 đến 47 (item 59)

Nhánh `refactor-r25-carsignals`, từ `9b083f3` đến `f824e09`. Kế hoạch ở `isolation-plan.md`. Chưa push.

## Kết luận

- Xong cả 4 nhóm A, B, C, D. Bản cuối `f824e09`, versionCode 361: 645 unit test, 0 lỗi; lintRelease 0 lỗi.
- Trên emulator, không thấy khác biệt hành vi nào so với v254. **Chưa thử trên xe.**
- Một lỗi do refactor gây ra đã bị chặn trước khi giao: `REVSTATUS` chuyển sang Flow làm camera lùi không tự đóng khi rời R. Xem mục "Lỗi đã gặp".
- Ba chỉ tiêu không đạt: `CarSignals.kt` còn 175 dòng (đích dưới 120), `Vf3UsbCan.kt` còn 620 (đích khoảng 550), và một quy tắc tốc độ còn nằm ngoài `domain/speed`.

## Chỉ số mục 6 của kế hoạch

| Tiêu chí | Vòng 32 | Đích | Nay |
|---|---:|---:|---:|
| File dùng `LiveCanBus` | 21 | 0 | 0, đã xóa lớp |
| Nơi khai báo khóa tốc độ của Settings | 3 | 2 | 2 (`data/speed`, `CarProbe`) |
| Quy tắc chọn tốc độ ngoài `domain/speed` | 5 | 0 | 1: "xe có đang chạy" (USB, rồi quãng GPS) còn ở `data/Address.kt:593`. Quy tắc khóa khi lái ở `domain/DrivingState.kt` |
| Nơi giữ và ghi trạng thái lùi | 3 | 1 | 1 (`data/gear/GearSource`) |
| `CarSignals.kt` | 419 | dưới 120 | 175 |
| `Vf3UsbCan.kt` | 741 | khoảng 550 | 620 |
| `MainActivity.kt` | 2 030 | khoảng 1 100 | 1 116 |
| `CarProbe.kt` | 1 397 | khoảng 700 | 756 |
| `data` import `detect` | 17 | 0 | 0 |
| `data` import gói gốc | 41 | 0, trừ `BuildConfig` | 3: `BuildConfig` 2 lần, `SKIN_ACTIVITIES` 1 lần |
| Import chéo nghiệp vụ | không đo | chỉ cặp khai báo | 4 cặp khai báo trong `BusinessIsolationTest` |

`BusinessIsolationTest` chặn các số này tăng lại. `CarPrefsRepository.kt` từ 1 212 còn 596 dòng.

**Compose** (báo cáo của trình biên dịch, đo ở từng commit): composable 96/96 skippable, tham số ổn định/không ổn định 438/2, không đổi từ đầu đến cuối. Số lớp unstable 112 lên 126 và runtime 25 lên 28 do có thêm lớp mới; không composable nào nhận chúng.

## Mốc máy ảo

Mỗi mốc so APK release với bản nền trên `za002_ref` riêng, chỉ đọc. APK nằm ở `C:/Users/Linh Ngo/za002-artifacts/<hash>/`.

| Sau vòng | Hash | versionCode | sha256 | Bản nền |
|---|---|---:|---|---|
| 39 (kèm v249) | cb90d18 | 280 | 89e7867e7f554352372dff2f12620eda4d66acfe40d482a4943249970c87d3a7 | v249 |
| 40 | 9eef44a | 288 | 696680b8d93361aa16f396de33387d57b7b738d7e6736b48eab5d1db5d48d384 | v249 |
| 42 | 35f8054 | 308 | 708b8a0f919558e4e4a35da434443faff4bf4d2c1bd62a68f66d44a32465d9a2 | v249 |
| 43 | b718232 | 327 | 32bfba8b75ae1110bf77c660b0306109394a74805386a40ee6da6bf9db1949e3 | v249 |
| 45 | 7cf885a | 336 | dbe72e06b7801a9d6f4b9406b97b32b5b13857b915d6a1281b9ae4ad87d15b3f | v249 |
| 45 (kèm v254), **đã giao** | 49e34bf | 341 | 8d67faaf0085b538cd0e12e44d48455100de892b67079c51602d05acb8fc696a | v254 |
| 47, **bản cuối** | f824e09 | 361 | d10469f4dd19972166d58a0c129f384c7fdb3896fc5f120019bed2cc73558b29 | v254 |

Kết quả chung của các mốc:

- Home, tín hiệu, sau khi rời R, đóng 360, lưới ứng dụng: 0 pixel khác ở mọi mốc. Cài đặt: 0 pixel, riêng mốc 45 khác 535 pixel ở vùng đồng hồ và thanh trạng thái, cây giao diện giống.
- Màn lùi và 360: cây giao diện giống hệt; pixel khác nằm ở ảnh camera giả, vốn luôn thay đổi.
- Khung ứng dụng mở lại đúng app sau khi khởi động lại. Mốc 39, 40, 42 và 49e34bf có ảnh khác nhiều vì app Đồng hồ vẽ chậm ở lần chạy đầu của phiên. Khi đảo thứ tự cài, các mốc 43, 45, 47 khác nhiều nhất 880 pixel ở thanh điều hướng.
- Từ mốc 40: 24 lần vào ra R mỗi bản, đếm từng loại dòng log camera. Không lệch. Riêng mốc 45 phải chạy lại vì lần đầu máy đang bận, và chính bản nền cũng hụt lượt.

**Cài đè, không gỡ app:** từ v249, v254 và v341 lên v361 đều thành công. 44/44 khóa cài đặt, quyền và vai trò Home còn nguyên, không crash.

**androidTest đã chạy trên emulator:**

| Test | Bản cuối | Bản nền |
|---|---|---|
| `HomeHandoffTest` (một Activity, một bộ đọc USB-CAN) | 3/3 | 3/3 |
| `BugSnapshotMediaTest` | đạt | đạt (báo cáo v254) |
| `CameraSignalScreenshotTest` | đạt | đạt |
| `FullscreenHomeOverlayTest` | đỏ 3/3 | v254 đỏ 3/3, cùng dòng |
| `StockReverseTest` (chạy ở vòng 40 và 42) | phần lùi qua, đỏ ở bước camera hông đè app khác | v249 đỏ cùng bước |

Hai test đỏ có từ trước, nhưng cũng có nghĩa là **emulator không chứng minh được** nút Về Home nổi trên app khác và camera hông trên app khác.

## Lỗi đã gặp

1. **Camera lùi không đóng khi rời R (vòng 40).** Gom `REVSTATUS` bằng `Dispatchers.Unconfined` làm người nghe bị xếp hàng, nên `MainActivity` đọc số cũ của ViewModel. 625 test vẫn xanh; so log trên emulator mới lộ: bản nền ghi `cam auto-360 close` 12 lần, bản lỗi 0 lần. Đã thêm `OnDeliveringThread` và một test: xanh với receiver cũ, đỏ với bản lỗi, xanh với bản sửa.
2. **Ba commit trung gian đỏ gate**, do import thiếu hoặc thừa và một androidTest còn gọi hàm đã chuyển. Đã sửa trong chính commit đó.
3. `ThermalAdasPolicyTest.monitorFallsBackToSysfs…` phụ thuộc thời gian, đỏ khi máy tải nặng ở `d0f0c27` và `7cf885a`, chạy lại thì xanh. Đây là test có sẵn, chưa sửa.
4. Lần so mốc 39 đầu tiên vô giá trị vì script không cài được APK. Đã sửa và chạy lại; script nay dừng nếu cài lỗi.

## Bản vá ghép vào giữa chừng

v246 (`7ce7b58`, `8836199`), v249 (`77e32cc`, `633b058`, `2ff75d3`), v254 (`f373cfd7`, `416827e6`, `a19c7565`, `7e5a45af`, `a61ef2f9`). Các tính chất phải giữ:

- Một Activity, một bộ đọc USB-CAN, chỉ người ghi cuối được xóa dữ liệu, stale ghi một lần mỗi lần đổi.
- Kẹp 2 m chỉ khi lùi, đọc cùng nguồn `GearSource`; rời R thì trả khung gốc; REAR chưa hiệu chuẩn hiện "?".
- Góc lái sống theo tiến trình, số dương cong trái, một xe một khung, giữ cảnh báo lùi, snapshot qua MediaStore. Gộp khung và giữ cảnh báo mới chỉ có unit test trên nhánh này.

## Còn giữ lại, có lý do

- `MainActivity.live`: tham chiếu tĩnh yếu tới Activity đang giữ ViewModel và lớp phủ. Phải có trước khi ViewModel nào được tạo, nên không đưa vào DI.
- `RearRange.latest`: chỉ để in ra SSH. `camMapLoadedOnce`: chỉ để ghi log một lần. Bốn biến `...ForTest`: chỉ test dùng.
- Chủ của pin, phanh tay, khí hậu sống theo `CarSignals` của ViewModel, không phải `@Singleton` như kế hoạch, vì vòng đời cũ là như vậy.
- Dòng `src` không có `ageMs`. `src reverse` ghi riêng với `src gear`.
- Đã bỏ `NormalizedRoi.writeTo` vì không ai gọi.

## Các điểm lệch chưa sửa

Item 69 đã sửa bốn điểm; bản `4b117ab`, versionCode 367, 651 unit test.

| Điểm | Trạng thái |
|---|---|
| TPMS chỉ biết R từ USB | Đã sửa, `675d8aa`: đọc `GearSource.reversing` |
| Xi nhan rất ngắn bị gộp | Đã sửa, `78c0148`: `TurnSignals.changes` xếp hàng mọi lần đổi, `CameraCoordinator` đọc hàng đó |
| `CarSignals.stop()` không xóa phanh tay | Đã sửa, `07969eb` |
| `SpeedHold` tính từ lần số đổi | Đã sửa, `6a752f6`: tính từ khung USB cuối. Tầng USB báo mất sau 5 giây, 5 giây đó nằm trong 10 giây |
| `ThermalAdasPolicyTest` chập chờn | Đã sửa, `4b117ab`: đồng hồ ảo |
| Camera lùi cần `MainActivity` còn sống | Chưa sửa. Nếu Activity chưa có, camera chờ tới khi tạo xong. Việc lớn, cần kế hoạch riêng |
| Mất sóng GPS khi không có tốc độ CAN | Đã sửa: số GPS tắt 10 giây sau lần nhận cuối. Yêu cầu GPS bỏ lọc 0,1 m, vì có lọc thì xe đứng yên cũng im như mất sóng. Khóa khi lái không đọc GPS nên không đổi; cảnh báo quá tốc độ dựa vào số đang hiện nên tắt cùng số |

## Done means của item 59

| Mục | Trạng thái |
|---|---|
| Không còn singleton tĩnh thay cho DI | Đạt. `AppLog.shared` và các biến tương tự đã hết; phần giữ lại ở mục trên |
| Tầng domain/data/ui rõ, có test JVM | Đạt. `domain` không import Android hay tầng khác, `data` không import `detect`; có test chặn |
| CAN/GPS callback thành Flow, có test | Đạt cho AIDL, broadcast khí hậu, phanh tay, `REVSTATUS` và GPS. USB-CAN vẫn là luồng đọc cổng nối tiếp, phát ra `StateFlow` |
| Đo Compose trước và sau | Đạt, bằng báo cáo trình biên dịch. Chưa đo thời gian vẽ khung trên xe |
| Mỗi vòng build và test xanh, lint 0 lỗi | Đạt ở từng commit |
| Giao diện emulator không đổi | Đạt với các màn đã so |

## Thử trên xe

Muốn lùi thì build lại từ commit ở cột cuối. Commit càng cũ càng mất các bản vá ghép sau nó (v246, v249, v254). Android không cho cài đè versionCode thấp hơn, nên lùi phải gỡ app; hãy xuất cài đặt trước.

| Khu vực | Cách thử | Log cần xem | Lùi về |
|---|---|---|---|
| Lùi | Vào ra R 5 lần, có lần thật nhanh | `src reverse`, `cam auto-360 angle=REAR`, `cam auto-360 close` | cb90d18 |
| Camera hông, 360, app 360 gốc | Xi nhan từng bên, đèn khẩn cấp, mở app 360 gốc, thử cả khi app khác đang mở | `cam turn`, `cam overlay apply` | 85a5adf |
| Tốc độ, khóa khi lái | Chạy, dừng, để USB-CAN mất rồi có lại | `src speed` | 011e6be |
| Khí hậu, pin, phanh tay | Đổi nhiệt độ, quạt, kéo và nhả phanh tay | `src climate`, `src battery`, `src parking` | 9b083f3 |
| Cài đặt | Đối chiếu biển số, màu, hiệu chỉnh camera sau khi cài đè | không có log riêng | 35f8054 |
| Khung ứng dụng, về Home | Mở, đổi, phóng to, đóng, khởi động lại xe, nút Về Home nổi | `pane launch`, `pane auto-restore`, `boot-guard` | b718232 |
| Quay, chụp màn hình, mở cài đặt hệ thống | Từng nút trong trung tâm hoạt động | `pane launch` | 49e34bf |
| Góc lái, cảnh báo lùi (v254) | Theo báo cáo a61ef2f | `steer`, `rear R`, `cam rear-warn` | không lùi |

## Commit

Cột Test là số unit test xanh ở commit đó. Giới hạn 150 dòng main bị vượt ở `0b2cc2b` (155, tách nữa thì hai nơi cùng ghi khí hậu) và hai commit v254 mang nguyên từ nhánh khác.

| Vòng | Commit | Nội dung | Dòng main | Test |
|---|---|---|---:|---:|
| 33 | 9813081 | Log every change of source and pin the isolation debt | 31 | 595 |
| 34 | 495f4b4 | Move the vendor binder guards out of CarProbe | 150 | 595 |
| 34 | 3c068ae | Move the process gid check next to the binder guards | 58 | 595 |
| 34 | 9986ea1 | Give the MCU battery link its own class | 150 | 595 |
| 34 | 111a1cb | Let BatterySource own the battery percent | 113 | 595 |
| 35 | f98a1ff | Pin which source every vehicle tile shows | 0 | 597 |
| 35 | 29b66d3 | Give the parking brake one owner and log its source | 142 | 597 |
| 36 | 86fb292 | Put the climate rules in domain/climate | 147 | 597 (chạy lại test nhiệt) |
| 36 | 0b2cc2b | Give the climate state one owner | 155 | 597 |
| 36 | a3720a5 | Move the AutoCan link and broadcast fields to data/climate | 42 | 597 |
| 36 | 556b774 | Handle AutoCan frames inside the climate owner | 149 | 597 |
| 36 | d0f0c27 | Log which source the climate tile shows | 59 | 597 |
| v246 | fc55b5e | fix(home): run one launcher activity and one USB-CAN reader | 121 | 600 |
| v246 | d31f625 | fix(ssh): list and read published files through MediaStore | 98 | 601 |
| 37 | 3099ece | Pin a whole air-scan run | 0 | 604 |
| 37 | 011e6be | Run the air-scan on flows in the diagnostics area | 122 | 604 |
| 38 | 9730ac1 | Name the speed rules and drop the two copies in ADAS | 121 | 607 |
| 38 | ff1679e | Move the tile speed out of the ViewModel | 133 | 609 |
| 39 | 1f2bcc3 | Pin the order one USB frame writes in | 0 | 610 |
| 39 | 8f5213b | Give USB speed and turn signals their own owners | 74 | 610 |
| 39 | d1b2c55 | Give the driving lock its own owner | 104 | 610 |
| 39 | 0ac3363 | Give the lane and radar inputs their own owner | 103 | 610 |
| v249 | a589907 | Record rear detector geometry and bound uncalibrated rear reports after tracking | 54 | 613 |
| v249 | 3ebe227 | Hide unmeasured rear metres in summaries and collect six tape samples over SSH | 11 | 613 |
| v249 | cb90d18 | Cap uncalibrated rear distance only while reversing and show ? on every rear label | 75 | 617 |
| 40 | de7d7eb | Pin every path of the reverse signal | 0 | 623 |
| 40 | 9ce5c9c | Give gear and reverse one writer | 94 | 624 |
| 40 | b778ad7 | Read reverse from the gear owner in MainActivity and the bubble | 102 | 624 |
| 40 | bcd4e98 | Read reverse from the gear owner in the camera and diagnostics code | 65 | 624 |
| 40 | 940ba19 | Replace the shared bus with a router to the owners | 142 | 624 |
| 40 | 8c6f109 | Route each USB frame in one place | 110 | 624 |
| 40 | eeb860c | Pin that a reverse change reaches derived state before its readers | 0 | 625 |
| 40 | 9eef44a | Receive REVSTATUS through a flow | 59 | 626 |
| 41 | ceecd93 | Move the camera angle to domain/camera | 70 | 626 |
| 41 | 5af9bda | Move the camera layout enums to domain/camera | 130 | 626 |
| 41 | 29bed60 | Move the camera crop types to domain/camera | 114 | 626 |
| 41 | 2326eba | Move the camera map to domain/camera | 113 | 626 |
| 41 | 440b591 | Move the quad codec to domain/camera | 97 | 626 |
| 41 | 6f9e174 | Move the body line to domain/camera | 114 | 626 |
| 41 | abf44c9 | Move the camera tuning values to domain/camera | 125 | 626 |
| 41 | 85a5adf | Pin every saved setting, its key and its format | 0 | 627 |
| 42 | 0ea33da | Start a camera coordinator with the last seen signals | 82 | 627 |
| 42 | 9449a10 | Keep the camera surface state in the coordinator | 118 | 627 |
| 42 | 62fef88 | Decide on turn signals and hazard in the coordinator | 135 | 627 |
| 42 | 61f587f | Split the camera demand from the overlay update | 71 | 627 |
| 42 | f009d39 | Show and hide camera overlays from the coordinator | 131 | 627 |
| 42 | 4f92b75 | Open, switch and close the full screen in the coordinator | 106 | 627 |
| 42 | 6641eb3 | Move the turn-camera trial to the coordinator | 77 | 627 |
| 42 | 8182ec8 | Keep the stock 360 handover state in the coordinator | 40 | 627 |
| 42 | 83e7470 | Hand over to the stock 360 app from the coordinator | 132 | 627 |
| 42 | 058e02b | Follow reverse and signals from the coordinator | 145 | 627 |
| 42 | f07a0a6 | Move the side view enum to domain/camera | 69 | 627 |
| 42 | 35f8054 | Decide the camera surface with a pure rule | 83 | 630 |
| 43 | 5296257 | Store camera view settings in data/camera | 101 | 630 |
| 43 | c59c9d2 | Store the camera map in data/camera | 132 | 630 |
| 43 | 57d7860 | Store tile calibration in data/camera | 130 | 630 |
| 43 | 9247ad9 | Move the legacy camera keys to data/camera | 130 | 630 |
| 43 | e013a6e | Move the camera migrations to data/camera | 120 | 630 |
| 43 | 9b97b17 | Give the settings store its own file | 58 | 630 |
| 43 | 0a094ad | Store the 360 switches in data/camera | 109 | 630 |
| 43 | f049357 | Move the pane slot types to domain/pane | 117 | 630 |
| 43 | b0591cb | Move the fullscreen package lists to domain/pane | 79 | 630 |
| 43 | c001b8c | Move the fullscreen rules to domain/pane | 90 | 630 |
| 43 | 406f6a5 | Move the quick slots to domain/quickapps | 145 | 630 |
| 43 | 4c4e549 | Move the quick app config to domain/quickapps | 131 | 630 |
| 43 | 15e17f5 | Move the imported model rules to domain/carmodel | 27 | 630 |
| 43 | be4b046 | Store floating panes in data/pane | 140 | 630 |
| 43 | 443d215 | Move the pane writes to data/pane | 141 | 630 |
| 43 | ab0b506 | Store quick apps in data/quickapps | 142 | 630 |
| 43 | 93fc818 | Move settings export to its own file | 119 | 630 |
| 43 | 406d120 | Move settings import to its own file | 92 | 630 |
| 43 | b718232 | Move imported car pictures to data/carmodel | 150 | 630 |
| 44 | 71a5e6b | Start a pane controller with the app launch itself | 122 | 630 |
| 44 | 91734c7 | Open apps full screen from the pane controller | 149 | 630 |
| 44 | b7e0c3c | Launch floating panes from the pane controller | 134 | 630 |
| 44 | 06e2333 | Close, swap and expand panes in the pane controller | 126 | 630 |
| 44 | 459beb1 | Launch quick slots from the pane controller | 143 | 630 |
| 44 | 195a22b | Keep the pane restore state in the pane controller | 73 | 630 |
| 44 | 80dc493 | Restore panes from the pane controller | 102 | 630 |
| 45 | 22fa2e1 | Return Home through its own class | 77 | 630 |
| 45 | 7cf885a | Keep the default-Home role in its own class | 79 | 630 (chạy lại test nhiệt) |
| v254 | 3f1d37b | fix(camera): bend reverse guides the way the wheel turns | 11 | 630 |
| v254 | 0df4c47 | fix(camera): keep the last steering angle through reverse changes and bad packets | 133 | 632 |
| v254 | 0958a22 | fix(adas): show one box and one class per vehicle | 79 | 637 |
| v254 | 01521eb | fix(adas): keep and show the rear warning when a car fills the reverse view | 196 | 644 |
| v254 | 49e34bf | fix(ssh): publish bug snapshots through MediaStore | 186 | 645 |
| 46 | 9ea4679 | Start the screen tools service from its own launcher | 87 | 645 |
| 46 | fa0b3d8 | Ask for screen capture consent in the screen tools launcher | 71 | 645 |
| 46 | 600a383 | Open system settings through one class | 90 | 645 |
| 46 | 37e70d5 | Open car and time settings through the same class | 75 | 645 |
| 46 | d9a89de | Open the calendar and permission screens through the same class | 84 | 645 |
| 46 | 5d4b112 | Open notifications from the pane controller | 116 | 645 |
| 47 | 1088649 | Move the pane tap and open logs to domain/pane | 58 | 645 |
| 47 | c72cd0c | Move the pane launch logs to domain/pane | 58 | 645 |
| 47 | c33583e | Move the forecast logs to domain/weather | 83 | 645 |
| 47 | be7e59e | Classify forecast failures in domain/weather | 73 | 645 |
| 47 | 2176fd4 | Move the network logs to domain/network | 144 | 645 |
| 47 | 8fb18c7 | Move the network diagnosis to data/network | 144 | 645 |
| 47 | a805f97 | Move the second network diagnosis to data/network | 134 | 645 |
| 47 | 1cc2876 | Probe forecast transports from data/weather | 105 | 645 |
| 47 | 77f8611 | Ask for a working network from data/network | 127 | 645 |
| 47 | 74bfaa0 | Move the AIDL answer logs next to the binder guards | 100 | 645 |
| 47 | 77b4120 | Move the vendor proxy lookup next to the binder guards | 42 | 645 |
| 47 | e9cf562 | Inspect vendor binders from data | 135 | 645 |
| 47 | f1f7124 | Choose the stock 360 screen in the app grid | 20 | 645 |
| 47 | f824e09 | Open the vendor climate screen from data/climate | 44 | 645 |
