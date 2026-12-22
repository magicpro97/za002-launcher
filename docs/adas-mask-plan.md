# Vạch thân xe: để ADAS bỏ qua cản trước, cản sau và vùng bánh

Chủ hỏi ngày 22/12/2026: "Camera thường xuyên nhận nhầm cản trước, cản sau, và 4 bánh xe, có thể cho tôi đường thẳng để đánh dấu các vị trí này, để cam không quét khu vực này nữa". Vòng này chỉ điều tra và lập kế hoạch, không sửa code. Base `a631e9a`.

Nhãn: **[code]** đọc từ mã nguồn, **[replay]** đo trên clip DVR, **[lý thuyết]** là phép chiếu hình học.

## Tóm tắt

- **Làm được, và nên làm bằng một vạch gấp khúc cho mỗi camera, không phải hình chữ nhật.** Trên cả 4 camera, thân xe là một vòng cung ở đáy ảnh. Phần dưới vạch là thân xe. Một vạch 7 điểm mỗi camera là đủ.
- **Lỗi chủ báo chưa tái hiện được trên clip.** Trong 6 clip (4.412 khung × 4 camera), không box nào được giữ lại nằm chủ yếu trên thân xe: 0/5.246, và box lấn nhiều nhất chỉ 11% diện tích. Vì vậy chưa thể hứa công cụ này sửa hết lỗi. Cần ảnh hoặc log của đúng lúc báo nhầm (mục 6).
- **Luật đề xuất:** bỏ box nếu từ 50% diện tích trở lên nằm dưới vạch. Với vạch mẫu, luật này bỏ 0 box đang được giữ trên 6 clip. Theo lý thuyết, nó không bỏ ô tô hay người từ 0,3 m trở ra.
- **Ước lượng khoảng 155 dòng main**, vượt 150, nên chia hai vòng: lọc và lưu trước, màn kéo vạch sau.

## 1. Nguồn báo nhầm

### Thân xe nằm ở đâu [replay]

Tọa độ là tỷ lệ 0–1 trong khung 320×180 đã dựng thẳng theo `CameraMap`. Y đo từ trên xuống. Ước lượng bằng mắt từ ảnh trung vị 82 khung và 4 clip, rồi vẽ đè lên 3 clip để kiểm (`ego-mask/line.jpg`): vạch bám sát mép thân xe.

| Camera | x=0,05 | 0,20 | 0,35 | 0,50 | 0,65 | 0,80 | 0,95 | Thân xe chiếm |
|---|---|---|---|---|---|---|---|---|
| FRONT, cản và nắp trước | 0,60 | 0,80 | 0,87 | 0,89 | 0,87 | 0,79 | 0,62 | 21% |
| REAR, cản sau | 0,42 | 0,72 | 0,88 | 0,93 | 0,90 | 0,78 | 0,45 | 26% |
| LEFT, sườn trái | 0,68 | 0,83 | 0,87 | 0,87 | 0,78 | 0,62 | 0,35 | 28% |
| RIGHT, sườn phải | 0,35 | 0,58 | 0,77 | 0,84 | 0,84 | 0,77 | 0,62 | 31% |

**Không thấy rõ lốp của xe mình** trên các khung đã xem. Camera hai bên thấy cửa, hốc bánh và mép dưới thân xe, đều nằm dưới vạch. "4 bánh xe" chủ thấy có thể là vùng này, hoặc là bánh của xe khác. Cần ảnh để biết.

### Phần thân xe SSD đang nhìn thấy [code]

- FRONT quét y 0,12–0,84 và REAR quét 0–0,84 (`FrameDetector.kt`, `nearRoi`). Phần giữa của cản đã bị cắt, nhưng hai góc cản vẫn lọt vào.
- LEFT và RIGHT với map của chủ (L2/270°, R3/90°) chỉ quét y 0–0,60 (`uprightSideRoi`). Thân xe chỉ lọt ở một góc: LEFT bên phải ảnh, RIGHT bên trái ảnh.
- Nếu map khác, `uprightSideRoi` trả null và hai bên quét tới 0,80, tức nhìn thấy nhiều thân xe hơn. `CameraMap.DEFAULT` đặt RIGHT ở ô 1 nên rơi vào trường hợp này. **Cần xác nhận map đang chạy trên xe.**

