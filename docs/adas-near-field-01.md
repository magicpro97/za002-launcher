# ADAS near-field 01: kênh "VẬT SÁT XE" từ byte radar CAN (bước B)

Cài bước B của `docs/adas-near-field-plan.md`. Code commit `8d1fb91` trên `384598e`. **Giả định chưa kiểm trên xe**: b4/b5 là radar đỗ xe. Mọi khung đã ghi đến nay đều có b4 = b5 = 0.

## Map bit (giả định, theo `XZM_VF3_Decoder.readRadarInfo`)

Khung USB CAN `2E 03 10`, 20 byte, khoảng 11 Hz, đọc sẵn trong `Vf3UsbCan`. Payload `bN` = `raw[3 + N]`.

| Byte | Cửa sổ vendor | Bit 0–1 | Bit 2–3 | Bit 4–5 | Bit 6–7 |
|---|---|---|---|---|---|
| **b4** | `FrontRadarWindow` → **trước** | trái | giữa trái | giữa phải | phải |
| **b5** | `CanRadarVedioWindow` (video lùi) → **sau** | trái | giữa trái | giữa phải | phải |

Mỗi trường 2 bit: 0 = không có vật; 1, 2, 3 = có vật. VF3 gọi `getRadarLevel(level = 2)` nên vendor cũng chỉ hiện có/không. `radarSensorMask(byte)` trả mặt nạ 4 bit (bit 0 trái … bit 3 phải).

## Hằng số (`domain/adas/NearField.kt`)

| Hằng | Giá trị | Ý nghĩa |
|---|---|---|
| `NEAR_FIELD_CONFIRM_FRAMES` | 3 | Bật khi bank (trước hoặc sau) khác 0 ở 3 khung liên tiếp (khoảng 270 ms ở 11 Hz). Một khung 0 xen giữa đặt lại đếm. |
| `NEAR_FIELD_RELEASE_MS` | 1 000 | Tắt khi đã ≥ 1 s kể từ lần cuối có vật. |
| `NEAR_FIELD_MAX_KMH` | 10 | Chỉ chạy khi số R hoặc P (mọi tốc độ), hoặc D/N/không rõ ở ≤ 10 km/h, kể cả đứng yên ở D. Vượt ngưỡng thì tắt ngay, không chờ 1 s. |

KDoc của file ghi `ponytail:` **UNVERIFIED on the car**.

## Luồng dữ liệu (chỗ chạm)

| File | Thay đổi | Dòng |
|---|---|---|
| `domain/adas/NearField.kt` (mới) | `NearField(front, rear)` là mặt nạ cảm biến; `radarSensorMask`, `nearFieldActive`, `NearFieldGate` (hàm và class thuần) | +81 |
| `Vf3UsbCan.kt` | `LiveCanBus.nearField: StateFlow<NearField>`, `updateNearField(...)`, `clear()` xóa luôn near-field. `emitDecoded` gọi `updateNearField(b4, b5, R nếu reversing, ngược lại gear đã lọc, max(tốc độ raw, tốc độ đã lọc), now)` sau khi khung qua lọc plausibility | +21 |
| `ui/CarStatusPane.kt` | `CarCenteredQuadViewport` collect `LiveCanBus.nearField`; `QuadRegionBadge` thêm tham số `nearField: Boolean = false`. Khi bật, nhãn thành `"<Trước/Sau> · VẬT SÁT XE"`, viền đỏ, không có số | +12 / −2 |
| `res/values/strings.xml` | `adas_near_field = VẬT SÁT XE` | +1 |

Tổng main: 115 dòng thêm, 2 dòng xóa. Không đổi:

- `Vf3CanFrame` và `parseVf3CanFrame`; có test kiểm khung có radar decode y hệt khung không có radar.
- `Warning`, `Tracker`, `warnLevel`, clamp 1,2 m, latch, merge, `SurroundSnapshot`, emergency banner, beeper.

Near-field đọc thẳng từ `LiveCanBus`, nên chạy theo nhịp CAN và không phụ thuộc vòng suy luận SSD (vốn có thể nghỉ vì static-skip hay giảm nhịp khi đứng yên).

## UI trước / sau

Badge 4 góc trên thẻ quad ở màn hình chính (`QuadRegionBadge`, chỉ khi có `onOpenCamera360`):

| Trạng thái | Trước | Sau |
|---|---|---|
| Không có radar | `Trước` (viền trắng mờ) hoặc `Trước · 4m` (viền theo mức SSD) | y như trước |
| b4 khác 0 đủ 3 khung | không có gì | **`Trước · VẬT SÁT XE`**, viền **đỏ**, không có số (ưu tiên hơn số SSD) |
| b5 khác 0 đủ 3 khung | không có gì | **`Sau · VẬT SÁT XE`**, viền **đỏ** |
| LEFT / RIGHT | – | không đổi; radar chỉ có bank trước và sau |

Giới hạn hiển thị:

- Ở số R, Camera2 nhường cho app 360 gốc, nên thẻ quad của launcher không hiện. Chip "Sau" chỉ thấy được ở P hoặc D chậm khi launcher đang ở màn hình chính.
- Không có âm thanh mới và không có cửa sổ AR. Muốn thêm thì cần chủ quyết.

## Test (`Vf3UsbCanTest`, +3)

