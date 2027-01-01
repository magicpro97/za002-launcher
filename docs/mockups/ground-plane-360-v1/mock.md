# Duyệt riêng phép chiếu ô trái 532 × 720

day-view.png và night-view.png minh hoạ bối cảnh 1600 × 720. Cảnh mô phỏng, bản tối giảm sáng nhân tạo. Ô phải chỉ để định hướng. Không duyệt thay đổi điều khiển, gầm lịch sử hoặc thông số xe trong bước này.

| Trạng thái | Hành vi dự kiến |
|---|---|
| P mới, đứng yên | Chỉ dùng mặt phẳng khi xác minh đủ bốn mắt, đúng xe và luồng. Giữ hình cũ nếu thiếu. |
| Nổ máy ngoài P | Không mở thiết lập. Giữ ưu tiên camera hiện tại. |
| Di chuyển | Không bật tự động giao diện mới. Không chỉnh. |
| Lùi | Giữ ưu tiên OEM, ảnh lùi và vạch nguyên trạng. |
| CAN cũ, ngắt luồng, đổi nguồn | Không dùng lại khung cũ. Hủy phép chiếu khi mất xác minh. Giữ xử lý lỗi sẵn có. |

Không thêm nút hay đổi vùng chạm, Back, tiêu điểm hoặc thời gian hiển thị. Vật cao vẫn kéo dài. Cần duyệt đúng ảnh và phạm vi trước khi nối UI.