### Box nằm trên thân xe [replay]

Dùng lại kết quả `latch-run-03` (đúng luật hiện tại), tính phần diện tích box nằm dưới vạch:

| Nhóm box | Số box | Lấn nhiều nhất | ≥ 10% | ≥ 50% |
|---|---|---|---|---|
| Được giữ, FRONT | 1.939 | 6% | 0 | **0** |
| Được giữ, REAR | 2.838 | 2% | 0 | **0** |
| Được giữ, LEFT | 294 | 0% | 0 | **0** |
| Được giữ, RIGHT | 175 | 11% | 1 | **0** |
| LARGE, LARGE_UP, CURB (đã bị loại sẵn) | 1.371 | 22% | 212 | 0 |
| Điểm 0,25–0,5 (dưới ngưỡng) | 80.709 | 100% | 11.690 | 162 |

- Trong 162 box dưới ngưỡng nằm trên thân xe, 151 box ở LEFT, chủ yếu là "người" tại góc hốc bánh (x 0,8–0,9, y 0,3–0,6). Điểm cao nhất của cả nhóm là 0,31, còn xa ngưỡng 0,5.
- Tức là **SSD có nhìn nhầm thân xe thành vật**, nhưng trên 6 clip điểm chưa đủ để báo. Trên xe thật (nắng gắt, phản chiếu, đèn đêm) điểm có thể cao hơn. Đây là suy đoán, chưa có bằng chứng.
- Loại box to ôm cả mặt đường lẫn thân xe chỉ lấn tối đa 22%, nên **vạch này không bắt được chúng**. Phần lớn đang bị luật kích thước loại sẵn. Nếu thứ chủ thấy là loại này thì phải sửa chỗ khác.

## 2. Lọc ở đâu, lọc thế nào

### Đề xuất: bỏ box, trước NMS

Trong `FrameDetector.detect`, ngay sau khi gom box của các tile và trước bước bỏ mảnh far tile:

- Hàm thuần `bodyShare(box, line)`: lấy mẫu theo cột pixel, cộng phần chiều cao box nằm dưới vạch, chia cho diện tích box.
- `bodyShare ≥ 0.5` thì bỏ box, ghi lý do mới `BoxReject.BODY` vào `DetectionStats`.
- Áp cho cả `nearRows`, để box trên thân xe không xóa nhầm mảnh far tile.

| Thành phần | Tác động |
|---|---|
| NMS | Box thân xe điểm cao không còn đè mất box thật chồng lên nó. Đây là lý do lọc trước NMS. |
| Tracker | Chỉ nhận ít box hơn. Track cũ trên thân xe tự hết theo thời gian giữ. Không sửa `Tracker.kt`. |
| Near latch | Box bị bỏ vì `BODY` không vào `lastNearEvidence`, nên thân xe không giữ track sống. Trên clip không mất evidence nào (lấn nhiều nhất 22%). |
| NearField | Không đổi. Kênh này đọc byte CAN trong `Vf3UsbCan`, không qua detector. |
| Heartbeat | Chuỗi `drop=` thêm một số. Phải sửa một dòng kỳ vọng ở `WarningFilterTest.kt:159`. |

### Vì sao 50% diện tích

- Điểm giữa box thì đơn giản hơn, nhưng dễ sai với box cao và hẹp ở góc, nơi vạch dốc.
- [lý thuyết] Chiếu ô tô và người vào 4 camera ở 0,1–2 m, lệch ngang tối đa 1,5 m. Phần box lấn dưới vạch nhiều nhất:

| Khoảng cách từ camera | Lấn nhiều nhất | Bị bỏ ở ngưỡng 50%? |
|---|---|---|
| 0,1 m | 77% | **Có**, ở góc REAR, LEFT và RIGHT |
| 0,3 m | 40% | Không |
| 0,5 m | 15% | Không |
| 1 m trở lên | 0% | Không |

Tư thế camera REAR và hai bên trong phép chiếu là ước lượng, và phép chiếu giả định SSD trả box ôm vừa khít vật.

### Phương án khác: tô đè vùng thân xe trước khi đưa vào SSD

Phương án này đúng nghĩa đen "không quét khu vực này". Đã thử trên 1/10 số khung của cả 6 clip:

