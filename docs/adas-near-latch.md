# ADAS near latch (Item 46, phương án 1)

Cài đặt phương án 1 trong `docs/adas-near-range.md`. Code commit `12b0fb1` trên `a0f4f66`. Chỉ áp cho LEFT, RIGHT và REAR; FRONT không đổi.

## Thay đổi

- `domain/adas/Tracker.kt`:
  - Thêm 2 hằng: `NEAR_LATCH_M = 3f` và `NEAR_LATCH_MS = 3_000L`.
  - `update(warnings, nowMs, frameWidth, evidence = emptyList())`. Một track **chưa match** tick này được giữ sống khi đủ cả các điều kiện:
    - đã xác nhận (`hits ≥ minHits`, `consecutiveMisses < ALERT_EXIT_MISSES`);
    - `distanceM ≤ NEAR_LATCH_M`;
    - `closing > 0` (khoảng cách đang giảm);
    - có evidence với điểm ≥ `minConfidence`, chồng IoU ≥ `TRACK_IOU` hoặc chứa tâm của track;
    - `now − lastMs ≤ hold + NEAR_LATCH_MS`, tức thêm 3 s sau hold thường (hai bên và sau: 2,8 + 3 = 5,8 s kể từ lần SSD thấy cuối).
- Trong tick được latch: box, khoảng cách, id, EMA, vận tốc và trail giữ nguyên, không coast, `consecutiveMisses` không tăng, `hold = 1`. Evidence không đi qua vòng match nên **không bao giờ tạo track hay đổi id**.
- Khi hết evidence hoặc quá hạn, track rơi lại đúng đường cũ: coast nếu còn trong hold, nếu không thì thành ghost.
- `detect/FrameDetector.kt`: thêm `lastNearEvidence`, gồm các box sau NMS đã qua ngưỡng điểm nhưng bị `LARGE` (cả luật tile upright, tức LARGE_UP) hoặc `CURB`. Danh sách luôn rỗng với FRONT. `SMALL` và `EDGE` (far) không phải evidence.
- `detect/ScreenCaptureService.kt`: chỉ các tracker LEFT, RIGHT và REAR nhận `nearEvidence`.
- Không đổi clamp 1,2 m, nhãn, `warnLevel` hay các luật lọc.

## Test JVM mới (`TrackerTest`)

1. `nearLatchKeepsAClosingConfirmedTrackAliveOnOversizedEvidenceThenLetsGo`: track xe 2,9 → 2,6 m bị SSD mất. Evidence giữ cùng id, box, khoảng cách, 0 miss, tới `hold + NEAR_LATCH_MS`. Quá 1 ms thì thành ghost.
2. `nearLatchReleasesAsSoonAsTheEvidenceStopsPastTheHold`: đã qua hold mà hết evidence thì nhả ngay.
3. `oversizedEvidenceAloneNeverCreatesATrack`: 5 tick chỉ có evidence cho ra 0 track, 0 ghost, `issuedIds == 0`.
4. `nearLatchIgnoresTracksBeyondNearLatchMOrNotClosing`: track 6 m, và track đang lùi xa 2,4 → 2,8 m, đều không được giữ.

## Replay

Chạy lại `replay46.py` @12b0fb1 trên 6 clip DVR. Thư mục mẫu chỉ có đúng 6 clip: 4 clip ngày 14/12 và 2 clip ngày 17/12; không có clip thứ 7–8. Box và lý do loại **giống hệt từng byte** với lần chạy trước, đúng như kỳ vọng vì detector chỉ thêm danh sách evidence.

`latch46.py` port `Tracker.kt` (tham số surround: hold 2,8 s, 1 hit, điểm 0,34) và so baseline với latch theo hai cách nhịp:

- **all-pass**: mỗi khung là 1 tick, 40 ms;
- **paced**: mỗi bên 1 tick mỗi 1,8 s, gần với lịch phố thật.

| Chỉ số (6 clip, LEFT+RIGHT+REAR) | all-pass | paced 1,8 s |
|---|---|---|
| Box evidence (LARGE / LARGE_UP / CURB) | 1.376 (323 / 1.027 / 26 theo bên) | 29 |
| Id track: baseline → latch | 36 → 36 (**0 track mới**) | 9 → 9 (**0 track mới**) |
| Tick có latch | **6** | **0** |
| Tổng track-tick: baseline → latch | 3.818 → 3.824 | 85 → 85 |

**Khác với số kỳ vọng trong plan (8/1.376 trên SUV thật):**

- **SUV ở 17-08-05 LEFT khung 39–47 không được latch.** Hai lần SSD thấy cuối đọc 2,84 m rồi 2,98 m, tức đang **xa ra**. Cổng "đang closing" theo yêu cầu chặn nó. Số 8 trong plan được đếm bằng heuristic không có cổng closing.
- 6 tick latch đều thuộc **một** track PEDESTRIAN ở đêm 18-40-44 RIGHT (thấy ở khung 34–36, 2,98 → 2,67 m), được box LARGE_UP lớp CAR chứa tâm giữ ở khung 37 và 41–45. Kiểm bằng mắt không rõ là người thật hay bóng tối cạnh thùng rác, nên tính là có thể báo nhầm. Kéo dài thêm 6 tick, khoảng 0,24 s ở nhịp 40 ms; ở nhịp paced là 0.
- Không clip nào có vật thật tiến vào < 1 m nên chưa có ca latch đúng để đo. Cần clip đo chuẩn (mục 6 của `adas-near-range.md`).

Tái lập: `python latch46.py <*.jsonl>` trong `F:/za002-360-samples/analysis/near-range-46/latch-run/`; kết quả nằm trong `latch46.txt`.

## Gate

- `./gradlew lintDebug --quiet`: 0 lỗi. App 74 cảnh báo, 4 hint; autocan-sim 4 cảnh báo; tổng 78/4, bằng mốc cũ. Không có cảnh báo mới ở các file đã sửa.
- `./gradlew testDebugUnitTest --rerun-tasks --quiet`: xanh, 79 suite / 522 test (app 78 suite với 521 test, sim 1), 0 fail. Trước thay đổi app có 517 test ở `a0f4f66` (đếm `@Test`), không phải 518; thêm 4.
- `./gradlew :app:compileDebugAndroidTestKotlin`: xanh.
- `./gradlew assembleRelease --quiet`: xanh. `aapt dump badging` cho versionCode 217 (`git rev-list --count HEAD`), versionName 0.1, native-code arm64-v8a. Kích thước 10.956.692 byte.
- Tên tệp: `za002-launcher-v0.1-arm64-v8a-release-12b0fb1.apk`. APK build từ code commit `12b0fb1`; commit đó sau được amend để thêm báo cáo này nên hash cuối khác, cây mã nguồn y hệt và versionCode vẫn 217.
- SHA-256 local trùng bản tải lại từ Drive (`rclone hashsum SHA256 --download`): `952fd6fff254a7b29b4d98b4d356c0b116b32616276e5b840683aeda33cb64d6`.
- Link Drive: https://drive.google.com/open?id=18pin0pg17TX2Sgi9brB0e3BcpDo-eWVw (mở không cần đăng nhập: HTTP 200, tiêu đề trang là tên tệp).
- Không chạy instrumentation hay emulator.
