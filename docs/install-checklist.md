# Cài launcher ZA002 lên xe — checklist 12 mục

Một lượt, làm đúng thứ tự. Mọi lệnh chạy từ máy tính đã cắm vào cổng 4-pin của đầu
(SDK platform-tools có `adb`). APK dùng ở đây: `app/build/outputs/apk/debug/app-debug.apk`
(`applicationId=com.magicpro97.za002launcher`, versionCode 1, ký bằng debug key).
Màn hình unit: 1600x720 @ density 160.

## 1. Thay launcher gốc
```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell cmd package set-home-activity com.magicpro97.za002launcher/.MainActivity
adb shell input keyevent KEYCODE_HOME
```
Bấm Home phải ra launcher này, không ra ivicar. Nếu máy hỏi "chọn Home", chọn
"ZA002 Launcher" + "Luôn dùng".

## 2. Giữ nguyên package, keystore, uid
- `applicationId` là `com.magicpro97.za002launcher`; **không đổi tên package**, không
  thêm/bớt `sharedUserId` (manifest hiện tại không khai `sharedUserId`, giữ nguyên như vậy).
- APK cài đè phải cùng chữ ký với bản đang có trên xe: cả hai dùng debug keystore của
  máy build (`~/.android/debug.keystore`). Đổi keystore thì Android từ chối cài đè
  (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) — lúc đó phải gỡ app, và mọi
  `SharedPreferences` (màu xe, biển tên, widget) mất sạch, nên đừng đổi key.

## 3. Kiểm điều hòa đọc từ AutoCan
Bật điều hòa thật trên xe rồi xem panel giữa: nhiệt độ L/R, tốc độ gió, `AC`, hướng gió
(`Gió n`) phải khớp với màn hình điều hòa của xe. Nếu trống:
```sh
adb logcat -s Za002Car
```
Dòng log nói rõ "AutoCan missing" (app chưa cài) hay "installed but silent" (cài rồi mà
không trả callback).

## 4. Danh sách ứng dụng
Pane trái phải liệt kê đủ app đã cài, cuộn ngang theo trang (4x4 = 16 app/trang).
Bấm 1 app: app mở **trong pane** (ActivityView). Nếu máy từ chối, pane in đúng exception
+ chip `✕` thay vì mở toàn màn hình — chụp lại exception đó để báo.

## 5. Đổi màu xe
Bấm 5 chấm màu dưới hàng chip VF3/VF5/360: vàng → trắng → đen → đỏ → xanh. Xe ở pane
giữa phải đổi màu ngay, không giật, không cần khởi động lại. Chấm đang chọn có viền trắng.

## 6. Theme sáng / tối
```sh
adb shell cmd uimode night no    # sáng: card app list trắng, chữ đen
adb shell cmd uimode night yes   # tối: card app list = nền navy của launcher, chữ trắng
```
Đổi qua lại 2 lần, card app list phải đổi theo, chữ vẫn đọc được (đen trên trắng,
trắng trên navy).

## 7. Icon căn tâm
Ba đèn báo trong pane xe (phanh tay, cửa mở, dây an toàn) và icon quạt trong viên
điều hòa xanh phải nằm giữa chip, không lệch trái/phải. Nhìn thẳng, không nghiêng màn hình.

## 8. Lịch âm
Card lịch in ngày âm lịch dưới mỗi ngày dương; ngày mùng 1 âm in `1/tháng`. Đối chiếu
1 ngày với lịch âm bên ngoài (hôm nay, không phải ngày Tết) — sai thì ghi ngày đó lại.

## 9. Thời tiết
Card thời tiết phải hiện đúng thành phố đang đứng (Open-Meteo theo vị trí máy), không
phải số cũ trong cache. Lần đầu hỏi quyền vị trí → cho phép "Khi dùng ứng dụng".

## 10. Status bar ẩn
Thanh trạng thái Android không được hiện thường trực. Vuốt từ mép trên vẫn kéo ra được
(như thiết kế), vuốt lại thì ẩn đi. Mở app khác rồi quay về Home: vẫn phải ẩn.

## 11. Bong bóng 360
Chạm chip `360` để hiện/ẩn bong bóng. Kéo bong bóng tới 4 góc — không được ra ngoài
màn hình, thả ra là nhớ vị trí. Bấm bong bóng: mở `ivicar.cn.ivicaravm`; nếu xe không cài
app đó thì bong bóng tự ẩn.

