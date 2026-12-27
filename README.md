# za002-launcher

**Development contract:** [AGENTS.md](AGENTS.md) and [shift-left quality gate](docs/engineering/quality-gate.md) are mandatory for coding agents and reviewers. [Pinned official Android skills](docs/engineering/skills.md) are project tooling, not APK dependencies.

Launcher riêng cho màn TMAS ZA002 (1600x720, mdpi, landscape), UI bằng Jetpack Compose.

Home dựng lại đúng layout của skin **đang chạy** trên máy: `com.hcn.auto.theme.sa205`
(`persist.sys.launcher.theme.pkg`), `MainLayout.getLayoutResId()` = `R.layout.layout_main`.
Bản đo + dimens + art giải mã nằm trong `docs/sa205-theme-reference/`.

Nguồn số liệu xe (tốc độ, số, điều hoà, pin) và lý do các ô còn `—`: `docs/vehicle-signals.md`.
Nhúng app vào pane (ActivityView và giới hạn quyền của app thường): `docs/app-pane.md`.

Màn là mdpi 1600x720 nên số đo trong dimens dùng thẳng làm `dp` (1:1), không nhân scale;
kích thước panel đọc từ `windowManager.defaultDisplay.getRealMetrics`.

Bảy vùng, toạ độ tuyệt đối (px = dp trên panel này):

| vùng | x, y | kích thước | art |
|---|---|---|---|
| time | 27, 90 | 754x100 | `sa205_time_bg_n` |
| media | 27, 214 | 754x128 | `sa205_media_bg_n` |
| logo | 27, 366 | 754x128 | `sa205_logo_bg_n` |
| navi | 873, 90 | 700x404 | `sa205_navi_bg_n` |
| app strip | 27, 518 | 1278x170 | `sa205_apps_bg` |
| all-apps | 1162, 518 | 103x170 | `sa205_icon_apps_n` + nhãn |
| switch | 1473, 518 | 100x60 | `sa205_switch_off/on` + "Window" |

Toàn bộ icon/nền là PNG gốc của skin (`app/src/main/res/drawable-nodpi/`), không vẽ lại.

Hành vi:

- Hàng app = **7 slot cố định** (157 wide, icon 90 + tên 24sp), lưu trong
  `SharedPreferences("app_list")` đúng như `SPUtils("app_list")` của skin. Mặc định là 7
  component trong `AppCard`; slot nào chưa cài thì hiện `icon_background_o`.
- Chạm slot = mở app. **Giữ** slot = danh sách chọn app đã cài (1 lựa chọn) để gán lại.
  Gỡ package thì slot tự trống (`ACTION_PACKAGE_REMOVED`).
- Nút all-apps = danh sách app đã cài để mở nhanh (không phải lưới, skin không có lưới).
- Nút media phát `KEYCODE_MEDIA_*` qua `AudioManager.dispatchMediaKeyEvent`, nên điều khiển
  app đang chạy mà không cần đọc metadata. Title/artist/progress để `--` / 0 vì chưa nối
  media session của player vendor.
- Card navi: art + vùng freeform 586x323 mà skin đổ ảnh cửa sổ vào lúc chạy (APK không có
  ảnh tĩnh); chạm mở window picker (`sa205_pop_box_bg` + 3 nguồn navi/dvr/video).
- Switch "Window" chỉ đổi art off/on; chưa nối `FloatWindowManager` của vendor.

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

Compose BOM 2024.10.01, Kotlin 2.0.21, AGP 8.7.3. Màn hình phải để density mdpi (160);
nếu panel thật chạy density khác thì `dp` sẽ lệch, lúc đó phải nhân thêm hệ số.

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
