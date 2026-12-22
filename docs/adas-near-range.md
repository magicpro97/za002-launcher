# ADAS: vật gần dưới 1 m không nhận diện được (Item 46), 5 Whys và kế hoạch

Chủ báo ngày 22/12/2026: "Khoảng cách dưới 1m không nhận diện được". Vòng này chỉ điều tra và lập kế hoạch, không sửa code. Base `72a3997` (v215, ADAS giống v190). Phần **[code]** đọc từ mã nguồn, **[lý thuyết]** là phép chiếu tính tay, **[replay]** là SSD chạy lại trên clip DVR có sẵn.

## 0. Tóm tắt

- Clip có sẵn (6 clip, 4.412 khung × 4 camera) **không có vật nào gần hơn khoảng 2 m**, nên lỗi chủ báo chưa tái hiện được bằng replay. Các con số gần 1 m bên dưới là tính lý thuyết.
- **Camera trước**: không luật hình học nào chặn ô tô hay người ở 0,3–3 m vì ống fisheye nén ảnh (ô tô cách 0,3 m chỉ chiếm 48% khung). Chỗ hỏng nằm ở **SSD**: xe van thật cách khoảng 2–3 m (clip 11-06-48 và 11-11-59, 2.691 khung) **không lần nào** ra CAR/TRUCK ≥ 0,32 trên near tile, trong khi ngưỡng là 0,5.
- **Camera trái/phải**: luật `LARGE_UP` (box > 55% của ô 180×108, tức chỉ 18,6% khung) loại sườn ô tô ở ≤ 1,7–1,9 m và xe máy ở ≤ 1,2 m. Đây cũng là tấm khiên chống báo nhầm chính: trong replay có 1.350 box bị `LARGE_UP` (điểm tới 0,67). Mẫu kiểm bằng mắt phần lớn là cỏ, vỉa hè, mặt đường hoặc thân xe mình.
- **Camera sau**: `CURB` chặn ô tô lệch tâm ở ≤ 0,65 m, `LARGE` chặn ô tô chính giữa ở ≤ 0,35 m (tư thế camera là ước lượng).
- `EDGE` **không thể** xảy ra ở near tile nào. Mức clamp 1,2 m và ngưỡng `warnLevel` không làm mất cảnh báo, vì mọi đo đạc ≤ 5 m đều ra RED. Có điều nhãn khoảng cách sai gấp 2–3 lần ở cự ly gần và không bao giờ hiện dưới "1 m".
- Gốc rễ: ADAS được thiết kế và chỉnh cho cự ly lái xe (2–50 m) bằng **từng khung đơn lẻ**. Cự ly gần chưa bao giờ có yêu cầu, dữ liệu thử hay luật riêng, nên mọi bộ lọc chống báo nhầm "box to" đều lặng lẽ đổi lấy việc bỏ sót vật gần. Box bị loại thì bị vứt **trước tracker**, nên track thật đã xác nhận cũng chết theo.
- Đề xuất **phương án 1 "near latch"**: giữ track đã xác nhận khi vật tiến vào vùng box quá to hoặc SSD mất điểm, và box to không bao giờ được tạo track mới. Chi tiết và số liệu ở mục 5.

## 1. Pipeline thật ở 72a3997 [code]

Camera2 lấy mẫu từng ô của mosaic thành khung phân tích **320×180** đã dựng thẳng (`Camera2Yuv.kt:31-32`). Map của chủ là F0/0°, R1/0°, L2/270°, R3/90° (`docs/adas-hil-46.md`), nên cả trái lẫn phải đi đường `uprightSideRoi`.

| Camera | Tile (px trên 320×180) | Scale vào SSD 300 | Ghi chú |
|---|---|---|---|
| FRONT near | x 19–301, y 22–151 (282×129) | 1,064 | `FRONT_NEAR_*` 0,06–0,94 × 0,12–0,84 |
| FRONT far | 52×52 quanh (160,60), cắt native 640×360 | 5,77 | dải 55 m khi không có tốc độ |
| REAR near | x 19–301, y 0–151 (282×151) | 1,064 | ngưỡng tối 0,36 cho CAR ở giữa |
| LEFT/RIGHT | 3 tile 180×108: x 19/70/121, **y 0–108 (chỉ 60% trên)** | 1,667 | `FrameDetector.kt:158-172` |

