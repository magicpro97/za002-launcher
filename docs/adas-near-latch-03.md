# ADAS near range, bước 3: gộp box trùng trên tile bên

Tiếp `docs/adas-near-latch-02.md`. Code commit `36975c5` trên `06ba366`. Giữ nguyên near latch (cả cổng closing) và `SIDE_TILE_LARGE_UP_MAX = 0.90`.

## Vấn đề

Với ngưỡng 0,90, SUV ở 17-08-05 LEFT f41 và f45–47 đi qua lọc hai lần:

- box thường, ví dụ `[71,9,160,70]`;
- một bản to bao quanh nó, ví dụ `[26,3,183,114]`, chiếm 0,90 tile.

Hai box có IoU khoảng 0,31–0,40, dưới ngưỡng NMS 0,5, nên tracker đẻ track thứ hai (id 4, 3,83 → 2,66 m) cho cùng một xe.

## Sửa

- `domain/adas/Warning.kt`: thêm `SIDE_DUPLICATE_CONTAIN = 0.60f`, có KDoc và `ponytail:`.
- `detect/FrameDetector.kt`: thêm hàm thuần `List<Warning>.dropSideDuplicates(tile)`, chạy sau `boxReject`/`exceedsSideTile`, chỉ khi có tile upright (LEFT/RIGHT). Bỏ một box nếu đủ 4 điều kiện:
  - box rộng hơn 0,55 tile (ngưỡng LARGE_UP cũ, `MAX_BOX_AREA_FRAC × tile`);
  - có một box khác **cùng lớp** và nhỏ hơn;
  - phần giao chiếm ≥ 60% diện tích box nhỏ;
  - box nhỏ được giữ.
- Box to đứng một mình vẫn được giữ: đó là cách một xe rất gần hiện ra (xe trắng 17-48-57 f25).
- Không đổi:
  - NMS chung, `LARGE` theo khung, `CURB`, `EDGE`;
  - FRONT và REAR;
  - danh sách evidence: box bị gộp không thành evidence, vì xe đã có box thường;
  - tracker, clamp, nhãn.

Ngưỡng 0,60:

- Trong replay, các box to trùng phủ box thường của SUV 0,87–1,0. Chọn 0,60 để có biên dưới mức đó.
- Box lạ cạnh xe chỉ chồng một phần, khoảng 0,33 trong test, nên không bị coi là trùng.
- Yêu cầu cùng lớp để một box người hay xe máy nhỏ nằm trong box ô tô to không làm mất ô tô.

Cách rẻ hơn kiểu "hai box cùng tile chồng nhau thì luôn giữ box nhỏ" sẽ bỏ cả box to khi nó chỉ chạm vào một box lạ. Vì vậy dùng độ phủ.

## Test (`WarningFilterTest.sideTileDropsTheOversizedCopyOfABoxItContainsButKeepsALoneLargeBox`)

- SUV f41 (box thường và bản to, IoU < 0,5): chỉ còn box thường. Đưa vào tracker surround thì ra đúng 1 track.
- Box to đơn độc (17-48-57 f25): vẫn giữ.
- Box to cạnh một box CAR lạ (phủ 33%): giữ cả hai. Box to chứa box PEDESTRIAN: giữ cả hai (khác lớp).
- Box dưới 0,55 tile chứa box khác: không bị coi là bản trùng.

## Replay chung (latch + 0,90 + gộp)

Chạy lại `replay46.py` trên 6 clip DVR với `0.90 dedup`; kết quả ở `near-range-46/latch-run-03/`. `combo46_03.py` mô phỏng tracker bằng port `latch46.py`, trên LEFT+RIGHT+REAR.

| Cấu hình | Commit |
|---|---|
| A: 0,55, không latch | 72a3997 |
| D: 0,90, có latch | 569be26 |
| **E: 0,90, gộp trùng, có latch** | **36975c5** |

