# ADAS near-field (< 1 m), phương án 3: điều tra và kế hoạch

Vòng điều tra, **không sửa code**. Base `7e380b2`, gồm latch, side tile 0,90 và gộp box trùng.

Phạm vi: một kênh "vật sát xe" riêng, tách khỏi SSD, có hai nguồn ứng viên:

1. cảm biến đỗ (PDC) đi qua USB CAN;
2. dải đáy khung camera.

Cách đánh dấu nguồn bằng chứng trong tài liệu:

- **[code]**: đọc từ repo hoặc từ bản dịch ngược của vendor;
- **[log]**: lấy từ log thật trên xe;
- **[replay]**: chạy trên clip DVR;
- **[lý thuyết]**: tính từ mô hình fisheye.

## 0. Tóm tắt

- **PDC có chỗ trong giao thức, chưa có số thật.**
  - Khung USB CAN mà launcher đọc (`2E 03 10`, 20 byte, khoảng 11 Hz) chính là khung "type 3" của bộ giải mã CAN-box vendor `XZM_VF3_Decoder`.
  - Bộ giải mã đó đọc radar ở **payload b4** (`FrontRadarWindow`) và **payload b5** (`CanRadarVedioWindow`, cửa sổ video lùi), mỗi byte gồm 4 cảm biến × 2 bit.
  - Cả 175 khung raw trong log thật ngày 14/12 (số P và D, không có vật chắn đã biết) đều có **b4 = b5 = 0**.
  - Chưa có khung nào có giá trị khác 0, chưa biết VF3 của chủ có lắp cảm biến không, và chưa biết bộ TMAS có điền hai byte này không.
  - Nếu có, đây là nguồn rẻ và ít báo nhầm nhất, nhưng chỉ cho **vùng** (2 bit), không cho cm.
- **Dải đáy khung (chỉ dùng pixel) chưa đủ để làm detector.**
  - Theo hình học, chân vật ở ≤ 1 m luôn rơi vào một dải đáy xác định (bảng mục 2).
  - Replay 6 clip (4.412 khung × 4 camera) với chỉ số "cột cạnh dọc trong dải": cảnh không có vật gần **không bao giờ vượt 0,08**.
  - Nhưng **vạch qua đường bị nhòe chuyển động** ban đêm đã đạt 0,056, cùng cỡ với tín hiệu mà một cột hay chân người ở 1 m tạo ra (khoảng 2–6% cột).
  - Hai lớp này chưa tách được, và không có clip dương tính để chỉnh ngưỡng.
- **Dùng box SSD chạm dải đáy làm cờ "sát xe" là nguy hiểm.** Trong 6 clip có 1.371 box LARGE, LARGE_UP và CURB (hầu hết là báo nhầm) có đáy nằm trong dải ≤ 1 m, so với chỉ 6 box thường.
- **Đề xuất tối giản:**
  - **Bước A**: chủ xác nhận xe có PDC và thu log raw có vật chắn, không cần code (mục 1.4).
  - **Bước B** (nếu b4/b5 sống): thêm kênh `NearField` riêng đọc b4/b5, đẩy RED cho phía tương ứng, không tạo `Warning` hay track, không đụng `warnLevel`.
  - **Bước C** (dải đáy bằng pixel): hoãn cho tới khi có clip đo chuẩn dương tính.

## 1. Nguồn 1: cảm biến đỗ qua USB CAN

### 1.1 Kênh đang có [code]

- `Vf3UsbCan.kt:183-186, 312-386`:
  - khung 20 byte gồm sync `2E 03 10`, 17 byte payload b0–b16, checksum là tổng payload & 0xFF = 0xEC;
  - đi qua FTDI USB-serial 19200 8N1 (adapter của TMAS).
- Byte đang dùng:
  - b0: số (nibble cao);
  - b1: xi-nhan, hazard, pha;
  - b2: tốc độ;
  - b6: cửa, cốp, phanh tay;
  - b8–b15: điều hòa, ready, eco, dây đai, pin, quãng đường, công suất, đèn.