Thứ tự xử lý trong `FrameDetector.detect` (`FrameDetector.kt:309-387`):

1. Lọc điểm theo tile: near 0,5 (`NEAR_THRESHOLD`), far 0,28.
2. Bỏ mảnh far nằm trong near, rồi NMS chéo tile với IoU 0,5.
3. `boxReject` (`Warning.kt:60-79`), theo thứ tự SMALL → LARGE (> 55% **khung**) → EDGE (≥ 3 mép trong 2%) → CURB (chỉ REAR).
4. `LARGE_UP`: box > 55% diện tích **một tile 180×108** (`FrameDetector.kt:368-369`). Luật này áp cho mọi box khi có upright, kể cả box ghép từ tile khác.
5. `EDGE_FAR`: box far chạm mép tile far.
6. `calibrated()` (`Warning.kt:99-105`): FRONT CAR dùng `0,78·d^0,70`, rồi kẹp vào 1,2–150 m.
7. Box bị loại thì **không bao giờ** tới tracker.

`EDGE` không thể bắn ở near tile. Cả 4 near ROI đều có cạnh trái ≥ 19 px và cạnh phải ≤ 301 px (ngưỡng mép là 6,4 và 313,6 px). Letterbox chỉ đệm theo chiều dọc, vì tile ngang hơn dọc. Vì vậy box chạm tối đa 2 mép (trên và dưới) qua vùng đệm. Replay ra 0 lần EDGE.

Tracker (`Tracker.kt`):

- FRONT: `LIVE_MIN_HITS = 3`, nhưng hit đầu tiên ≤ 18 m được xác nhận ngay (`INSTANT_CONFIRM_M`, `Tracker.kt:175-184`), nên `MIN_HITS` **không** phải nguyên nhân với vật gần. Track hụt sẽ coast `LIVE_HOLD_MS = 1150 ms` rồi thành ghost (`Tracker.kt:207-233`).
- Trái, phải, sau: `SURROUND_MIN_HITS = 1` (điểm ≥ 0,34), hold 2,8 s. `ALERT_EXIT_MISSES = 8` không có tác dụng ở FRONT, vì hold hết trước (khoảng 3–4 tick).
- **Không có luật nào giữ track đã xác nhận khi vật lớn dần quá ngưỡng.** Lúc box bị LARGE, tracker coi như "không thấy".

Lịch quét (`SurroundAdasScheduler.kt`, `ScreenCaptureService.kt:1274-1285, 1592-1604`):

- Chạy trong phố thì mỗi bên được quét 1/6 tick. Đứng yên ≥ 5 s thì tick giãn ra 1.200 ms, nên mỗi bên chỉ được quét khoảng 7,2 s một lần.
- Danh sách track của bên bị xóa sau 5,6 s (`staleCutoffMs`). Đứng yên thì cảnh báo hai bên và phía sau tắt khoảng 1,6 s trong mỗi 7,2 s. Ý này suy từ code, chưa đo trên xe.
- FRONT RED khóa 100% tick cho FRONT, nên các bên bị xóa sau 5,6 s.

## 2. Số lý thuyết theo khoảng cách [lý thuyết]

Phương pháp: dùng `geom46.py`. Chiếu một khối hộp qua mô hình fisheye OEM của `Vf3Fisheye.kt` (FX 363,6, đa thức méo, góc nhìn khoảng 190°), giả định SSD trả đúng box ôm vật, cắt theo tile, rồi áp luật của mục 1.

Tư thế camera:

- FRONT: pitch 19°, cao 0,483 m, lấy từ `Vf3Fisheye`.
- REAR: **ước lượng** pitch 32° (chân trời ở khoảng 25% ô trên clip) và cao 0,9 m.
- Hai bên: **ước lượng** pitch 46° (chân trời ở khoảng 14%) và cao 1,0 m.

Kích thước vật: VF3 nhìn đuôi 1,68×1,62 m; sườn ô tô 4,0×1,5 m; người 0,5×1,7 m; xe máy có người lái 1,8×1,6 m. "x" là độ lệch ngang khỏi trục camera, d là khoảng cách tính từ camera.

