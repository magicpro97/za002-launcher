# za002-launcher

Launcher riêng cho màn TMAS ZA002 (Android 10, 1600x720, landscape).

Hai màn trong một Activity:

- **Home** (mặc định khi bấm Home): topbar giờ `HH:mm` + ngày tiếng Việt lấy
  từ hệ thống, 2 pill `Nhạc` / `4G` (không có nguồn thời tiết nên không có pill
  nhiệt độ). Lưới cố định 6 cột x 2 hàng = 12 ô đọc từ
  `app/src/main/assets/home.json` (`[{"package","activity","label"}]`, ô cuối
  `{"drawer": true, "label": "Tất cả"}` là nút mở app drawer, không phải app).
  Package chưa cài thì ô đó để trống, lưới không co lại.
- **Drawer** (bấm ô "Tất cả"): mọi app có `ACTION_MAIN` + `CATEGORY_LAUNCHER`,
  sắp theo tên bằng Collator tiếng Việt. BACK hoặc nút "‹ Quay lại" về Home.
- Dock phải 176dp tiêu đề `GHIM`: shortcut đọc từ `app/src/main/assets/pinned.json`
  (`[{"package": "...", "activity": "..."}]`, `activity` bỏ trống thì lấy launcher
  activity đầu tiên của package). Mục rỗng bị bỏ qua, package chưa cài thì ẩn im
  lặng. Cuối danh sách có ô viền đứt "＋ thêm ghim" (chỉ hiển thị).
- Ẩn app: `app/src/main/assets/hidden.json` (mảng tên package). Mặc định đã ẩn
  `com.hcn.autoradio` (FM).
- Chạm = mở app. Nhấn giữ chưa làm gì (v1 không quản lý app).

## Build

```sh
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Sửa `home.json` / `pinned.json` / `hidden.json` rồi build lại — chúng nhúng vào APK, không đọc
từ USB.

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
