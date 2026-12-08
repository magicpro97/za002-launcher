# Street address from VietMap, with Nominatim as the fallback

Branch `vietmap-address`, off `integration` `5a9fad7`. The address line at the bottom of the car pane
(`docs/media-address-pip.md` phase) now comes from VietMap reverse geocoding; Nominatim stays as the
fallback so a missing key, a dead key or a VietMap outage still shows a street.

## Order, and what counts as a miss

`resolveAddress(apiKey, fetch)` in `Address.kt`, one pure function so the order is pinned by a test:

1. **VietMap** — `GET https://maps.vietmap.vn/api/reverse/v3?apikey=…&lat=…&lng=…`, `200` JSON array.
   `element[0].display` is the address.
2. **Nominatim** — the same public endpoint as before (`format=jsonv2&zoom=18&accept-language=vi`,
   OSM User-Agent).

A provider is skipped when it answers non-2xx, throws (timeout, DNS, reset) or yields an empty/blank
address. With no key at all (`BuildConfig.VIETMAP_APIKEY` blank) `providerOrder()` returns only
Nominatim, so a keyless build behaves exactly as `integration` did.

## The displayed line

VietMap glues the boundary names to the street and drops the spaces after commas:

```
display:  17 Trần Nguyên Hãn Phường Lý Thái Tổ,Quận Hoàn Kiếm,Thành Phố Hà Nội
boundaries[].full_name:  Phường Lý Thái Tổ / Quận Hoàn Kiếm / Thành Phố Hà Nội
```

`tidyVietMapDisplay` normalises `,`→`, ` and starts each `boundaries[].full_name` on a new `, `
part (longest name first, so `Thành Phố Hà Nội` is not re-split). Result, one line, ellipsized by the
existing `maxLines = 1` / `TextOverflow.Ellipsis` in `MainActivity.kt`:

```
17 Trần Nguyên Hãn, Phường Lý Thái Tổ, Quận Hoàn Kiếm, Thành Phố Hà Nội
```

## Key handling

- Read at configure time from `local.properties` → `vietmap.apikey` → `buildConfigField`
  `BuildConfig.VIETMAP_APIKEY` (`buildFeatures { buildConfig = true }`). No key in source, no key in
  tests, no key in docs.
- `local.properties` is in `.gitignore` (line 4) and stays untracked; missing property → empty string.
- The key is inside the built APK's `classes.dex` by design (that is how the app reads it); it is in
  no committed file and in no commit: `git grep -I -n <first 14 chars of the key>` is empty and
  `git log --all -S <first 14 chars of the key>` has no hits.

## Timeout, budget, cache

- 5 s per request, and one refresh (VietMap then Nominatim) is capped at ~6 s: each request's
  connect/read timeout is `min(5 s, time left in the budget)`, so a hanging VietMap cannot push the
  fallback past the budget. All of it runs on `Dispatchers.IO`; the pane keeps the last known
  address (or `—`) meanwhile.
- The ~100 m grid cache (`0.001°`) and the one-request-a-second process-wide pacing are unchanged,
  but the cache key now carries the answering provider: `vietmap:<cell>.txt` / `nominatim:<cell>.txt`.
  A VietMap hit is therefore reused on the next visit, and a Nominatim name can never be mistaken
  for a VietMap one. Entries written by the old keyless build (`<cell>.txt`) are ignored and refetched
  once; nothing to migrate since that cache is transient.
- The old 429/503 retry ladder (5 s then 15 s) is gone: it cannot fit a 6 s budget. A rate-limited
  answer now just falls through to the next provider, and the cache absorbs the next pass.

## Tests

`./gradlew :app:testDebugUnitTest --rerun-tasks`

| | suites | tests | failures |
|---|---|---|---|
| before (`integration` `5a9fad7`) | 12 | 59 | 0 |
| after (`vietmap-address`) | 12 | 63 | 0 |

New in `AddressTest` (plain JUnit, no network, no `BuildConfig` read):

- `vietMapDisplayGetsItsBoundarySeparators` — one real VietMap reply embedded as a fixture (key
  stripped), plus `[]`, `{"display":""}` and non-JSON → null.
- `vietMapFallsBackToNominatimWhenItThrowsOrAnswersEmpty` — VietMap throws → Nominatim answers;
  VietMap `200 []` → Nominatim answers; both down → null (pane shows `—`).
- `missingKeySkipsVietMapEntirely` — blank key ⇒ `providerOrder` is `[nominatim]` and only Nominatim
  is asked.
- `cacheKeyCarriesTheAnsweringProvider` — same cell under both providers stays two entries.

`testImplementation("org.json:json:20240303")` is needed because `android.jar`'s `org.json` is a
stub on the JVM, so parsing tests would otherwise return null.

## Emulator evidence (real, not mocked) — `emulator-5554`, API 36, x86_64

Mock fix set through the emulator console (no Play Services needed; this is the standard
`geo fix <lon> <lat>` injection, not a mock-location app):

```
adb -s emulator-5554 emu geo fix 105.8542 21.0285
```

Key present, debug build (`docs/address-vietmap-emulator.png`):

```
12-08 09:57:08.890 19110 19177 I Za002Address: address from vietmap at 21030_105849: 82 Hàng Trống, Phường Hàng Trống, Quận Hoàn Kiếm, Thành Phố Hà Nội
12-08 09:57:11.775 19110 19177 I Za002Address: address from vietmap at 21028_105854: 17 Trần Nguyên Hãn, Phường Lý Thái Tổ, Quận Hoàn Kiếm, Thành Phố Hà Nội
```