| Camera | Vật, vị trí | Bị chặn khi | Luật | Số tại 1 m |
|---|---|---|---|---|
| FRONT | ô tô x=0 | **không** (0,3–3 m đều qua) | – | box 126×83 px, 18% khung, 29% tile |
| FRONT | ô tô x=1 m | không | – | 12% khung |
| FRONT | người x=0 / x=1 m | không (≥ 3 m thì SMALL, không liên quan) | – | 45×83 px |
| REAR | ô tô x=0 | **d ≤ 0,35 m** | LARGE (> 55% khung) | 25% khung |
| REAR | ô tô x=1 m | **d ≤ 0,65 m** | CURB (≥ 15%, đáy ≥ 70%, tâm lệch) | 17% khung |
| REAR | người | không | – | 9% khung |
| TRÁI/PHẢI | sườn ô tô x=0 | **d ≤ 1,9 m** | LARGE_UP (> 55% tile) | 86% tile |
| TRÁI/PHẢI | sườn ô tô x=1,5 m | **d ≤ 1,7 m** | LARGE_UP | 78% tile |
| TRÁI/PHẢI | xe máy x=0 | **d ≤ 1,2 m** | LARGE_UP | 70% tile |
| TRÁI/PHẢI | người x=0 | **d ≤ 0,45 m** | LARGE_UP | 24% tile |

Khoảng cách hiển thị khi vật lọt qua lọc (pinhole `FOCAL_RATIO 0,42` trên box bị cắt):

- FRONT ô tô ở 1,0 m: raw 2,36 m, cal 1,42 m, hiện "1 m". Ở 0,5 m: cal kẹp 1,2 m, vẫn hiện "1 m".
- FRONT người ở 1,0 m: hiện **"3 m"** (2,77).
- Hai bên ô tô ở 1,0 m: 2,1 m.

Tất cả ≤ 5 m nên đều RED. Hai bên ≤ 4 m thì `BSD_CRITICAL` cũng RED. Vì thế clamp 1,2 m và ngưỡng `warnLevel` **không làm mất cảnh báo**, chỉ làm nhãn sai và không bao giờ hiện "< 1 m".

Fisheye range trả `CLIPPED`/`OUT_OF_RANGE` khi đáy box ≥ 0,84 hoặc ước lượng ngoài 1,6–3,2 m (`Vf3Fisheye.kt:52-55, 129-130`). Dưới 1,6 m luôn quay về box fit.

Giới hạn của bảng:

- Box SSD thật thường rộng hơn box ôm vật. Box báo nhầm trong replay tràn cả ra vùng đệm letterbox (trung vị 117% tile), nên ngưỡng thật có thể chặn sớm hơn bảng.
- Tư thế REAR và hai bên là ước lượng, chưa đo.
- Bảng **không** nói SSD có nhận ra vật bị cắt hay méo hay không. Đó là câu hỏi của mục 3.

## 3. Replay clip thật [replay]

Công cụ là `replay46.py`, bản port dòng-theo-dòng `FrameDetector.detect` @72a3997 chạy LiteRT CPU với model trong APK:

- Lấy mẫu nearest 640×360 → 320×180, letterbox bilinear, LUT uint8.
- Đủ các bước: far tile native (dải 55 m), 3 tile upright, REAR tối, bỏ mảnh far, NMS, `boxReject`, `LARGE_UP`, `EDGE_FAR`, `calibrated`.
- Chạy mọi khung với cả 4 camera (giống chế độ "all pass" của `VideoReplayTest`). Không mô phỏng scheduler, tracker, static skip hay tốc độ CAN.
- Có ghi thêm ứng viên dưới ngưỡng (≥ 0,25) để làm bằng chứng.

Sai khác đã biết so với máy là lấy mẫu YUV và bilinear Android so với OpenCV, nên điểm có thể lệch vài %. Script và kết quả ở `F:/za002-360-samples/analysis/near-range-46/`. Harness cũ (`run_empirical.py`) giữ nguyên, không sửa.

Box sau NMS đã qua ngưỡng điểm, theo lý do loại (số box; dạng `a/b` là box/khung):

