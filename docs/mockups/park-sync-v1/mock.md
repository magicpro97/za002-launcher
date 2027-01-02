# Duyệt một lần • Đồng bộ ô ghép 360, hai xi nhan và lùi

Mẫu thay thế toàn bộ bản trước, theo e2596. overview.png gồm hai cột ngày / đêm, năm hàng mở menu, 360 trước, sau, trái, phải. Mười ảnh day/night tương ứng 1600 × 720. Nền đồ họa minh họa bố cục, không phải ảnh xe, thông số hay kết quả đo. Nhãn “Nội dung nền” chỉ phần ứng dụng bên dưới, không vẽ lên xe. HUD, thân xe và các nút có sẵn chỉ để định hướng, không thay thiết kế thật.

## Một bộ ghép, hai điều kiện sử dụng

Dùng chung một bộ ghép, bản đồ bốn mắt và chính sách chọn hiệu chuẩn cho ô trái 532 × 720 trong 360, xi nhan trái/phải và lùi. Khi vận hành thật chỉ cho phép hệ số đã xác minh độc lập đúng xe, camera, crop, độ phân giải và ánh xạ. Nếu thiếu, sai, cũ, mất hình, lỗi GL hoặc quá tải thì giữ đường hiển thị cũ và xử lý mất tín hiệu hiện có. Không tự nhận bản thử là đã xác minh. Không đổi ô phải, vạch lùi, HUD, gầm, cảnh báo hay ưu tiên OEM/R.

Chỉ trong màn 360 chia đôi phía trước mở bằng tay khi đỗ, chọn Thêm → Thử căn 360 (200 × 64 dp, thêm trên cùng, giữ vị trí hàng cũ). Dùng ước lượng đa cảnh chưa xác minh của bộ QUAD thử tương thích, không lưu, không tự bật. Mặc định 360 trước. Bốn nút 133 × 80 dp ở đáy ô trái chọn 360 trước, Sau, Trái, Phải. Tiêu đề ghi rõ góc đang thử. Luôn hiện “THỬ NGHIỆM” và “Chưa xác minh • Không dùng đo khoảng cách”. Thoát xem thử (216 × 64 dp) trả về màn thường. X đóng như cũ. Không chiếm tiêu điểm hay chặn Back hệ thống.

Sau chỉ xem bố cục mắt sau khi ở P. Trái/phải dùng bố cục xi nhan rộng 1040 px với mắt bên 405 px. Không đổi số, phát tín hiệu, giả cảnh báo, giả vạch hay yêu cầu bật xi nhan. Không ghi lựa chọn góc vào cài đặt.

| Trạng thái | Kết quả |
|---|---|
| P liên tục ≥1 giây, tốc độ 0, không lùi, CAN mới <500 ms, không xi nhan, nguồn hợp lệ | Cho phép mở thủ công. Kiểm lại khi chạm, khi chọn góc và trong suốt phiên. |
| Nổ máy ngoài P, P chưa ổn định, không rõ hoặc mâu thuẫn | Ẩn mục và hủy ngay nếu đang thử. |
| Di chuyển hoặc xi nhan thật | Hủy thử ngay. Dùng luồng thật với chính sách xác minh bên trên. |
| Lùi thật hoặc OEM giành camera | Hủy thử ngay, R và OEM ưu tiên. Ô phải, vạch và HUD thật giữ nguyên. |
| CAN ≥500 ms, ngắt, mất hình, đổi nguồn, lỗi, áp lực tài nguyên, đóng màn hoặc hết phiên | Bỏ ngay hệ số thử, không giữ ảnh cũ, không tự trở lại khi điều kiện phục hồi. |

Hoàn tác tức thì bằng Thoát xem thử. Không ghi đè hiệu chuẩn cũ. Có thể gỡ tính năng bằng bản cập nhật tiếp theo. Duyệt mẫu chỉ cho phép triển khai phạm vi trên, không chứng nhận độ chính xác.