Key removed from `local.properties`, rebuilt (`VIETMAP_APIKEY = ""` in the generated `BuildConfig`),
`pm clear` so no cached cell answers, same fix (`docs/address-vietmap-fallback-emulator.png`):

```
12-08 09:59:03.351 19553 19625 I Za002Address: address from nominatim at 21028_105854: Uỷ ban nhân dân thành phố Hà Nội, 79, Phố Đinh Tiên Hoàng, Tổ dân phố Tràng Tiền, Phường Hoàn Kiếm, Hà Nội, 10140, Việt Nam
```

Key restored after the run; `local.properties` is back to having `vietmap.apikey`.

## Release APK

`./gradlew :app:assembleRelease` (default `abiFilters=arm64-v8a`), with the key present:

```
9,292,737 B  sha256 4a5e717da49c02ac4e82b653138c826a64d165d94aa30467809a81d3612c5f88
```

`lib/arm64-v8a/` only. The key sits in `classes.dex` (as intended) and nowhere in git.

## Posted limit from Goong

`GET https://speedlimit.goong.io/api/v1/speedlimit?lat=…&lon=…&api_key=…` → `max_speed` (limit for
this direction) plus `re_speed` when no `bearing` is sent. `parseGoongSpeedLimit` keeps only a
positive `max_speed`; a missing/zero/401 body is `null`, and the pane then shows `Giới hạn —`, never
an invented number. Key: `local.properties` → `goong.apikey` → `BuildConfig.GOONG_APIKEY`; blank key
means the source list is empty and Goong is not called at all.

The seam is `SpeedLimitSource` (`SpeedLimit.kt`), a chain `speedLimitSources(goongKey, log)`. Goong is
the only implementation today; the `ponytail:` comment on the interface marks where the VietMap Speed
Alert SDK plugs in — measured on 2026-12-08, its Android artifact is not public (maven
`vn/vietmap/VietmapSpeedAlertSDK` → 404, jitpack → 401) and `maps.vietmap.vn/api/route/v4` exposes
`history_speed`, not a posted limit.

Goong's key has not been granted Speed Limit yet, so the live reply is `401` — the expected state.
The UI shows `—`, and one toast says `Goong chưa bật Speed Limit`; turning the service on for the
same key needs no new build.

## Toast khi API lỗi

| Tình huống | Toast |
|---|---|
| VietMap + Nominatim đều fail/timeout/rỗng | `Không lấy được địa chỉ (kiểm tra mạng hoặc API key)` |
| Chỉ VietMap fail, Nominatim trả địa chỉ | `VietMap lỗi (401) — dùng Nominatim` (mã chỉ hiện khi là lỗi HTTP thật, không hiện cho timeout/rỗng) |
| Goong 401/403 | `Goong chưa bật Speed Limit` |
| Goong lỗi khác / không mạng | `Goong lỗi — chưa có giới hạn tốc độ` |

- `AddressToastGate`: tối đa **1 toast cho mỗi loại lỗi trong 60 s** (`ADDRESS_TOAST_INTERVAL_MS`);
  mỗi câu giữ cửa sổ riêng nên hai lỗi xen kẽ cũng không nhấp nháy. Xe chạy sang ô ~100 m mới mà API
  vẫn hỏng thì không toast lại cho tới khi hết 60 s.
- Toast là `Toast.LENGTH_SHORT`, hiện qua helper `toast()` của activity (context activity, gọi trên main
  thread từ coroutine IO). Thử bản `applicationContext` trước: trên emulator API 36
  `NotificationService` báo `Toast already killed` và toast không hiện, nên đường đi là activity —
  cũng là đường app đã dùng cho các toast khác.
- Địa chỉ đang hiển thị **không bị xoá khi lỗi**: ô mới không có cache thì dòng giữ địa chỉ cuối,
  chỉ thay khi có kết quả mới. Giới hạn tốc độ thì ngược lại — lỗi là `—`, không giữ số của ô trước.
- Cách tắt: bỏ `goong.apikey` khỏi `local.properties` rồi build lại thì nhánh Goong im hẳn. Toast địa
  chỉ không có công tắc; nó chỉ xuất hiện khi API hỏng và tự hết khi mạng/API ổn.

## Log file để đọc lại

- Thư mục: `filesDir/logs` (thực tế `/data/data/com.magicpro97.za002launcher/files/logs`), không cần
  quyền ngoài.
- Chunk 15 phút theo giờ máy: `app-yyyyMMdd-HHmm.log` với phút `00/15/30/45`; sang mốc mới thì tự tạo
  file mới (`logChunkName`, thuần, có test).
- Giữ 30 ngày: mỗi lần mở chunk mới, file có mtime cũ hơn `LOG_RETENTION_MS` bị xoá (`logExpired`,
  thuần, có test).
- Mỗi dòng: thời gian ISO-8601, mức (`INFO/WARN/ERROR`), provider (`vietmap/nominatim/goong`), HTTP
  status hoặc tên exception, latency ms, `lat,lon` 3 số lẻ, kết quả tóm tắt (`address ok` /
  `max_speed=50` / `401 unauthorized-or-failed` / `network error`). Kết quả cắt ở 200 ký tự.
- **Không** có API key, không có URL đầy đủ, không dump body.
- Ghi trong coroutine IO (cùng chỗ gọi HTTP), mỗi lần một dòng nối thêm; file lớn nhất là vài chục KB
  mỗi 15 phút khi chạy liên tục.
- Lấy ra: bản debug `adb shell run-as com.magicpro97.za002launcher ls files/logs` rồi
  `adb exec-out run-as com.magicpro97.za002launcher cat files/logs/<tên> > <tên>`; bản release trên
  máy đã root/eng `adb root && adb pull /data/data/com.magicpro97.za002launcher/files/logs`.