| | Không tô | Tô đen | Tô xám |
|---|---|---|---|
| Box được giữ: FRONT / REAR / LEFT / RIGHT | 196 / 285 / 32 / 17 | 196 / 288 / 32 / 17 | 196 / 284 / 32 / 17 |
| Box được giữ xuất hiện thêm / mất đi | – | 4 / 1 (REAR) | 0 / 1 (REAR) |
| RIGHT LARGE_UP | 113 | 97 | 109 |

Tô đè làm đổi điểm của cả box ở ngoài vùng tô. **Chưa chọn**, vì lợi ích trên clip nhỏ và khó đoán hơn. Giữ làm bước dự phòng (tô xám) nếu ảnh của chủ cho thấy box báo nhầm chỉ lấn một phần lên thân xe. Khi đó dùng lại nguyên vạch đã lưu.

## 3. Công cụ kẻ vạch

### Không dùng lại được cơ chế nào nguyên vẹn

| Có sẵn | Vì sao không đủ |
|---|---|
| `QuadTileCalibration` (thu phóng, xoay, dịch) | Chỉ đổi cách hiển thị, detector không đọc. |
| `QuadTileInset` ("Cắt mép cam") | Chỉ đổi hiển thị, cắt thẳng theo cạnh, tối đa 25%. Cắt thẳng 25% đáy vẫn sót hai góc và mất mặt đường ở giữa. |
| `adas-fisheye-front.csv` | Phải chép tệp vào máy, và chỉ cho camera trước. |
| Kéo trên màn 360 (`CameraOverlayHost.onTouchEvent`) | Kéo đang dùng để chỉnh khung và đổi chỗ camera. Thêm chế độ thứ ba ở đây dễ hỏng. |

Phần dùng lại được: mẫu lưu `encode`/`decode` của `QuadTileInset` trong `CarPrefsRepository`, `editWhileParked`, và khung xem trực tiếp `CameraGlTextureView`.

### Cách chủ sử dụng

1. Đỗ xe, vào Cài đặt camera, bấm nút mới **"Vạch thân xe"** cạnh "Cắt mép cam" (`LauncherSettingsDialog.kt:432`).
2. Chọn Trước, Sau, Trái hoặc Phải. Hình trực tiếp hiện một camera, có sẵn vạch mẫu với 7 chấm.
3. Kéo chấm lên hoặc xuống cho khớp mép thân xe. Vùng bị bỏ qua được tô mờ.
4. **Lưu** để bật cho camera đó, **Tắt** để xóa vạch. Không cần thêm công tắc riêng.

Chấm chỉ di chuyển lên xuống, vị trí ngang cố định, nên vạch không thể tự cắt nhau.

### Lưu và đọc

- Khóa DataStore: `adas_body_line_FRONT`, `_REAR`, `_LEFT`, `_RIGHT`. Giá trị là 7 số phần trăm, ví dụ `60:80:87:89:87:79:62`. Không có khóa nghĩa là tắt. Chuỗi sai định dạng cũng coi là tắt.
- Lưu theo tên camera, không theo ô. Đổi ô thì vạch đi theo camera. Xoay hoặc lật hình thì phải kẻ lại.
- Đường đọc: `CarPrefsRepository` → `HomeViewModel` (chỗ gọi `updateUserConfig`) → `QuadCameraConfig.bodyLines` → `ScreenCaptureService.runSurroundCameraInference` → tham số mới `bodyLine` của `detect`.
- Chỉ áp khi nguồn là `QUAD_2X2`. Chế độ chụp màn hình và một camera không đổi.
- Thêm khóa vào danh sách sao lưu và khôi phục cài đặt camera.
- Khung kẻ phải hiện trọn ảnh, tắt lệch về đuôi xe (`useRearBiasForSingle = false`), để tỷ lệ chạm trùng tỷ lệ của detector.

### Mặc định

**Tắt cho tới khi chủ bấm Lưu**, vạch mẫu ở mục 1 chỉ hiện sẵn trong màn kẻ. Vạch mẫu lấy từ clip tháng 12, và lắp camera lệch một chút là sai.

### Khối lượng

