# ADAS VF3: khoảng cách và bằng chứng mép làn

Camera trước QUAD hỗ trợ đo gần trên slot mặc định, F1 xoay 270° và F0 thẳng đứng, không lật. F0 thẳng đứng chỉ bổ sung đo khoảng cách, giữ nguyên điều kiện bật BEV. Bảng nghịch đảo góc lấy từ đa thức fisheye của ivicar, đã đối chiếu với BRP FRONT. Pitch 19° và chiều cao 0,483 m là giả định từ nghiên cứu DVR. Phép đo HYBRID yêu cầu cả điểm tiếp đất và chiều cao góc nằm trong 1,6–3,2 m, sai khác trong phạm vi bất định kết hợp. Dải này chưa có kiểm định độc lập trên xe.

Khi thiếu phép đo gần hợp lệ và CSV, xe con phía trước dùng 1,48 × raw^1,43 theo ba mốc owner báo ngày 21/12/2026. Các lớp và hướng khác giữ thang đo gốc. Kết quả giới hạn trong 1,2–150 m trước tracker. Nhãn, bản đồ và cảnh báo dùng chung khoảng cách sau lọc. Trường range trong heartbeat detect ghi raw/cal (m) và nguồn trước khi lọc cho mục tiêu gần nhất ở lần phát hiện FRONT gần nhất trong cửa sổ. Replay TSV ghi từng hit trong cột ranges theo thứ tự lớp, raw, cal, nguồn.

Tùy chọn CSV v1 tương thích ngược, một dòng ASCII dài tối đa 256 byte: v1,quadrant,rotation,flip,y2,y5,y10. Đặt trong app external files với tên adas-fisheye-front.csv nếu đã có cấu hình phù hợp. Quadrant TL/TR/BL/BR tương ứng 0/1/2/3; rotation 0/90/180/270; flip 0/1/2/3 tương ứng không/ngang/dọc/cả hai sau xoay. Các mốc Y là tỷ lệ trong ô đã dựng thẳng theo Camera Map và phải thỏa 0<y10<y5<y2<1. App dùng override trong miền đã định khi slot trùng. Tệp thiếu/sai dùng phép đo mặc định nếu có profile phù hợp.

BEV dựng từng mép từ các ridge độc lập khi xe di chuyển. Mép đơn chỉ hiện ở camera, không tạo corridor hay cảnh báo lệch làn. LaneDepartureTracker giữ nguồn cặp mép primary và điều kiện CAN hiện có. Khi gear P hoặc không có tín hiệu chuyển động, BEV hủy trạng thái mép. Các nguồn camera chưa có profile tiếp tục dùng đường nhận diện cũ.

Nguồn hình học: [OpenCV fisheye camera model](https://docs.opencv.org/4.x/db/d58/group__calib3d__fisheye.html).