- **Chưa dùng: b3, b4, b5, b7, b16.**
- Nhịp khung: khoảng 11 Hz [log: `usb can hb ... frames=113` rồi `224` sau 10 s, `app-20261214.log`].

### 1.2 Đối chiếu với bộ giải mã vendor [code, bản dịch ngược]

Bản dịch ngược `XZM_VF3_Decoder` (AutoCan của head unit, `com.hcn.autocan.XZM.VF3`; dump tại `~/.gemini/antigravity-cli/brain/95450ca4-…/scratch/XZM_VF3_Decoder.txt`):

- `ParseData`: `pData[0]` là mã lệnh (3 → `readVelInfo`, 113 → `readVersionInfo`), `pData[1]` là độ dài. Tức `pData = [cmd, len, payload…]`, và **`pData[i]` = payload `b(i−2)`** của khung USB.
- Kiểm chứng phép ánh xạ này trên các trường đã biết:
  - `readDoorInfo` đọc `pData[8]` → b6. Đúng byte cửa của mình: bit 0–3 là cửa, bit 4 là cốp, khớp `trunkOpen = b6 & 0x10`.
  - `readAngleInfo` đọc `pData[5]` → b3. Trong log, b3 dao động quanh 0x80 (0x69–0x9E, 175 khung), đúng dạng góc lái có tâm 0x80.
- `readRadarInfo`:
  - `pData[6]` → **b4**: 4 trường 2 bit (bit 0–1, 2–3, 4–5, 6–7) vào `FrontRadarWindow.{FrontLeft, FrontMidLeft, FrontMidRight, FrontRight}`. Cùng byte cũng được chép vào các trường `Rear*` của cửa sổ đó.
  - `pData[7]` → **b5**: cấu trúc giống hệt, vào `CanRadarVedioWindow` (cửa sổ radar trên video lùi).
  - Cách hiểu hợp lý nhất: **b4 = 4 cảm biến trước, b5 = 4 cảm biến sau** (trái, giữa trái, giữa phải, phải). Mức suy luận: trung bình, vì mỗi cửa sổ gán cùng một byte cho cả hai hàng.
- `getRadarLevel(data, level)` đổi giá trị 2 bit sang số vạch hiển thị:
  - giá trị 0 luôn thành 8 ("không có vật");
  - các chế độ `level` 3–7 đổi 1/2/3 thành 7/5/3/1 vạch;
  - riêng VF3 gọi với `level = 2`, rơi vào nhánh mặc định, nên chỉ phân biệt "0" với "khác 0".
  - Nói cách khác, **màn hình vendor chỉ hiện có/không có**, dù dữ liệu có 3 mức.
- Lưu ý: AutoCan đọc `/dev/ttyS2` (bị SELinux chặn với app; xem `docs/vehicle-signals.md`). Launcher đọc USB của TMAS. Cả hai dùng cùng khung `2E 03 10`, và các trường đối chiếu được (cửa, góc lái) đều khớp.

### 1.3 Bằng chứng dữ liệu thật [log]

- `F:/za002-360-samples/logs/app-20261214.log` (10:09–11:56Z): 175 khung raw đủ 20 byte, lấy từ các dòng `usb can delta` và `first frame`. **b4 = 0, b5 = 0, b7 = 0 ở cả 175 khung**; số P 56 khung, D 119 khung, **không có R**.
- Log chỉ ghi raw khi b6/b8/b9/b15 đổi (tối đa 40 dòng mỗi phiên, `MAX_DELTA_RAW_LOGS`), hoặc khi b3 đổi lúc đang ở số R (25 dòng, `ReverseCanLogBudget`, có từ 17/12). Vì vậy một thay đổi chỉ riêng b4/b5 **sẽ không được ghi**.
- Không có log CAN nào sau 17/12 trên máy này. Commit `a96d074` là TPMS/BLE, không chứa dữ liệu CAN hay radar.
- Kết luận: **chỉ có bằng chứng cấu trúc** (vendor đọc b4/b5 làm radar). **Chưa có bằng chứng giá trị**: chưa từng thấy b4/b5 khác 0, và chưa biết xe có cảm biến hay TMAS có chuyển dữ liệu không.

