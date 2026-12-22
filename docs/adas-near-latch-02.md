# ADAS near range, phương án 2: side tile LARGE_UP 0,90 (thử chung với near latch)

Tiếp `docs/adas-near-latch.md`. Code commit `569be26` trên `876e729`. Cổng closing của near latch giữ nguyên.

## Thay đổi

- `domain/adas/Warning.kt`: thêm `SIDE_TILE_LARGE_UP_MAX = 0.90f`, kèm KDoc giải thích vì sao chọn 0,90 và `ponytail:` chờ clip đo thật.
- `detect/FrameDetector.kt`: luật upright LEFT/RIGHT chuyển thành hàm thuần `Warning.exceedsSideTile(tile)`. Box bị chặn khi phủ hơn 90% **một** tile 180×108, tức 17.496 px² (khoảng 30% khung). Trước đây ngưỡng là 55% tile (10.692 px²).
- Không đổi:
  - `MAX_BOX_AREA_FRAC = 0.55f` của khung (`LARGE` trong `boxReject`), `CURB`, `EDGE`;
  - FRONT và REAR (không có tile upright);
  - clamp 1,2 m, nhãn, `warnLevel`;
  - near latch, gồm cả cổng closing.
- Evidence của near latch vẫn là mọi box bị `LARGE` hoặc `CURB`, nên giờ chỉ còn box > 0,90 tile.

## Test

Không có test cũ nào chốt 0,55 cho tile bên: luật này trước nằm inline trong `detect()` nên không test được. Chỉ thêm, không sửa test cũ.

`WarningFilterTest.sideTileLargeUpAdmitsRealCarsUpToNinetyPercentOfTheTileAndKeepsTheFrameRule`:

- Hằng là 0,90 và 0,55; tile LEFT upright đúng 180×108.
- Hai box xe thật trong replay, 56% và 71% tile (17-08-05 LEFT f45 và 17-48-57 LEFT f25), qua `exceedsSideTile` và qua `boxReject` khung.
- Box 96 px cao (0,889 tile) qua; box 98 px cao (0,907 tile) bị chặn.
- Box ego-view ban đêm (117% tile, tràn letterbox) vẫn bị chặn.
- Box 0,90 tile chiếm khoảng 30% khung, tức luật khung một mình không bắt được, nên vẫn cần luật tile.
- Box 282×151 (74% khung) trên LEFT vẫn bị `LARGE` theo khung.

## Replay chung (option 1 + 2)

Cách làm:

- Chạy lại `replay46.py` (port host của `FrameDetector.detect`, LiteRT CPU, model trong APK) trên đúng 6 clip DVR có sẵn. Tham số mới `side_tile_max` = 0,90; kết quả ở `near-range-46/latch-run-02/`.
- `combo46.py` dùng port tracker của `latch46.py` (tham số surround), so 4 cấu hình trên LEFT+RIGHT+REAR:

| Cấu hình | Commit |
|---|---|
| A: 0,55, không latch | 72a3997 |
| B: 0,55, có latch | 876e729 |
| C: 0,90, không latch | – |
| D: 0,90, có latch | 569be26 |

| Chỉ số (6 clip) | A | B | C | **D (hiện tại)** |
|---|---|---|---|---|
| Box qua lọc tới tracker, all-pass | 3.306 | 3.306 | 3.311 | **3.311** |
| Box evidence, all-pass | 0 (bị vứt) | 1.376 | 0 (bị vứt) | **1.371** |
| Track id, all-pass | 36 | 36 | 37 | **37** |
| Tick có latch, all-pass | 0 | 6 | 0 | **6** |
| Track-tick, all-pass | 3.818 | 3.824 | 3.833 | **3.839** |
| Track id, paced 1,8 s | 9 | 9 | 10 | **10** |
| Tick có latch, paced | 0 | 0 | 0 | **0** |
| Track-tick, paced | 85 | 85 | 87 | **87** |

Phần thay đổi khi nâng lên 0,90 (5 box đổi từ evidence thành box qua lọc):