- `radarBytesB4AndB5DecodeToFourSensorsWithoutChangingTheCanFrame`:
  - 0 cho ra không có gì;
  - 0x01/0x08/0x20/0x40 cho đúng cảm biến trái, giữa trái, giữa phải, phải;
  - giá trị 3 vẫn là "có"; 0xFF bật cả 4;
  - khung có b4 = 0x0C, b5 = 0x40 decode `Vf3CanFrame` y hệt khung không radar, và qua gate cho `NearField(front = giữa trái, rear = phải)`.
- `nearFieldConfirmsOnTheThirdFrameAndReleasesOneSecondAfterTheLastHit`:
  - 2 khung chưa bật; khung 0 xen giữa đặt lại đếm; khung thứ 3 bật;
  - 999 ms sau lần cuối thấy vật vẫn bật, đúng 1 000 ms thì tắt.
- `nearFieldRunsOnlyInReverseParkOrDriveAtTenKmhOrLess`:
  - R ở 30 km/h, P, D 0 và D 10 thì bật; D 11 thì không;
  - đang bật mà lên 11 km/h thì tắt ngay;
  - `LiveCanBus.nearField` phát cùng trạng thái và `clear()` trả về `NONE`.

## Gate

- `./gradlew lintDebug --quiet`: 0 lỗi. App 74 cảnh báo, 4 hint; sim 4; tổng 78/4, bằng mốc. Không có cảnh báo mới; các cảnh báo `strings.xml` có sẵn đều là `UnusedResources` cũ.
- `./gradlew testDebugUnitTest --rerun-tasks --quiet`: xanh, 79 suite / 527 test (app 526, sim 1), 0 fail. Trước đó 524; thêm 3. `ThermalAdasPolicyTest` không đỏ.
- `./gradlew assembleRelease --quiet`: xanh. versionCode 221 (`git rev-list --count HEAD`, đọc bằng `aapt dump badging`), versionName 0.1, native-code arm64-v8a, 10.956.760 byte.
- `./gradlew :app:compileDebugAndroidTestKotlin --quiet`: xanh.

Compose stability, đo bằng `./gradlew :app:compileReleaseKotlin --rerun` (trước = `384598e`, sau = `8d1fb91`):

| Chỉ số | Trước | Sau |
|---|---|---|
| Composable restartable / skippable | 95 / 95 | **95 / 95** |
| Tham số stable / unstable | 435 / 2 | **436 / 2** (thêm `nearField: Boolean`) |
| Class stable / unstable / runtime | 148 / 100 / 21 | 149 / 101 / 21 |

- `NearField` (2 `Int`) là stable.
- `NearFieldGate` là unstable vì có state mutable, nhưng không composable nào nhận nó.
- `QuadRegionBadge` và `CarCenteredQuadViewport` vẫn restartable skippable.

APK:

- Tệp: `za002-launcher-v0.1-arm64-v8a-release-8d1fb91.apk`, build đúng từ code commit `8d1fb91`. Commit được amend để thêm báo cáo này nên hash cuối khác; cây mã y hệt, versionCode vẫn 221.
- SHA-256 local trùng với `rclone hashsum SHA256` trên Drive và với bản tải lại `--download`: `ceab1b7c70c2ae04892b53bae55dafd966ac82b8103fe6dcab327ca7475dbe14`.
- Link Drive: https://drive.google.com/open?id=1rdGvluhrMyr9uLKj6OdE01ZBR4mv3xgi (mở không cần đăng nhập: HTTP 200, tiêu đề trang là tên tệp).
- Không chạy instrumentation hay emulator.

## Chủ kiểm trên xe

Cần một dòng log raw có b4 hoặc b5 khác 0 để chứng minh giả định. Bản này không thêm dòng log mới; dùng hai đường ghi raw đã có:

1. **Sau (b5)**: cài APK, vào số R, lùi chậm tới tường hoặc cột. Ở 1,5 / 1 / 0,5 m dừng lại và đánh lái nhẹ qua lại (b3 đổi), app sẽ ghi `usb can R b3=… raw=2E0310…` (tối đa 25 dòng mỗi lần vào R).
2. **Trước (b4)**: đứng yên ở P hoặc D trước tường ở 1,5 / 1 / 0,5 m; bật/tắt quạt hoặc AC để app ghi `usb can delta … raw=2E0310…` (tối đa 40 dòng mỗi phiên).
3. Ghi giờ, khoảng cách thước và vị trí vật (trái, giữa, phải), rồi gửi `app-*.log`.
4. Cách đọc một dòng raw: bỏ 6 ký tự hex đầu (`2E0310`). **b4 là cặp hex thứ 5**, **b5 là cặp thứ 6** của phần còn lại. Ví dụ `2E0310 33 00 05 80 0C 40 …` cho b4 = 0x0C (giữa trái), b5 = 0x40 (phải).
5. Kiểm trực tiếp: ở P, đứng trước vật khoảng 0,5 m, badge "Trước" phải thành `Trước · VẬT SÁT XE` viền đỏ trong khoảng 0,3 s và tắt khoảng 1 s sau khi vật rời đi.

Kết quả và việc tiếp theo:

- Nếu b4/b5 vẫn bằng 0 khi có vật: xe không có cảm biến, hoặc TMAS không chuyển dữ liệu. Kênh này khi đó im lặng, vô hại.
- Nếu khác 0 nhưng sai bank hoặc sai bit: chỉ cần sửa `radarSensorMask` hoặc đổi chỗ b4/b5 trong `emitDecoded`.