### 1.4 Thu dữ liệu, không cần code

Bản app hiện tại đã ghi được raw đủ 20 byte trong hai trường hợp:

- **Sau xe (số R)**: lùi chậm tới vật, đánh lái nhẹ qua lại để b3 đổi. Mỗi lần b3 đổi, app ghi `usb can R b3=… raw=<20 byte>` (25 dòng mỗi lần vào R). Bắt đầu cách vật khoảng 2 m, dừng ở 1,5 / 1 / 0,5 / 0,3 m, ở mỗi điểm đánh lái một nhịp.
- **Trước xe (số D/P, đứng yên trước tường hoặc cột)**: bật/tắt quạt hoặc AC (b8 đổi) để app ghi `usb can delta … raw=`. Tối đa 40 dòng mỗi phiên, nên mỗi điểm đo chỉ bấm 2–3 lần.
- Chủ ghi giờ, khoảng cách thước và vị trí vật (trái, giữa, phải), rồi gửi `app-*.log`. Từ đó giải được: bit nào ứng với cảm biến nào, mức 1/2/3 ứng với bao nhiêu cm, giá trị "không có vật" và giá trị lỗi.
- Hiện **chưa biết** đơn vị, ngưỡng cm của từng mức và mã lỗi (0x3 hay 0x0). Không đoán.

### 1.5 Thiết kế nếu b4/b5 sống (bước B, chưa code)

- Giải mã: 2 byte đang có sẵn trong mỗi khung, không tốn I/O thêm. Hàm thuần `parsePdc(b4, b5) -> PdcZones(front[4], rear[4])` với giá trị 0–3.
- Lọc nhiễu: bật khi **≥ 3 khung liên tiếp** (khoảng 0,27 s ở 11 Hz) có giá trị khác 0; nhả sau **1,0 s** không còn.
- Cổng tốc độ: chỉ khi số R, P, hoặc D/N với tốc độ ≤ 10 km/h. Cảm biến đỗ thường chỉ chạy ở tốc độ thấp; ngưỡng cần chủ chốt.
- Ánh xạ sang camera:
  - b4 trái/phải → FRONT, cộng thêm LEFT/RIGHT nếu là cảm biến góc;
  - b5 → REAR.
- Mức cao nhất (vùng gần nhất) → **RED** cho phía đó.

## 2. Nguồn 2: dải đáy khung camera

### 2.1 Hình học [lý thuyết, `geom46.py`]

Đây là hàng ảnh (tỷ lệ theo chiều cao ô, trên khung dựng thẳng) của điểm mặt đất ở khoảng cách d. Tư thế FRONT lấy từ `Vf3Fisheye`; REAR và hai bên là ước lượng như trong `adas-near-range.md` mục 2.

| Camera | 0,3 m | 0,5 m | 0,75 m | **1,0 m** | 1,5 m | Mép thân xe (giữa / góc) |
|---|---|---|---|---|---|---|
| FRONT | 0,85 | 0,74 | 0,64 | **0,58** | 0,51 | capo 0,853 / 0,719 |
| REAR | 0,86 | 0,77 | 0,68 | **0,61** | 0,51 | cản 0,861 / 0,778 |
| LEFT/RIGHT | 0,76 | 0,67 | 0,58 | **0,51** | 0,41 | cửa 0,76 (L) / 0,817 (R); góc 0,60 / 0,681 |

Hệ quả:

- Mọi vật đứng trên đất ở ≤ 1 m có **chân nằm trong dải** [hàng 1 m, mép thân xe], tức 0,58–0,85 (FRONT), 0,61–0,86 (REAR), 0,51–0,76 (hai bên).
- Tile SSD hai bên chỉ phân tích y 0–0,60, nên **chân của vật ở hai bên trong khoảng ≤ 0,85 m nằm ngoài tile SSD**.
- Độ rộng vật trong ảnh:
  - Cột 0,15 m: ở 1 m chiếm khoảng 4% bề ngang khung (≈ 13 px trên 320); ở 0,5 m khoảng 9%.
  - Người 0,5 m: ở 1 m khoảng 14–15%; ở 0,5 m khoảng 27–29%.
  - Sườn ô tô ở 1 m: > 50%.
  - Đỉnh vật cao 1 m ở 0,5 m đã ra khỏi khung trên (FRONT); vật thấp 0,15 m (vỉa) ở 0,5 m có đỉnh ở 0,65 (FRONT), vẫn nằm trong dải.

