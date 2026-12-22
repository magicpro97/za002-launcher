# Điểm mù VF3 · bản 203, nền 12973e8

**Cổng chặn đã xác định trong mã** là điều kiện RED của banner bên ở ui/AdasHudLogic.kt:134–139 trên nền 201. Xe 7,5 m chạy song song không xi-nhan đã có cung cam nhưng không có chữ. Chưa có log chuyến đi của owner để kết luận SSD có nhận được xe cụ thể đó hay không.

## Theo dấu một khung hình

Các đường dẫn dưới đây tính từ app/src/main/java/com/magicpro97/za002launcher, số dòng của bản 203 trừ khi ghi khác.

- **Nguồn và chế độ** — detect/DetectGate.kt:38–52, detect/ScreenCaptureService.kt:1244–1263,1285–1310,1892–1914. Camera thật cần ADAS hoạt động, nguồn Tách 2×2 và ADAS 4 phía để phân tích trái/phải. Góc xem không chọn hướng suy luận. Chụp màn hình và nguồn đơn chỉ tạo nguy cơ trước. Tắt màn hình, chỉ preview hoặc vào R ngừng luồng thường.
- **Tốc độ và lịch** — detect/SurroundAdasScheduler.kt:99–130,175–185. Không có tốc độ tối thiểu. Mỗi bên một lượt trong 6 nhịp, từ 70 km/h một trong 9. Xi-nhan đơn ưu tiên bên đó mỗi 2 nhịp. FRONT RED khóa về trước, ORANGE cũng khóa khi không có xi-nhan đơn. Ở 0 km/h sau 5 s khoảng cách nhịp tối thiểu 1,2 s, nhiệt độ có thể kéo dài thêm. Khung trùng chữ ký có thể bị bỏ qua, dữ liệu bên cũ quá 5,6 s bị dọn khi xử lý khung tiếp (detect/ScreenCaptureService.kt:254–255,1246–1263,1402,1463–1473,1563–1577, detect/Tracker.kt:37).
- **Detector** — detect/FrameDetector.kt:19–27,139–156,323–376,445–465. Vùng gần bên thường x 6–94%, y 0–80%, có cắt riêng theo cấu hình camera dựng đứng. Điểm gần ≥0,50, xa ≥0,28 chỉ cho crop xa phía trước, ngoại lệ tối chỉ cho sau. Sau NMS, cùng bộ lọc boxReject với isValidBox ở detect/Warning.kt:54–78 loại cạnh dưới 21 px trên đầu vào SSD, diện tích trên 55%, chạm ≥3 mép hoặc vỉa hè phía sau. Khoảng cách là ước lượng đã hiệu chỉnh (detect/Warning.kt:81–105).
- **Xác nhận** — detect/ScreenCaptureService.kt:315–330,1547–1558 và detect/Tracker.kt:43–63,149,175–183,237–242. FRONT mặc định 3 hit, nhận ngay nếu điểm ≥0,42 hoặc ≤18 m, crop xa ≥0,32 có thể cần 2. Hai bên và sau chỉ cần 1 hit ≥0,34 sau detector. Hạ ngưỡng tracker không cứu được box bị SSD loại.
- **Cờ trên box** — detect/Tracker.kt:280–286 và detect/Warning.kt:108–154,189–195. Cần chiều rộng dương, ≤6 m và tâm x <25% hoặc >75%. Closing dưới 0,5 m/s làm TTC null, không chặn blind. Badge ưu tiên ĐIỂM MÙ trước VA CHẠM. detect/OverlayRenderer.kt:105–115 chỉ vẽ ký hiệu. HUD phía trước kiểm tra blind và ≥ORANGE, còn va chạm cần RED, không blind và TTC ≤1,5 s (ui/AdasHudLogic.kt:127–153).
- **Camera bên** — detect/SurroundAdasScheduler.kt:32–33,210–246 tính ORANGE khi ≤12 m hoặc đã ≥ORANGE, RED khi ≤4 m hoặc xi-nhan cùng bên trong vùng. Xe có thể nằm giữa ảnh bên. Không dùng cờ blind của góc ảnh trước để lọc lại. Cung và khung cam đã hoạt động ở ui/CarStatusPane.kt:1770–1788,1988–2026 và detect/CameraOverlayHost.kt:749–779.
- **Thay đổi** — ui/AdasHudLogic.kt:139–180 và ui/CarStatusPane.kt:2105–2120 thêm banner vàng ĐIỂM MÙ TRÁI/PHẢI cho xe trong 12 m ở mức ORANGE, lấy xe gần nhất trong tối đa bốn track mỗi bên, bỏ người đi bộ và track đang giữ sau lần mất dấu. Giữ thứ tự các cảnh báo đỏ và góc trước. Dùng âm báo điểm mù thường nếu bật tiếng. Không đổi ngưỡng va chạm, tracker, detector hay camera sau.