| Clip | Khung | FRONT | REAR | LEFT | RIGHT |
|---|---|---|---|---|---|
| 11-11-59 ngày, đỗ (17/12) | 2.526 | KEPT 20/20 | KEPT 2.493, SMALL 5.550 | KEPT 5, SMALL 9 | **LARGE_UP 577/577** |
| 18-40-44 đêm (17/12) | 229 | KEPT 214, SMALL 1.214, EDGE_FAR 24 | KEPT 7, LARGE 2, SMALL 2 | KEPT 6, **LARGE_UP 85/84** | KEPT 5, **LARGE_UP 48/48** |
| 07-50-30 sáng | 332 | KEPT 6, SMALL 2.830, EDGE_FAR 13 | KEPT 332 | **LARGE_UP 15** | – |
| 11-06-48 mưa | 165 | – | LARGE 2 | LARGE_UP 16, SMALL 1 | KEPT 165, **LARGE_UP 147** |
| 17-08-05 phố | 221 | KEPT 307, SMALL 1.498 | KEPT 5, CURB 11, LARGE 3, SMALL 169 | KEPT 272, LARGE_UP 25, SMALL 139 | **LARGE_UP 156** |
| 17-48-57 tối | 939 | KEPT 1.392, SMALL 3.400, EDGE_FAR 136 | KEPT 1, LARGE 8, SMALL 4 | KEPT 10, **LARGE_UP 182** | KEPT 5, **LARGE_UP 99** |
| **Tổng** | **4.412** | EDGE 0, LARGE 0 | LARGE 15, CURB 11 | LARGE_UP 323 | LARGE_UP 1.027 |

Kiểm bằng mắt khoảng 12 khung có box LARGE, LARGE_UP hoặc CURB, rải khắp 6 clip (ảnh trong thư mục kết quả):

- Hầu hết là **báo nhầm**: thảm cỏ và vỉa hè bên phải (11-11-59, 11-06-48, 17-08-05), mặt đường hoặc tường tối hai bên (đêm), vòng cản sau của chính xe (REAR LARGE), vỉa gạch (REAR CURB).
- Điểm của box báo nhầm lên tới **0,67**, cao hơn ngưỡng 0,5. Vậy ngưỡng điểm không tự che được, khác với ghi chú "43–49%" trong `adas-hil-46.md`.
- Ngoại lệ là **xe thật ở khoảng 2–3 m**. 17-08-05 LEFT khung 39–47: SUV đen đang được KEPT (2,8–3,0 m), rồi có box LARGE_UP to hơn bao lấy nó. 17-48-57 LEFT khung 25: xe trắng ban đêm, box 0,50 chiếm 71% tile bị LARGE_UP.

Vật gần thật trong clip:

- Xe van đỗ trước xe mình, khoảng 2–3 m theo chân bánh trên mô hình fisheye (11-06-48 và 11-11-59): **không có ứng viên CAR/TRUCK nào trên near tile**. Ứng viên cao nhất chồng lên vùng xe van chỉ đạt 0,31 và là mảnh TRUCK nhỏ ở far tile. Đây là bỏ sót **ở mức model**, chưa đi tới hình học.
- Xe vàng sau xe (07-50-30): KEPT 332/332 khung, điểm 0,52–0,66, box chiếm 12% khung, hiện "3 m". Theo ước lượng tư thế REAR thì xe chỉ cách khoảng 2 m.

Không clip nào có vật dưới khoảng 2 m. Phần dưới 1 m cần clip mới (mục 6).

Bộ lọc đặt trước tracker không chặn track thật nào dưới 3 m, trừ đúng 8 dòng 17-08-05 LEFT nói trên: trong 1.376 dòng LARGE, LARGE_UP và CURB, chỉ 8 dòng chồng IoU ≥ 0,3 với một box KEPT ≤ 3 m của cùng camera trong 2,8 s trước đó.

## 4. 5 Whys

1. **Vì sao vật < 1 m không có cảnh báo?** Vì không có track đã xác nhận cho vật đó. `evaluateSideRisk` và HUD chỉ vẽ từ track.
2. **Vì sao không có track?** Vì không có `Warning` nào của vật tới được `Tracker.update`, theo một trong ba đường:
   - (a) FRONT: SSD không ra điểm ≥ 0,5. Replay: xe van 2–3 m không lên nổi 0,32.
   - (b) Hai bên và sau: box qua điểm nhưng bị `LARGE_UP`, `CURB` hoặc `LARGE` loại **trước tracker**. Lý thuyết: sườn ô tô ≤ 1,9 m, xe máy ≤ 1,2 m, ô tô lệch sau ≤ 0,65 m.
   - (c) Vật không thuộc lớp COCO mà ADAS biết (tường, cột, barie, vỉa, cọc). Không bao giờ có box.