### 2.2 Replay: dải đáy có tự bắn trên cảnh không có vật gần? [replay, `near-field/band46*.txt`]

`band46.py`:

- Khung phân tích 320×180, mỗi camera lấy dải trên (cột giữa: FRONT/REAR x 0,25–0,75, hai bên x 0,20–0,80; hàng: FRONT 0,58–0,83, REAR 0,61–0,84, hai bên 0,51–0,74).
- `m_edge`: tỷ lệ pixel có Sobel > T.
- `m_cols`: tỷ lệ cột của dải có cạnh "dọc" (|gx| > T và |gx| > |gy|) phủ ≥ 40% số hàng. Đây là tín hiệu cột, chân người, mép xe.
- Chạy với T = 15 và T = 25 trên 6 clip, 4.412 khung × 4 camera.

Kết quả với T = 15:

| | `m_edge` p50 (phân bố theo cảnh) | `m_cols` max | Số khung `m_cols` ≥ 0,04 | ≥ 0,08 |
|---|---|---|---|---|
| 07-50-30 sáng | 0,01–0,14 | 0,00 | 0 | 0 |
| 11-06-48 mưa | 0,02–0,21 (RIGHT là vỉa) | 0,00 | 0 | 0 |
| 17-08-05 phố | 0,06–0,17 | 0,00 | 0 | 0 |
| 17-48-57 tối | 0,01–0,03 (max 0,13) | **0,06** (REAR) | **5** (REAR f499–501, 507) | 0 |
| 18-40-44 đêm | 0,01–0,02 | 0,00 | 0 | 0 |
| 11-11-59 ngày, đỗ | 0,02 (RIGHT 0,31: vỉa + cỏ) | 0,02 | 0 | 0 |

Với T = 25: mọi camera ở mọi clip đều 0 khung ≥ 0,04.

Đọc kết quả:

- `m_edge` **phụ thuộc cảnh**: vỉa hè, mưa và gạch đỏ cho 0,15–0,31 khi không có vật gần, nên không dùng được làm detector.
- `m_cols` ≈ 0 trên cảnh trống, **trừ** 5 khung REAR ở 17-48-57. Kiểm bằng mắt khung 500: đó là **vạch qua đường bị nhòe chuyển động** ban đêm khi xe đang chạy (`near-field/rear500.jpg`).
- Vỉa bên phải lúc đỗ (11-11-59 và 11-06-48) **không** làm `m_cols` bắn (0,01–0,02), vì cạnh vỉa nằm ngang. Đây là điểm tốt nếu chủ coi vỉa không phải vật chắn.
- **Không có clip dương tính.** Một cột ở 1 m chỉ cho 2 cột cạnh, khoảng 2–4 px trên 160 px dải, tức m_cols khoảng 0,02–0,05; chân người cho khoảng 0,03–0,06. Tức tín hiệu thật **cùng cỡ** với vạch qua đường. Ngưỡng tách được hai loại này hiện chưa tồn tại trên dữ liệu.
- Dùng box SSD chạm dải làm cờ thì tệ hơn: trong `latch-run-03`, box có đáy trong dải ≤ 1 m gồm LARGE_UP 1.345, LARGE 15, CURB 11 (hầu hết là báo nhầm: cỏ, vỉa, cản) so với **6** box thường. Vì vậy **không** suy "sát xe" từ box SSD.

### 2.3 Thiết kế nếu sau này làm (bước C, chưa code)

- Chỉ chạy khi R, P, hoặc tốc độ ≤ 5–10 km/h. Đoạn có vạch qua đường bắn giả là lúc xe đang chạy.
- Dùng tín hiệu theo thời gian: dải đáy **đổi so với nền đã học** khi xe đứng yên, hoặc thị sai (parallax) khi xe nhích. Một khung đơn lẻ không đủ.
- Bật khi ≥ 3 tick phân tích liên tiếp; nhả sau 2 s.
- Đo ngưỡng trên clip đo chuẩn (mục 4) trước khi bật; mục tiêu 0 khung bắn trên 6 clip hiện có.

