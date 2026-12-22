# Vòng 8 · item 59 · v206

So với `3287d97` (v205), package `com.magicpro97.za002launcher.domain.adas` tăng từ 0 lên 4 file Kotlin và từ 0 lên 13 lớp cấp cao nhất (gồm enum). Tính cả `Live` và `Lost` bên trong `Tracker` là 15 lớp.

| Trước | Sau | Import trong file trước → sau | Import trỏ tới file ở nơi dùng | Lớp cấp cao nhất |
|---|---|---:|---:|---:|
| detect/Warning.kt | domain/adas/Warning.kt | 2 → 7 | 45 | 2 |
| detect/Tracker.kt | domain/adas/Tracker.kt | 3 → 4 | 52 | 4 |
| detect/Range.kt | domain/adas/Range.kt | 1 → 1 | 15 | 2 |
| ui/AdasHudLogic.kt | domain/adas/AdasHudLogic.kt | 5 → 5 | 24 | 5 |

Trong 25 file sử dụng (gồm test), 136 dòng import tới domain gồm 131 dòng mới và 5 dòng đổi đường dẫn. Cộng 6 dòng mới trong hai file di chuyển là 142 dòng import cần sửa hoặc thêm. Không tính test kiểm tra nguồn mới. Các khai báo cùng package dùng trực tiếp.

## Kiểm tra

Trước khi chuyển, `grep -L 'import android'` trả đủ bốn đường dẫn ở cột đầu. Sau khi chuyển, lệnh dưới đây có stdout trống (0 dòng, mã thoát 1).

```sh
grep -rn 'import android' app/src/main/java/com/magicpro97/za002launcher/domain
```

`DomainImportsTest` quét đệ quy nguồn Kotlin và báo lỗi nếu danh sách nguồn rỗng hoặc có import bắt đầu bằng android. Một số kiểu và hằng như `Frame`, `WarnLevel` và `MIN_OBJECT_PX` vẫn thuộc `detect`. Quy tắc kiểm tra import trực tiếp, chưa đảm bảo độc lập ở cấp module.

Phạm vi giao diện chỉ đổi đường dẫn import và chuyển logic thuần, không chạm UI, bỏ ảnh emulator.

Kết quả `gradlew testDebugUnitTest lintDebug` theo XML của app và autocan-sim.

| Chỉ số | v205 | v206 |
|---|---:|---:|
| Test app / autocan-sim | 508 / 1 | 509 / 1 |
| Suite / tổng test | 77 / 509 | 78 / 510 |
| Thất bại / lỗi / bỏ qua | 0 / 0 / 0 | 0 / 0 / 0 |
| Lint lỗi / cảnh báo / gợi ý | 0 / 78 / 4 | 0 / 78 / 4 |

## Phần còn lại của item 59

Nếu chuyển bốn repository của Activity Center vào `data/`, ước tính phải sửa ít nhất 10 file theo số file khai báo hoặc tham chiếu các repository. Chuyển `IconChip` vào `ui/` liên quan 3 file gồm chính nó, `CarStatusPane` và `IconChipTest`. Cả hai thay đổi chỉ sắp xếp lại package và chưa giải quyết phụ thuộc hai chiều giữa domain và detect, nên **đề nghị dừng ở đây**. Khi cần tái sử dụng ADAS bên ngoài ứng dụng, ưu tiên tách các kiểu dữ liệu dùng chung.