3. **Vì sao SSD và bộ lọc hành xử như vậy?** Ở cự ly gần, trên khung 320×180 fisheye, vật thật bị cắt đầu (FRONT mất 12% trên, hai bên mất 40% dưới), méo mạnh và thiếu ngữ cảnh. Đúng loại ảnh SSD MobileNet COCO ít gặp khi huấn luyện. Còn box báo nhầm do thân xe mình, bóng xe, cỏ và vỉa thì có **cùng chữ ký** với vật thật gần: to, sát đáy hoặc mép, điểm 0,5–0,67. Luật chỉ dựa vào kích thước một khung nên không phân biệt được hai loại, đành chặn cả hai. Ngưỡng 0,5 và 55% được chọn chỉ dựa trên đo báo nhầm (`FrameDetector.kt:31-35`, `adas-hil-46.md`).
4. **Vì sao không có gì bù lại?** Vì quyết định nằm ở từng khung đơn lẻ:
   - Box bị loại thì bị vứt trước tracker, nên track đã thấy ở 2–5 m rồi tiến lại gần chỉ được giữ hold 1,15 s (FRONT) hoặc 2,8 s (hai bên) rồi tắt. Không có luật "đã thấy, đang lại gần, giờ quá to thì vẫn còn đó".
   - Không có kênh cảm biến gần riêng (không có code đọc cảm biến đỗ xe qua CAN).
   - Đo cự ly fisheye chỉ hợp lệ trong 1,6–3,2 m.
   - Đứng yên thì tần suất quét hai bên giãn tới khoảng 7,2 s.
5. **Vì sao thiết kế như vậy? (gốc rễ)** ADAS được đặt yêu cầu và chỉnh cho cảnh báo va chạm khi đang chạy (2–50 m, thang 20/10/5 m và TTC). **Cự ly gần (< 2 m, đỗ xe, kẹt xe) chưa từng có yêu cầu, chỉ tiêu hay dữ liệu thử.** Bộ 6 clip với 4.412 khung không có vật nào < 2 m. Mọi lần siết lọc báo nhầm (0,32 → 0,5, LARGE, LARGE_UP, CURB) được đo bằng FP/phút trên clip không có vật gần, nên cái giá phải trả là bỏ sót vật gần chưa bao giờ hiện ra trong số liệu.

## 5. Phương án (chủ chọn)

Mục tiêu: có cảnh báo RED khi vật đã xác nhận tiến vào < 1 m, hoặc ít nhất giữ RED cho tới khi vật rời đi; không tăng báo nhầm ban ngày. Trên tinh thần an toàn: **thà giữ RED lâu hơn một chút với vật thật còn hơn tắt**, nhưng **không được sinh RED từ cảnh trống**.

### Phương án 1 (đề xuất): near latch trong tracker

Sửa gì:

- `FrameDetector.kt:365-377`: box bị `LARGE`, `LARGE_UP` hoặc `CURB` (đã qua ngưỡng điểm) không vứt nữa, mà đưa vào danh sách `nearEvidence` (ví dụ `lastNearEvidence`). `SMALL` và `EDGE_FAR` vẫn vứt. Nên tách lambda lọc thành hàm thuần để test được trên JVM.
- `Tracker.update` (`Tracker.kt:145-245`) nhận thêm `evidence`:
  - (i) **Keep-alive**: track đã xác nhận, chưa match, có `distanceM ≤ NEAR_LATCH_M`, mà có evidence chồng lên (IoU ≥ 0,3 hoặc chứa tâm) thì coi như vẫn thấy: `lastMs = now`, `consecutiveMisses = 0`. Giữ nguyên box và khoảng cách cũ, không lấy hình học từ box to, gắn cờ `near`.
  - (ii) **Score-drop latch**: track đã xác nhận, `distanceM ≤ NEAR_LATCH_M`, `closingMps ≥ CLOSING_MIN_MPS`, bị mất khỏi tầm quét thì hold kéo dài thành `max(hold, NEAR_LATCH_MS)`.
  - Evidence **không bao giờ tạo track mới**: đoạn `Tracker.kt:175-184` giữ nguyên.