- **17-48-57 LEFT, xe trắng thật cạnh xe ban đêm (khoảng 2 m)**: A và B **không có track nào**. C và D có track mới ở 2,1 m từ f25 (RED do ≤ 4 m bên hông) trong 8 tick. Đây là ca bỏ sót được cứu duy nhất.
- **17-08-05 LEFT, SUV thật f39–47**: ở A và B, SUV **vốn đã có track** (id 2, 3,0–3,95 m, sống liên tục f37–50, RED do ≤ 4 m). Với 0,90, các box to f41 và f45–47 qua lọc. Vì chúng chồng box SSD thường chỉ IoU khoảng 0,40, dưới ngưỡng NMS 0,5, nên tạo **track thứ hai** cùng chiếc SUV (id 4, 3,83 → 2,66 m). Kết quả: không đổi mức cảnh báo (đã RED), nhưng **vẽ hai box cho một xe**. Near latch vẫn không giữ SUV: track 2 xa ra, track 4 không có evidence sau f47.
- Latch: vẫn 6 tick, đều trên cùng track PEDESTRIAN ban đêm 18-40-44 RIGHT (chưa xác minh, có thể là báo nhầm), y như B. Option 2 không tạo hay mất latch nào.
- Báo nhầm mới trên cảnh trống: **0**. Mọi box mới qua lọc đều nằm trên hai xe thật nói trên. 1.371 box LARGE, LARGE_UP và CURB còn lại vẫn bị chặn.

Chỗ không như plan:

- Plan kỳ vọng option 2 giúp SUV. Thực tế SUV đã được báo từ trước, và option 2 chỉ thêm một box trùng.
- Lợi ích thật chỉ có 1 xe ban đêm, khoảng 8 tick all-pass.
- Không clip nào có vật thật < 1 m, nên tầm "sườn ô tô qua được tới khoảng 1,0 m" vẫn là tính lý thuyết (mục 2 của `adas-near-range.md`).
- Box trùng trên cùng một xe là hệ quả mới, cần chủ biết. Nếu muốn bỏ, có thể gộp box chứa box khác ở bên hông (như `containsVehiclePart` của FRONT), nhưng đó là đổi ngữ nghĩa NMS và chưa làm.

Tái lập (trong `F:/za002-360-samples/analysis/near-range-46`):

```sh
python replay46.py <clip.ts> <tag> 1 latch-run-02/<tag>.jsonl 0.90   # 6 clip
python combo46.py                                                      # bảng trên, ghi ra latch-run-02/combo46.txt
```

## Gate

- `./gradlew lintDebug --quiet`: 0 lỗi. App 74 cảnh báo, 4 hint; sim 4 cảnh báo; tổng 78/4, bằng mốc. Không có cảnh báo mới ở các file đã sửa.
- `./gradlew testDebugUnitTest --rerun-tasks --quiet`: xanh, 79 suite / 523 test (app 522, sim 1), 0 fail. Trước đó là 522; thêm 1.
- `./gradlew assembleRelease --quiet`: xanh. `aapt dump badging` cho versionCode 218 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. Kích thước 10.956.688 byte.
- `./gradlew :app:compileDebugAndroidTestKotlin --quiet`: xanh.
- Tệp: `za002-launcher-v0.1-arm64-v8a-release-569be26.apk`. APK build từ code commit `569be26`; commit đó sau được amend để thêm báo cáo này nên hash cuối khác, cây mã y hệt và versionCode vẫn 218.
- SHA-256 local trùng với `rclone hashsum SHA256` trên Drive và với bản tải lại `--download`: `acb7f0f3e01e05658cd827e641574bfee9430946da9a29aa281055420909d79f`.
- Link Drive: https://drive.google.com/open?id=1ZcDuIyfFDJ5M0PVQSAAru6MFPLVG-HXg (mở không cần đăng nhập: HTTP 200, tiêu đề trang là tên tệp).
- Không chạy instrumentation hay emulator.