## 3. Hợp nhất và hiển thị (đề xuất tối giản)

- **Tách riêng, không phải `Warning`.** Kênh near-field không có box hay khoảng cách pinhole, nên không đưa vào `Tracker`, `calibrated()` hay `warnLevel`. Thêm một giá trị `NearField(side, zone)` vào `SurroundSnapshot` (đã có `highestRiskSide`/`Level`):
  - near-field bật thì mức của phía đó = **RED**;
  - chip **"VẬT SÁT XE"**, không ghi số.
- **Không đổi clamp 1,2 m hay nhãn khoảng cách SSD.** Có near-field thì chip thay số. PDC chỉ cho vùng 2 bit, nên không có cm để hiện "< 1 m"; nếu giải mã được ngưỡng cm theo vùng (mục 1.4) thì nhãn có thể ghi "< 0,5 m" chẳng hạn.
- **Nhiều kênh cùng lúc:** cảnh báo vẫn tính theo từng phía. SSD hoặc latch RED và near-field RED trên cùng một phía chỉ hiện **một** chip RED, ưu tiên chữ "VẬT SÁT XE" vì gần hơn. Các phía khác giữ nguyên. Near-field không tạo hay giữ track, nên không đụng latch, gộp box hay ngưỡng 0,90.
- **Âm thanh:** dùng chung đường cảnh báo RED đang có; không thêm kiểu bíp mới (YAGNI).

## 4. Rủi ro báo nhầm

| Nguồn | Rủi ro | Cách giảm |
|---|---|---|
| PDC b4/b5 | Byte ý nghĩa khác (không phải radar trên VF3), nhiễu mưa/bùn, mã lỗi bị đọc thành "gần" | Giải mã từ log có thước trước khi dùng; 3 khung liên tiếp; cổng tốc độ |
| Dải đáy pixel | Vạch qua đường, bóng, vết bẩn ống kính, đèn pha ban đêm, vỉa | Cổng tốc độ, tín hiệu thời gian, đo trên clip dương tính và âm tính |
| Box SSD trong dải | Cỏ, vỉa, cản xe mình (1.371 box trong 6 clip) | Không dùng |

## 5. Cần chủ trả lời và dữ liệu cần có

1. VF3 của chủ **có cảm biến đỗ không**? Trước, sau hay cả hai? Mấy mắt? Khi lùi, màn hình hay âm thanh gốc có báo vật không?
2. Thu log CAN theo mục 1.4 (không cần code): lùi chậm tới tường hoặc cột, đánh lái nhẹ ở 1,5 / 1 / 0,5 / 0,3 m. Đứng trước tường, bật/tắt quạt ở cùng các khoảng cách. Ghi giờ, khoảng cách và vị trí vật (trái, giữa, phải), gửi `app-*.log`.
3. Clip DVR có thước: vật đứng ở 0,5 / 1 / 1,5 / 2 m trước, sau, trái và phải (chính giữa và lệch 1 m), gồm người, cột, ô tô và tường, cả ngày lẫn đêm. Thêm một lượt xe tiến chậm từ 3 m vào 0,3 m.
4. Vỉa hè hay cỏ cao khoảng 15 cm sát bánh có tính là "vật sát xe" không?
5. Cổng tốc độ cho kênh near-field: 5 hay 10 km/h? Có bật ở số D khi đứng yên trong kẹt xe không?

## 6. Tái lập

Trong `F:/za002-360-samples/analysis/near-range-46/`:

```sh
python band46.py <clip.ts> <tag> [edge_t=15]   # 6 clip → near-field/band46_T15.txt, band46_T25.txt
python geom46.py                                # hàng mặt đất và độ rộng vật (mục 2.1)
# PDC: các khung raw trong logs/app-20261214.log, dòng "usb can delta|first frame ... raw=2E0310…"
```