- `Warning`: thêm cờ `near` để nhãn hiện "rất gần" hoặc "< 1 m" thay vì số sai (FRONT người ở 1 m đang hiện "3 m"); mức RED.
- `ScreenCaptureService.kt:1542, 1576-1586`: truyền `detector.lastNearEvidence` vào các `tracker.update`.

Số liệu trước/sau trên clip:

- Keep-alive kích hoạt **8/1.376** dòng evidence, toàn bộ trên SUV thật ở 17-08-05 LEFT khung 39–47 (track sống liền mạch thay vì chỉ dựa vào hold).
- Track mới do box to: **0** trước và **0** sau, nhờ cách thiết kế.
- Score-drop latch: các track xác nhận ≤ 3 m và đang lại gần trong clip chỉ gồm PEDESTRIAN đêm RIGHT khung 34–36 (2,98 → 2,67 m, chưa xác minh, khả năng là báo nhầm). Nếu `NEAR_LATCH_MS ≤ 2,8 s` thì hai bên không kéo thêm. FRONT tăng thêm tối đa `NEAR_LATCH_MS − 1,15 s`.
- Tình huống thật < 1 m chưa có clip nên chưa đo được trước/sau.

Rủi ro:

- RED có thể còn tới `NEAR_LATCH_MS` sau khi vật thật đã đi, nếu vật rời nhanh mà SSD không thấy lúc rời. Đây là đánh đổi chấp nhận được.
- Box báo nhầm to chồng lên một track thật ≤ 3 m sẽ kéo dài track thật đó, nhưng không đổi khoảng cách.
- Box ego shadow (điểm 0,43–0,67; trong `adas-hil-46.md` con số 43–49% là **điểm**, không phải diện tích) khi không có track trước đó vẫn bị chặn như hiện nay.

Không chữa được:

- Vật **xuất hiện sẵn** < 1 m mà chưa từng được track: người bước ra sát cản, xe đỗ sát khi vừa bật máy.
- FRONT khi SSD mù cả ở 2–3 m (xe van): không có track nào để giữ.
- Vật không thuộc lớp COCO.

Test JVM (`TrackerTest`, `WarningFilterTest`):

1. Track CAR xác nhận đi từ 2,5 → 2,0 m (đang lại gần), sau đó 5 tick chỉ có evidence LARGE chồng lên: track còn, RED, `consecutiveMisses == 0`.
2. Evidence LARGE mà không có track trước: 0 track. Đây là ca ego shadow, box 0,67 điểm, 117% tile.
3. Evidence chồng lên track ở 6 m: không latch (cổng khoảng cách).
4. Track đang rời xa bị mất: hết hạn hold như cũ.
5. Hết `NEAR_LATCH_MS` mà không còn evidence: track thành ghost.
6. Hàm lọc thuần: LARGE, LARGE_UP và CURB vào evidence; SMALL và EDGE_FAR không.

Chủ cần chốt: `NEAR_LATCH_M` (đề xuất 3 m), `NEAR_LATCH_MS` (đề xuất 3 s cho FRONT, giữ 2,8 s cho hai bên) và chữ trên nhãn.

### Phương án 2: nới LARGE_UP cho hai bên

Sửa gì: `FrameDetector.kt:368-369`, đổi `MAX_BOX_AREA_FRAC * upright.w * upright.h` thành một hằng riêng `SIDE_TILE_MAX_FRAC = 0.90f`. `LARGE` 55% khung, CURB và FRONT giữ nguyên.

Số liệu trên clip: thêm **5/1.350** box qua lọc (17-08-05 LEFT khung 41, 45–47 và 17-48-57 LEFT khung 25), **cả 5 đều trên xe thật** khoảng 2 m. Box báo nhầm có diện tích trung vị 117% tile; 1.345 box vẫn bị chặn.

Lý thuyết: sườn ô tô qua được tới khoảng 1,0 m (86% tile), xe máy tới khoảng 0,6 m; ở 0,5 m vẫn bị chặn (100% tile).

