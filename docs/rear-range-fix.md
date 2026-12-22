# Item 61 · VF3 REAR · v208

**Chờ đo trên xe.** Owner báo 5 m khi còn dưới 2 m (sai lệch biểu kiến trên 2,5 lần nếu lấy 5 m làm giá trị danh định). Chưa có box đồng bộ với thước của lần đó. Không thể suy ra tiêu cự, độ cao hay góc chúc camera từ một nhãn đã làm tròn.

## Bằng chứng

Đường dẫn Kotlin tính từ app/src/main/java/com/magicpro97/za002launcher. Replay JVM trong detect/RearRangeTest.kt:18 của source set test dùng tọa độ nguyên trong detect-proof/logs/car-near.log và kích thước JPEG ở detect-proof/in. Không thấy clip REAR có thước trong worktree. Hai ảnh kiểm tra phép tính, chưa xác định được khoảng cách thật hoặc camera REAR.

| Nguồn | Box CAR | boxH px | frameW px | Pinhole m | Fit REAR m | Fit FRONT CAR m | Báo REAR nội bộ m |
|---|---|---:|---:|---:|---:|---:|---:|
| car-near.log:8 car-near.jpg | 802,520–1240,710 | 190 | 1600 | 5,128 | 5,128 | 2,45 | 2 |
| car-near.log:4 car-far.jpg | 881,567–1143,711 | 144 | 1600 | 6,767 | 6,767 | 2,97 | 2 |

| Vị trí | Kết luận |
|---|---|
| domain/adas/Warning.kt:12,87–109 và detect/ObjectClasses.kt:14 | 1600 × 0,42 × 1,45 / 190 = 5,128. Chỉ FRONT CAR dùng 0,78 × d^0,70. REAR giữ pinhole trong 1,2–150 m. |
| detect/FrameDetector.kt:380–387, detect/Vf3Fisheye.kt:21,29–32, detect/FisheyeRange.kt:15–22 | Nguyên nhân chính xác định được ở phần mềm là thiếu hiệu chuẩn REAR. Pose 0,483 m, 19° và adas-fisheye-front.csv chỉ dùng phía trước. Chưa tách được ảnh hưởng fisheye, box bị cắt và chiều cao giả định. |
| detect/ScreenCaptureService.kt:1317–1345,1503 và detect/FrameDetector.kt:62–76,401–416,476–477 | YUV theo slot, xoay/lật, box đổi ngược scale ROI vào khung phân tích, dùng cùng frameW. CameraGlEngine.kt:618,646 và CameraGlMath.kt:37 trong detect/gl chỉ zoom hiển thị. Hệ số sai do zoom là 1,00×. Nếu box phóng 1,30× mà giữ nguyên width thì kết quả sẽ giảm xuống 3,94 m. |
| detect/CameraOverlayHost.kt:1258 ở cha 882edf7 | Làm tròn là yếu tố phụ, sai tối đa 0,5 m. |

## Giới hạn tạm

detect/RearRange.kt:7–13 và detect/ScreenCaptureService.kt:1573–1575 kẹp báo cáo REAR chưa hiệu chuẩn ở 2 m theo mốc trên của sự cố. Tracker vẫn dùng chuỗi gốc để tính tốc độ và TTC. Giữ ngưỡng 20/10/5 m và FRONT. Mọi track REAR chưa hiệu chuẩn đều có thể gây báo đỏ, kể cả ở xa và khi chạy tiến. Kẹp vẫn có thể lớn hơn khoảng cách thật dưới 2 m. HUD dùng dấu ? và ẩn số tổng hợp (detect/CameraOverlayHost.kt:1258, detect/SurroundAdasScheduler.kt:49). Không dùng để canh khoảng hở.

detect/FrameDetector.kt:390,481 và DiagnosticSsh.kt:34 ghi logcat RearRange mỗi lượt sau NMS/lọc, state giữ lượt cuối kể cả hits=0. boxHpx trước cắt biên, bottomFrac sau cắt, frameW/H, slot, centreFrac, pinholeM, fitM trước kẹp và source=pinhole. Chưa nạp CSV REAR. V1 cần y2/y5/y10 và không ngoại suy dưới 2 m. Sáu mốc giúp khảo sát vùng gần, cần thêm mốc 10 m nếu giữ nguyên v1. Chưa có ảnh đo thực địa. Script đã thử với SSH giả lập, ảnh màn hình có zoom nên lấy tọa độ từ TXT.

## Đo trên xe

1. Đỗ cố định, phanh đỗ, mở REAR có ADAS và bật Diagnostic SSH cho Hermes, trải thước từ cản sau dọc tim xe.
2. Trên máy có khóa Hermes, chạy `python scripts/rear-range.py <ip>` từ thư mục dự án trống mẫu, đặt cùng vật nhận diện được tại 0,5 / 1 / 1,5 / 2 / 3 / 5 m.
3. Mỗi mốc giữ vật đứng yên, nhấn Enter và cho phép chụp, kiểm tra rồi gửi 6 cặp PNG/TXT (kiểm tra tay bằng `ssh -p 8022 hermes@<ip> state`).
