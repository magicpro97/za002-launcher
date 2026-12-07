# za002-launcher

Launcher riêng cho màn TMAS ZA002 (Android 10, 1600x720, landscape).

Home dựng lại đúng layout của theme hệ thống ZA01 (`com.hcn.auto.theme.za01`,
`res/layout/layout_main.xml` bản landscape). Bản giải mã + dimens nằm trong
`docs/za01-theme-reference/`; toạ độ trong `MainActivity.buildHome()` là pixel của bản
1280x720 nhân theo kích thước màn thật.

Ba dải từ trái sang phải:

- **Dock rail** (trái, cao hết màn dưới thanh trạng thái): `left_bg` + 4 nút —
  Cài đặt, Bản đồ, Ứng dụng, Mở rộng. Bấm "Mở rộng" đổi sang `leftopen_bg` với
  6 nút navi / camera hành trình / video / tốc độ / YouTube / thu gọn.
- **Giữa, trên**: card xe (`navi_bg_n` + `navi_speed_bg`): tốc độ, số P/R/N/D,
  `READY`, ODO. **Giữa, dưới**: card FM (`radio_bg_n`): tần số + prev/next.
- **Phải**: card media (`music_bg_n`): cover, tên bài, seekbar, prev/play/next.
  **Phải, dưới**: hàng app (`apps_bg`) — 7 app đầu + ô "tất cả".

Tất cả icon/nền là PNG gốc lấy từ theme ZA01 (`app/src/main/res/drawable-nodpi/`).

Hành vi:

- Chạm icon app = mở app. Ô cuối hàng app = overlay tìm kiếm + lưới 6 cột.
- Nút media phát `KEYCODE_MEDIA_*` qua `AudioManager.dispatchMediaKeyEvent`, nên
  điều khiển app đang chạy mà không cần đọc metadata.
- Ẩn app: `app/src/main/assets/hidden.json` (mảng tên package). Mặc định ẩn
  `com.hcn.autoradio` (FM).
- Thời tiết + tên thành phố: `LocationManager` (coarse) + open-meteo, không cần API key.

## Dữ liệu xe

`VehicleDataSource` là điểm nối duy nhất. `AndroidVehicleDataSource` hiện trả toàn
`null` vì CAN bus thuộc vendor stack (launcher gốc chạy `uid.system`), nên UI hiện
`--` chứ không bịa số. Thay class đó bằng reader thật (SDK vendor, binder ICU, hoặc
`CarPropertyManager` sau khi có quyền `android.car`) là xong, không phải sửa UI.

## Build

```sh
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Sửa `hidden.json` rồi build lại — file nhúng vào APK, không đọc từ USB.

## Cài lên màn hình từ USB

1. Copy `app-debug.apk` vào gốc USB (FAT32).
2. Cắm USB vào ZA002, mở ứng dụng file manager của máy, chọn file APK.
3. Android sẽ hỏi quyền "Install unknown apps" cho file manager — bật rồi cài.
4. Sau khi cài, app xuất hiện trong lưới của launcher mặc định (ivicar). Mở nó.

Nếu muốn ZA002 tự chọn launcher này làm home: bấm Home sau khi cài, chọn
"ZA002 Launcher" → "Always". Nếu máy không hỏi, vào Settings → Apps → Default apps
→ Home app.

## Hai điểm không kiểm chứng được từ xa

**(a) Vendor Settings có cho cài APK ngoài nguồn không?**
Không xác nhận được: không có adb và không đọc được Settings của máy từ đây.
Android 10 luôn có màn hình "Install unknown apps" (`Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES`)
và app file manager mặc định thường được cấp quyền đó; nhưng ivicar chạy
`sharedUserId=android.uid.system` nên có thể nó đã thay Settings bằng bản khoá.
Cách kiểm tra trên máy: mở file APK từ USB. Nếu hiện hộp thoại cài đặt bình
thường thì OK. Nếu báo bị chặn/không có tuỳ chọn: thử Settings → Security, hoặc
Settings → Apps → Special access → Install unknown apps. Khi có cáp USB-A↔A thì
đường chắc chắn hơn là `adb install app-debug.apk`.

**(b) Bấm Home có hiện chooser chọn launcher này không?**
Không xác nhận được từ xa. Về mặt Android: app có intent-filter `HOME`+`DEFAULT`
nên hệ thống phải liệt kê nó trong danh sách home app và hiện chooser khi bấm Home,
trừ khi nhà sản xuất đã ép cứng default home (một số firmware xe làm vậy, hoặc đặt
`config_defaultHome` / tắt chooser). Kiểm tra trên máy: bấm Home — nếu có hộp chọn
thì chọn "Always". Nếu không hiện, vào Settings → Apps → Default apps → Home app;
nếu mục đó bị khoá thì launcher này chỉ dùng được như app thường, mở từ lưới.
Có adb thì chắc chắn đặt được:
`adb shell cmd package set-home-activity com.magicpro97.za002launcher/.MainActivity`.

## Giới hạn đã biết

- Không có multi-window/PiP trên máy nên không chia đôi màn hình hai app bất kỳ.
- Không đụng `/system`, không đóng gói lại APK vendor, không camera-360/CAN bus.