Rủi ro: hai bên xác nhận ngay hit đầu và ≤ 4 m là RED, nên mỗi box báo nhầm lọt qua thành một RED điểm mù. Tập 4.412 khung chưa thấy box nào như vậy, nhưng tập này nhỏ. Không giúp FRONT và REAR.

Test: tách luật upright thành hàm thuần. Box 86% tile thì qua, 95% tile thì chặn, box tràn letterbox (đáy > 108 + 2) thì chặn.

Phương án này rẻ (1 hằng số) và **bổ sung tốt cho phương án 1**, nhưng một mình nó không đạt mục tiêu < 1 m.

### Phương án 3: kênh gần riêng, không qua SSD

Có hai hướng:

- (a) Cảm biến đỗ xe qua CAN, nếu VF3 có và ra CAN. Hiện chưa có dòng code nào; cần chủ xác nhận và ghi một mẫu CAN.
- (b) Phát hiện "có vật sát xe" bằng ảnh ở dải đáy mỗi tile: so với mặt nạ thân xe tĩnh (`static_body_mask`) và chuyển động. Chỉ hiện chip "VẬT SÁT XE", không hiện khoảng cách.

Đây là hướng duy nhất phủ được vật xuất hiện sẵn ở < 1 m và vật ngoài lớp COCO. Đổi lại công lớn nhất, cần bộ clip có vật ở 0,3/0,5/1 m, và dễ báo nhầm (bóng, vũng nước, đèn đêm) nếu làm bằng ảnh. Chưa đề xuất làm trước khi có dữ liệu.

### Đề xuất

Làm theo thứ tự:

1. **Bước 0**: chủ quay clip thử (mục 6).
2. Phương án 1.
3. Đo lại; nếu hai bên vẫn hụt ở 1–2 m thì thêm phương án 2.

Phương án 3 chỉ làm khi chủ xác nhận vật bị sót là tường/cột hoặc vật xuất hiện sẵn sát xe.

## 6. Cần chủ trả lời và dữ liệu cần có

1. Tình huống cụ thể khi thấy lỗi: camera nào (trước, sau, trái, phải), đang chạy, kẹt xe hay đỗ, số P/D/R? Lưu ý ở số R thì Camera2 nhường cho app 360 gốc nên ADAS dừng.
2. Vật là gì: ô tô, xe máy, người hay **tường, cột, barie**? Nếu là vật không phải xe hay người thì SSD COCO không bao giờ thấy, và chỉ phương án 3 giúp được.
3. "Không nhận diện" nghĩa là **không có box hay cảnh báo nào**, hay **có box nhưng số không xuống dưới 1 m hoặc sai** (FRONT người ở 1 m hiện "3 m", ô tô gần hiện "1 m")?
4. VF3 của chủ có cảm biến đỗ xe không, và có tín hiệu trên CAN không?
5. Clip đo chuẩn: VF3 hoặc người đứng ở 0,5/1/1,5/2 m có đo thước, chính giữa và lệch 1 m, trước mỗi camera, cả ngày lẫn đêm. Thêm một lượt xe tiến chậm tới vật từ 5 m xuống 0,5 m. Thiếu bộ này thì không có số trước/sau cho < 1 m.

## 7. Tái lập

```sh
# Venv riêng ngoài repo, model lấy từ app/src/main/assets
python -m venv venv46 && venv46/Scripts/python -m pip install ai-edge-litert numpy opencv-python-headless
cd F:/za002-360-samples/analysis/near-range-46
../../venv46/Scripts/python replay46.py F:/za002-360-samples/2026-12-17/11-11-59.ts day 1 day.jsonl
../../venv46/Scripts/python summarize46.py day.jsonl       # đếm theo lý do loại
../../venv46/Scripts/python viz46.py <clip.ts> day.jsonl out.jpg 100 1200   # vẽ box
../../venv46/Scripts/python geom46.py                      # bảng lý thuyết mục 2 (geom46.txt)
```

JVM test hiện có (không đổi code): `./gradlew :app:testDebugUnitTest --tests '*Adas*' --tests '*WarningFilter*' --tests '*TrackerTest*' --tests '*RoiTest*'` cho kết quả 70 test, 0 fail (10 lớp). Không có tiền tố `:app:` thì lệnh fail ở `:autocan-sim` vì không có test khớp filter. Worktree mới cần `local.properties` (không commit).