| Chỉ số (6 clip) | A | D | **E** |
|---|---|---|---|
| Box qua lọc tới tracker, all-pass | 3.306 | 3.311 | **3.307** |
| Box evidence, all-pass | 0 (bị vứt) | 1.371 | **1.371** |
| Track id, all-pass | 36 | 37 | **37** |
| Tick có latch, all-pass | 0 | 6 | **6** |
| Track-tick, all-pass | 3.818 | 3.839 | **3.832** |
| Track id, paced 1,8 s | 9 | 10 | **9** |
| Track-tick, paced | 85 | 87 | **85** |

- **SUV 17-08-05 LEFT**: 4 box trùng (f41, f45, f46, f47) bị bỏ. **Track trùng (id 4 cũ) không còn.** Clip này về đúng baseline: 18 id, 621 tick, 272 box. SUV chỉ còn track 2 (3,0–3,95 m, RED vì ≤ 4 m), như trước khi đổi 0,90. Ở E, id 4 là track của một xe khác ở khoảng 8 m, không liên quan SUV.
- **Xe trắng 17-48-57 LEFT f25**: vẫn có track 2,1 m trong 8 tick (f25–32). Lợi ích của 0,90 được giữ.
- **Track id all-pass là 37, không về 36**: đây không phải box trùng. Đó là chính xe trắng vừa nói, trước 0,90 bị bỏ sót hoàn toàn. Tức 36 id baseline cộng 1 xe thật. Ở nhịp paced 1,8 s, tick lấy mẫu không trúng f25, nên số id về lại 9.
- Latch: vẫn 6 tick, cùng track PEDESTRIAN ban đêm 18-40-44 RIGHT (chưa xác minh), không đổi.
- Báo nhầm mới trên cảnh trống: **0**.

Chỗ vẫn chưa được kiểm: không clip nào có vật thật < 1 m, nên cả ba bước (latch, 0,90, gộp) mới được kiểm trên xe ở khoảng 2–4 m. Ngưỡng 0,60 cũng chỉ dựa trên đúng một ca trùng (SUV, 4 khung).

Tái lập (trong `F:/za002-360-samples/analysis/near-range-46`):

```sh
python replay46.py <clip.ts> <tag> 1 latch-run-03/<tag>.jsonl 0.90 dedup   # 6 clip
python combo46_03.py                                                        # bảng trên, ghi ra latch-run-03/combo46_03.txt
```

## Gate

- `./gradlew lintDebug --quiet`: 0 lỗi. App 74 cảnh báo, 4 hint; sim 4; tổng 78/4, bằng mốc. Không có cảnh báo mới ở các file đã sửa.
- `./gradlew testDebugUnitTest --rerun-tasks --quiet`: xanh, 79 suite / 524 test (app 523, sim 1), 0 fail. Trước đó 523; thêm 1.
- `./gradlew assembleRelease --quiet`: xanh. versionCode 219 (`git rev-list --count HEAD`, đọc bằng `aapt dump badging`), versionName 0.1, native-code arm64-v8a, 10.956.692 byte.
- `./gradlew :app:compileDebugAndroidTestKotlin --quiet`: xanh.
- Tệp: `za002-launcher-v0.1-arm64-v8a-release-36975c5.apk`, build từ code commit `36975c5`. Commit đó sau được amend để thêm báo cáo này nên hash cuối khác; cây mã y hệt, versionCode vẫn 219.
- SHA-256 local trùng với `rclone hashsum SHA256` trên Drive và với bản tải lại `--download`: `663864859fdf3d3ffe927b6053f53e5582bfd3aa09874099bf215dcd353782be`.
- Link Drive: https://drive.google.com/open?id=11_ejGFQ99Zp_6DlRn1K9TOD6EdobVZaV (mở không cần đăng nhập: HTTP 200, tiêu đề trang là tên tệp).
- Không chạy instrumentation hay emulator.
