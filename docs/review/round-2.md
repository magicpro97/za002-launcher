# Vòng 2 · item 18 · v199

Cha `cee94a2`. Đã sửa cả 5 P2 của vòng 1. Dòng dưới đây theo v199, tính từ package gốc ở main hoặc test.

| P2 | Thay đổi và cách kiểm |
|---|---|
| IPC khi lấy focus | MainActivity.kt:913–927 dùng lifecycleScope và gộp yêu cầu khi Job còn chạy. Đọc và ghi POLICY_CONTROL trên Dispatchers.IO, cập nhật cờ trên Main. |
| Vòng giám sát | ResourceManager.kt:36–44,64 giữ Job và đồng bộ kiểm tra khi khởi động. ResourceManagerTest.kt:9–18 kiểm hai lần gọi chỉ tạo một Job và cho phép khởi động lại sau khi hoàn tất. |
| Bitmap dự phòng | ui/HomeScreen.kt:827–836 ưu tiên iconBitmap. Khi thiếu, produceState tạo bitmap trên IO, key theo drawable để tránh hiện nhầm icon cũ. |
| Thanh trạng thái | MainActivity.kt:896 đặt isAppearanceLightStatusBars = false theo e361 để biểu tượng sáng trên nền tối cả ngày và đêm. Giữ nguyên thanh điều hướng. Chưa có ảnh emulator trước/sau. |
| Bảng tương phản | ContrastTest.kt:20–31,52–55 lấy tên trường on[A-Z] của LauncherPalette và đối chiếu với bảng dùng cho cả hai theme. Bổ sung onDanger/danger bên cạnh onCard/appCard và onAccent/actionFill. Test phát hiện thiếu token theo quy ước tên, chưa bao phủ màu viết trực tiếp tại từng composable. |
