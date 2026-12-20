# ADAS VF3: khoảng cách và bằng chứng mép làn

Cam trước trong Camera2 QUAD có ước lượng gần mặc định cho slot mặc định của Launcher và slot đã dùng trong nghiên cứu (quadrant 1, xoay 270°, không lật). Renderer dùng khoảng cách mới kèm dấu xấp xỉ khi có giá trị. Giữ số cũ khi hình bị cắt, mục tiêu ngoài vùng đã khảo sát hoặc các ước lượng không nhất quán. Các heartbeat ghi nguồn, sigma và lý do fallback. SSD MobileNet V1 vẫn là detector.

Bảng nghịch đảo góc lấy từ đa thức fisheye của ivicar, đã đối chiếu với BRP FRONT. Pitch 19° và chiều cao 0,483 m là prior từ nghiên cứu DVR. Dải nghiên cứu 1,6–3,2 m lấy từ kích thước tham chiếu gần, chưa có kiểm định ngoài xe. Sigma biểu diễn độ bất định kỹ thuật. HUD dùng nó để chọn giá trị hiển thị có điều kiện. Ngưỡng phát cảnh báo và TTC tiếp tục dùng khoảng cách legacy trong khi chờ kiểm định ngoại tham số và ground truth độc lập.

Tùy chọn CSV v1 tương thích ngược, một dòng ASCII dài tối đa 256 byte: v1,quadrant,rotation,flip,y2,y5,y10. Đặt trong app external files với tên adas-fisheye-front.csv nếu đã có cấu hình phù hợp. Quadrant TL/TR/BL/BR tương ứng 0/1/2/3; rotation 0/90/180/270; flip 0/1/2/3 tương ứng không/ngang/dọc/cả hai sau xoay. Các mốc Y là tỷ lệ trong ô đã dựng thẳng theo Camera Map và phải thỏa 0<y10<y5<y2<1. App dùng override trong miền đã định khi slot trùng. Tệp thiếu/sai dùng phép đo mặc định nếu có profile phù hợp.

BEV dựng từng mép từ các ridge độc lập khi xe di chuyển. Mép đơn chỉ hiện ở camera, không tạo corridor hay cảnh báo lệch làn. LaneDepartureTracker giữ nguồn cặp mép primary và điều kiện CAN hiện có. Khi gear P hoặc không có tín hiệu chuyển động, BEV hủy trạng thái mép. Các nguồn camera chưa có profile tiếp tục dùng đường nhận diện cũ.

Nguồn hình học: [OpenCV fisheye camera model](https://docs.opencv.org/4.x/db/d58/group__calib3d__fisheye.html).
