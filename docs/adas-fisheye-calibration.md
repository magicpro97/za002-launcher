# ADAS: hiệu chuẩn khoảng cách camera trước

Bản này chỉ ghi log so sánh LUT với ước lượng pinhole; **không đổi** khoảng cách hiển thị, TTC hay ngưỡng cảnh báo dựa trên khoảng cách. Chưa có số đo thước thật trên xe và APK không chứa hệ số mặc định. LUT chỉ nội suy tuyến tính giữa các mốc 2–5–10 m cho camera trước ở chế độ Camera2 `QUAD_2X2`, xe đỗ trên mặt phẳng, trong dải giữa ảnh (`0.45 ≤ x/W ≤ 0.55`). Không dùng cho camera khác, vật ngoài dải đã đo, hoặc đường dốc.

## Việc chủ xe cần làm

1. Đỗ xe trên mặt bằng an toàn; giữ nguyên vị trí camera, góc chỉnh, hướng lật và nguồn hình. Dùng thước đo từ hình chiếu của mép cản trước xuống mặt đất dọc trục giữa xe, đánh dấu **2 m, 5 m, 10 m**. Nếu mốc gần khuất dưới cản hoặc không nhìn được đúng điểm chạm đất, dừng hiệu chuẩn, không điền ước lượng.
2. Lưu ảnh nguồn camera **trước**, lấy đúng ô từ mosaic, xoay và lật theo Camera Map như ảnh ADAS (không dùng ảnh đã zoom/crop ở pane). Đo tung độ điểm chạm đất trên từng mốc từ mép trên ảnh đã dựng thẳng; chia cho chiều cao toàn ô, không chia cho chiều cao ROI hoặc khung 300×300 của SSD. Đo vài khung mỗi mốc, lấy trung vị. Phải có `0 < y10 < y5 < y2 < 1`.
3. Tạo `adas-fisheye-front.csv` (một dòng ASCII tối đa 256 byte), thay **tất cả** tên trường sau bằng số đo và cấu hình thực: `v1,quadrant,rotation,flip,y2,y5,y10`. `quadrant`: TL=0, TR=1, BL=2, BR=3; `rotation`: độ xoay chiều kim đồng hồ (0/90/180/270); `flip`: 0=không, 1=ngang, 2=dọc, 3=cả hai sau xoay. Dùng dấu chấm thập phân. Đặt file tại `/sdcard/Android/data/com.magicpro97.za002launcher/files/adas-fisheye-front.csv` qua ADB rồi khởi động lại dịch vụ ADAS. Mỗi phiên chỉ đọc file một lần; file thiếu/sai hoặc camera map không khớp thì không có phép đo LUT.
4. Kiểm tra log `fisheye config=shadow`. Dùng mục tiêu xe đứng yên, ở giữa, thấy rõ chân tiếp đất; mỗi heartbeat có thể ghi `fisheye y=… pinholeM=… lutM=…`. So sánh với thước ở ba mốc và các khoảng cách độc lập giữa mốc; bbox bị cắt đáy ROI, mục tiêu lệch, mất tracking hoặc không có detection không dùng để đánh giá. Không bật LUT cho TTC/cảnh báo trước khi có kết quả ngoài hiện trường và kiểm tra sai số.

## Theo dõi độ nhạy

Heartbeat `laneFits=<chuẩn>/<vạch mờ>/<không có>` đếm lần fit ở camera trước quad; `lane=ok/off` là trạng thái overlay, khác số fit thô. Fit vạch mờ chỉ dùng để hiển thị, không kích hoạt cảnh báo lệch làn. `dimRear=<khung tối>/<box dưới 0.50>` đếm khung camera sau đủ điều kiện và box được giữ sau NMS/lọc hình học, không phải số xe đã được xác nhận. So sánh các chỉ số theo cùng điều kiện ban ngày/ban đêm và đối chiếu với video có nhãn trước khi kết luận về báo nhầm.
