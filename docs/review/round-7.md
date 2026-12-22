# Vòng 7 · item 59 · v205

## Cách đo

Đo trên mã ứng dụng của `431e879` (v204), dùng `benchmarkRelease` x86_64. AVD `za002_ref` API 36, màn hình 1080×2400 đặt lại 720×1600, Google SwiftShader. **Chỉ so trước/sau trên cùng emulator và cấu hình. Số này không đại diện cho xe.**

Giữ launcher hệ thống làm Home mặc định và cài đủ ứng dụng cho ít nhất hai trang. Chạy riêng HomeBenchmark để không gọi BaselineProfileGenerator.

```powershell
.\gradlew.bat :baselineprofile:connectedBenchmarkReleaseAndroidTest "-PabiFilters=x86_64" "-Pandroid.testInstrumentationRunnerArguments.class=com.magicpro97.za002launcher.baselineprofile.HomeBenchmark" "-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR"
```

Mỗi kịch bản chạy 5 lần với `CompilationMode.Full()`. StartupTimingMetric tính đến khung hình đầu của MainActivity. Với FrameTimingMetric, khởi động lạnh và đợi Home trong setup, sau đó vuốt sang trang 2, vuốt về trang 1 và mở Activity Center. Kiểm tra ô đầu biến mất rồi hiện lại và nút đóng xuất hiện.

## Kết quả

Chạy bằng `adb shell am instrument` trên hai APK benchmark đã cài. Giữ hai phép startup thành công. Lần đầu đo Home, `StartupMode.COLD` dừng tiến trình sau setup. Chuyển sang `killProcess()` trước lúc mở Home trong setup và chạy lại riêng Home thành công. Chỉ tính các lượt hoàn tất.

| Startup (ms) | Min | Trung vị | Max |
|---|---:|---:|---:|
| Cold | 2157,7 | 2311,5 | 2977,1 |
| Warm | 180,6 | 214,0 | 334,9 |

| Home (ms) | p50 | p90 | p99 |
|---|---:|---:|---:|
| frameDurationCpuMs | 20,8 | 50,2 | 121,1 |
| frameOverrunMs | 5,9 | 51,6 | 412,7 |

Jank theo hạn khung hình = **523/577 (90,64%)**. Gộp các mẫu `sampledMetrics.frameOverrunMs.runs` trong benchmarkData.json của 5 lượt (117, 115, 116, 113, 116 khung), đếm mẫu > 0 ms.

**Đã đo rồi, không sửa vì** số khung trễ cao trên SwiftShader nhưng phép đo gộp không chỉ ra nguyên nhân ở lambda, bitmap hay trạng thái Compose. Danh sách đã có key, nhánh dự phòng tạo bitmap dùng produceState theo icon và chạy trên Dispatchers.IO. Không đổi UI, không có lần đo sau tối ưu. Nếu đo tiếp, tách thao tác vuốt khỏi mở bảng và đối chiếu trace trên phần cứng thật trước khi đổi code.