## 13. Log tín hiệu xe (carprobe)
Mỗi 15 phút một file, ghi đủ mọi thứ launcher đọc được (Settings system/global/secure,
property, điều hòa, frame AutoCan):
```sh
adb pull /sdcard/Download/za002-log/     # bản mirror, không cần root
```
Trong app, file gốc nằm ở `files/logs/`. Mỗi file mở đầu bằng
`chunk begin version=... boot=...`; dòng `settings ns=... key=... value=...` là thay đổi,
`frame kind=byte|string len=... sinceMs=...` là frame AutoCan. File quá 30 ngày tự xoá.

### 13b. Lấy log chẩn đoán thời tiết / điều hòa / pane
Làm đúng trình tự này trên xe rồi gửi lại log, không cần adb:

1. Mở launcher (bấm Home), đợi card thời tiết vẽ xong.
2. Bật điện xe (IGN/ON) — để AutoCan đẩy frame CAN.
3. Mở rồi đóng cửa tài (và một cửa khác).
4. Bật/tắt điều hòa.
5. Đổi nhiệt độ (tăng rồi giảm).
6. Đổi tốc độ gió (qua lại 2 nấc).
7. Đổi hướng gió / đổi bản nhạc trên card Đài.
8. Bấm thử 1 app trong lưới (để ghi dòng `pane ...`) rồi bấm Home quay lại.
9. Đợi **ít nhất 2 phút**, sau đó lấy toàn bộ file:
```sh
adb pull /sdcard/Download/za002-log/     # hoặc copy bằng trình quản lý file
```
Gửi lại tất cả `*.log` vừa lấy. Các dòng cần có, theo thứ tự:
- `weather perm coarse=... fine=... providersAllowed=... locationEnabled=...`
- `fix gps|network|last ...` hoặc `no fix from ... within 6s` / `refused ...`
- `weather ok city=... temp=... source=... latencyMs=...` hoặc `weather failed <Exception>: <msg> url=...`
- `app net=wifi|mobile|none` và `app http status=... latencyMs=...` (hoặc `app http failed ...`)
- `air bound, callback registered` / `air no CanService on this build` / `air bind refused ...`,
  rồi `air first callback ac=... left=... right=... fan=... flow=...`
- `pane features freeform=... secondaryDisplays=... embed=...`, `pane tap <pkg>/<class> path=...`,
  `pane A stock bounds=...`, `pane bcast start|move`, `open <pkg>/<class> ... launch=ok`,
  `pane focus <from>=app|launcher` (app = pane đã lên), `pane nofocus try=1` nếu phải thử lại,
  và `pane bcast stop` khi bấm Home quay lại. Không còn nhánh nhảy sang toàn màn hình.
- `net api active=... caps=... bindok=...`, `net req onAvailable=<id>|onUnavailable`,
  `net info nets=... uidRxBytes=...`, `net settings restrict_network_type0=... net_uidfw=...
  mobile_data=... hcn_AirplaneMode=... data_saver_mode=...`, `weather via=ktor ok=<temp>`
  (hoặc `weather via=ktor failed ...`), và `http code=... bytes=... url=<host>` cho từng lần gọi mạng
- `can action bind ok descriptor=...`, `can cb bytes=... first=...`, `can decoder=<class>
  type=<can_type_settings>`, `can sys car_speed_value=...`, `can channels data=unavailable settings_speed=<v>` (retired debug data bind)
- khi 360 đang mở: `ovl perm=true`, `ovl add ok`, rồi mỗi phút `ovl draw objs=<n> lane=ok|off`; lúc
  tắt `ovl remove`. Nếu `ovl perm=false` thì cấp quyền "Hiển thị trên ứng dụng khác" cho launcher rồi
  khởi động lại app (chỉ hỏi một lần mỗi lần mở tiến trình).
- dải xa đổi theo tốc độ (Thông tư 31/2019 Điều 11): mỗi lần đổi dải một dòng
  `range speed=64 band=55 crop=261 zoom=1.15`; không có tốc độ thì `range speed=none band=55`; quá
  120 km/h thì thêm `range clamped=140`. `cap started ... detect max=50m model=ssd300` cho biết trần
  của model, và `detect frames=... objs=... lane=...` mỗi phút.

## 12. Nhớ lựa chọn sau khi reboot
Khởi động lại đầu (`adb reboot` rồi chờ lên), kiểm 5 thứ còn nguyên: màu xe đã chọn,
model VF3/VF5, biển tên (giữ biển để sửa: nhấn giữ), card Lịch/Đài đang ẩn hay hiện,
vị trí bong bóng 360.
