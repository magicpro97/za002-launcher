# Vòng 32 • Bỏ hai biến tĩnh, thay bằng DI

Nhánh `refactor-r25-carsignals`, nền `cabb35c` (vòng 31b).

| Trước | Sau |
|---|---|
| `Za002App.trimCallbacks` | `data/TrimCallbacks.kt`, `@Singleton`, tiêm vào `Za002App`, `AddressProvider` và kho thông báo |
| `ScreenToolsService.activeRecordingUri` | `activitycenter/ActiveRecording.kt`, `@Singleton`, tiêm vào `ScreenToolsService`; `HousekeepingWorker` lấy qua `AppEntryPoints` |

Main thêm 59, xóa 36, tổng 95 dòng. Thứ tự gọi, việc bỏ qua cache bị lỗi, và khóa `StorageQuota.RECORDS` quanh URI đang ghi đều giữ nguyên.

## Test

- `TrimMemoryTest` 4 test, chạy qua `Za002App.onTrimMemory` và `onLowMemory` thật. Cả 4 xanh trên code cũ `cabb35c` rồi mới sửa: gọi mỗi cache một lần theo thứ tự, một cache lỗi không chặn cache sau, mức nhẹ không xóa gì, hủy đăng ký giữa chừng, khung camera cuối chỉ bị xóa khi launcher ẩn.
- `HiltSingletonsTest` thêm hai lớp mới.

## Trạng thái tĩnh khả biến còn lại

Quét mọi `object`, `companion object` và khai báo ở mức file trong main:

| Chỗ | Vì sao còn |
|---|---|
| `detect/QuadCameraLayout.kt:657` `camMapLoadedOnce` | Cờ ghi log bản đồ camera một lần mỗi tiến trình. Không ai đọc để ra quyết định. Bỏ ở vòng camera |
| `detect/ScreenCaptureService.kt:254-257`, 3 biến `...ForTest` | Chỉ androidTest dùng |

Không còn trạng thái tĩnh nào thay cho DI.

## Kết quả gate

Test JVM 591 (590 + 1), 0 lỗi. `DomainImportsTest` 4/4, `ThermalAdasPolicyTest` 4/4. Lint release app 0 lỗi, 70 cảnh báo, 4 gợi ý. `compileDebugAndroidTestKotlin` và `assembleRelease` xanh. Compose: composable 96/96, tham số 438/2, class stable 148 và runtime 25 giữ nguyên; unstable 110 thành 112 do hai lớp mới, không composable nào nhận.

## Emulator so với v244

AVD `za002_ref`, `-read-only`, APK release.

| Kiểm | Kết quả |
|---|---|
| Home | 0 pixel khác so với lần chụp thứ hai của v244. Lần chụp đầu của v244 lệch vùng số tốc độ vì GPS giả tới muộn |
| Quay màn hình từ trung tâm hoạt động tới khi lưu | Hai bản như nhau, tệp lưu được |
| `am send-trim-memory RUNNING_LOW` | Hai bản cùng ghi `mem evict reason=trim-10 visible=true`, không crash |
| Ép chạy dọn dẹp hằng ngày giữa lúc quay, đồng hồ đẩy tới gần một tháng | Hai bản như nhau: worker chạy xong, tệp đang ghi còn nguyên |

Chưa kiểm: màn lùi, Cài đặt và lưới ứng dụng ở vòng này, vì vòng này không chạm tới.