| Vòng | Tệp | Dòng main |
|---|---|---|
| **1. Lọc và lưu** | `detect/BodyLine.kt` mới (dữ liệu, encode, `bodyShare`, vạch mẫu) | 35 |
| | `FrameDetector.kt`, `Warning.kt` | 13 |
| | `DetectGate.kt`, `ScreenCaptureService.kt`, `HomeViewModel.kt` | 10 |
| | `CarPrefsRepository.kt` | 14 |
| **2. Màn kẻ vạch** | `ui/BodyLineEditor.kt` mới | 70 |
| | `LauncherSettingsDialog.kt`, `HomeUiState.kt`, `MainActivity.kt`, `strings.xml` | 13 |
| **Tổng** | | **khoảng 155** |

Vòng 1 một mình chưa đổi gì cho chủ, vì chưa có nơi để lưu vạch. Nên phát hành sau vòng 2.

## 4. Kiểm thử

**JVM, vòng 1**

- `bodyShare`: box trên vạch cho 0; box dưới vạch cho 1; box bị vạch ngang cắt đôi cho 0,5; box ở góc dốc của FRONT; box rộng 0.
- Luật bỏ: 49% giữ, 50% bỏ; không có vạch thì không bỏ gì.
- `encode`/`decode`: đi và về giống nhau; thiếu số, chữ, ngoài 0–100 đều trả null.
- Prefs: lưu FRONT không đổi REAR; xóa thì về tắt; sao lưu rồi khôi phục giữ đủ 4 camera.
- `WarningFilterTest`: cập nhật chuỗi `drop=`.

**Replay 6 clip, vòng 1**

- Không có vạch: kết quả phải giống hệt từng byte với `latch-run-03`.
- Có vạch mẫu: kỳ vọng bỏ 0/5.246 box được giữ. Phép tính ở mục 1 lọc sau NMS, nên phải chạy lại với lọc trước NMS.

**Trên xe, vòng 2**

- Kéo và lưu 4 vạch, khởi động lại, vạch còn nguyên.
- So chấm trên màn kẻ với tọa độ `kept=` và `reject=` trong log để xác nhận hai hệ tọa độ trùng nhau.

## 5. Rủi ro và giới hạn

- **Vật bị thân xe che thì camera vốn không thấy.** Vạch đặt đúng mép gần như không làm mất gì. Nguy hiểm nằm ở chỗ **kẻ vạch quá cao**: vật thật sát xe sẽ bị bỏ. Màn kẻ cần một câu cảnh báo.
- **Người hoặc xe sát dưới khoảng 0,3 m ở góc xe có thể bị bỏ.** Ở cự ly này SSD vốn đã kém tin cậy (`adas-near-range.md`).
- **Chip "sát xe" từ CAN vẫn chạy bình thường**, kể cả khi có vạch. Nhưng ý nghĩa byte radar trước và sau chưa được kiểm chứng trên xe (`adas-near-field-plan.md`), và kênh này không có hai bên. Không nên coi nó là lưới an toàn thay camera.
- **Vạch không chữa báo nhầm do bóng xe, cỏ, vỉa hè** hay box to chỉ lấn một phần lên thân xe.
- Camera bị xê dịch, xoay hoặc lật thì phải kẻ lại.

## 6. Câu hỏi cho chủ

1. **Xin 2–3 ảnh màn hình lúc báo nhầm**, kèm giờ và log app ngày đó. Log có sẵn tọa độ box (`kept=`). Log ngày 14/12 đang có là bản cũ, chưa ghi. Đây là câu quan trọng nhất: nó cho biết vạch có chữa đúng lỗi không.
2. **Kẻ tay bằng vạch 7 chấm cho mỗi camera có được không?** Đề xuất: có, kèm vạch mẫu để chỉ phải chỉnh nhẹ.
3. **Mặc định tắt tới khi chủ bấm Lưu?** Đề xuất: có.
4. **Giữ chip "sát xe" hoạt động trong vùng này?** Đề xuất: có.

## Tái lập

Trong `F:/za002-360-samples/analysis/near-range-46/ego-mask/`, dùng Python của `F:/za002-adas-research/venv`:

```
python mask62.py filter            # bảng box trên thân xe
python mask62.py draw              # line.jpg
python mask62.py paint gray 10     # tô đè; chạy cả none và black rồi python cmp62.py
python near62.py                   # vật gần lấn dưới vạch
```

Chưa chạy trên xe, chưa chạy instrumentation hay emulator.