## Kiểm trên VF3

Bật ADAS, Tách 2×2 và ADAS 4 phía. Trên màn hình chính chọn AR trước, 4 Cam hoặc mô phỏng (ui/CarStatusPane.kt:714–750,1201–1209,1361–1384,1850–1874). Không cần mở 360 toàn màn hình. Khi đỗ ngoài số R, để xe khác đi ngang từng bên, không xi-nhan, chờ ít nhất một chu kỳ quét. Khi thử chạy chậm dưới 70 km/h ở khu vực kiểm soát, nhờ người đi cùng quan sát xe song song. Kiểm chữ đúng bên khi khoảng cách **ước lượng** trên 4 đến 12 m, chuyển đỏ khi bật xi-nhan cùng bên, hết khi đường trống. Nếu thiếu chữ, ghi lại bộ đếm L/R và Box trong chẩn đoán cùng góc xem, tốc độ và trạng thái cảnh báo trước. Cần video và log thực để đo độ trễ, bỏ sót và báo giả.

## Replay trước và sau

Giả lập API 33, debug 12973e8 và cùng mã ứng dụng sau sửa trước khi đóng gói. AdasHarnessTest mặc định chỉ tạo FRONT. Dùng biến thể instrumentation tạm chạy từng ảnh detect-proof/in độc lập qua FrameDetector.detect(bitmap, side = ...), Tracker mới theo từng hướng, evaluateSideRisk và selectEmergencyAlert. Không crop xa, không cameraSlot, không xi-nhan. Mỗi ảnh làm đầu vào FRONT rồi LEFT riêng biệt, không giả định đây là hai góc đồng thời trên VF3. Cả hai lượt instrumentation đều OK. Bảng ghi số box sau NMS → giữ lại như nhau ở cả hai bản, chữ suy từ trạng thái HUD, không phải ảnh chụp UI.

| Ảnh | FRONT | LEFT | Banner trước → sau |
|---|---|---|---|
| blindspot.jpg | 3→1, CAR 2,39 m giữa ảnh | 5→1, CAR 8,92 m (1124,457)–(1314,566) | FRONT không đổi, không TTC. LEFT không có → ĐIỂM MÙ TRÁI · 9m, vàng |
| lane.jpg | 5→0 | 2→0 | Không → không |
| 4lop.jpg | 9→0 | 10→0 | Không → không |
| car-near.jpg, car-near-r60.jpg, car-far.jpg | 0→0 mỗi ảnh | 0→0 mỗi ảnh | Không → không, không cải thiện nhận diện |
| proof-bus.jpg | 3→3 | 3→3 | Giữ nguyên ĐIỂM MÙ 1 m ở FRONT, ĐIỂM MÙ TRÁI 1 m đỏ ở LEFT |

Với blindspot.jpg, badge trên chính box LEFT vẫn null vì 8,92 > 6 m. Thay đổi nằm ở banner HUD. Ảnh tĩnh không đo được chu kỳ quét, hiện tượng khóa FRONT, chuyển động thực hay độ chính xác khoảng cách của camera bên.
