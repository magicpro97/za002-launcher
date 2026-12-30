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
- GitHub Actions has no `local.properties`, so the Android job of `shift-left.yml` runs
  `scripts/write_ci_api_keys.py`, which writes one from the repository secrets `VIETMAP_APIKEY`,
  `GOONG_APIKEY` and `TOMTOM_APIKEY`. An unset secret, and every fork PR, becomes an empty property:
  same keyless build as above. A value with characters no key uses fails the job by secret name.
  The script prints `set` / `not set`, never a value, and refuses to overwrite an existing file.
- An APK from that job contains the keys. The job uploads no APK; a step that does must not publish
  a plain APK, since artifacts and releases of a public repository are open to others.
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

## Posted limit: TomTom → Valhalla → Goong

One chain, `speedLimitSources(goongKey, tomtomKey, log)` in `SpeedLimit.kt`, stops at the first
number. Each source logs its own line and a source that answers 2xx with "no limit here" is not an
error, so it just falls through.

1. **TomTom Snap to Roads** (only when `local.properties` has `tomtom.apikey`, baked into
   `BuildConfig.TOMTOM_APIKEY`):
   `GET https://api.tomtom.com/snapToRoads/1?key=…&points=<lon>,<lat>;<lon>,<lat>&vehicleType=PassengerCar&measurementSystem=metric&fields={route{properties{id,address{roadName},speedLimits{value,unit,type}}}}`.
   It needs **two** points (one point is `400 INVALID_REQUEST "Minimum number of points is 2."`), so
   TomTom is skipped until the car has moved or the GPS reports a bearing — the second point is the
   previous fix when it is within 300 m, otherwise 20 m behind the heading. `route` is an **array** of
   road elements and the limits sit under `properties.speedLimits`; the last element with a non-null
   limit wins, a `Maximum` beats a `Recommended` (shown with `source=tomtom-recommended`), and only
   `unit=kmph` is accepted. Measured real on 2026-12-08 with the owner's key: Phố Quan Hoa HN → 30,
   Đinh Tiên Hoàng HN → 50 then 30, ngõ 215 Trần Quốc Hoàn → 30, Võ Văn Kiệt HCM → `null`.
2. **Valhalla** on the public OSM instance (free, no key, the default until a TomTom key exists):
   `POST https://valhalla1.openstreetmap.de/trace_attributes` with two shape points (same rule as
   above), `costing=auto`, `shape_match=map_snap`, `filters.attributes=[edge.speed_limit]`. The last
   edge is the one under the fix; a null `speed_limit` there falls back to the edge before it.
   Measured real: Đường Cầu Giấy HN → 60, Phố Thượng Đình HN → 50, Bến Vân Đồn HCM → 60; 3 of 7
   probes returned `edges: []` because the fix did not snap, which is "no number", not an error.
   `ponytail:` comment on the class marks the fair-use ceiling of the public instance.
3. **Goong**, unchanged and kept last: `max_speed` from `speedlimit.goong.io`; 401/403 means the key
   has not been granted Speed Limit yet, so one toast says `Goong chưa bật Speed Limit` (per-message
   gate, 60 s) and the chain ends at "no number".

When a source returns a number the pane draws the Vietnamese **P.127 sign** for it, 52 dp high, in
the scrollable row above the car (`SignRow` in `MainActivity.kt`; artwork and licences in
`docs/road-signs.md`). When nothing returns a number the row has no limit sign at all and the address
line renders an empty string instead of `—` — no dash anywhere, and the car keeps its place so
nothing jumps. The same rule covers the 96sp GPS speed tile: `SpeedHold` keeps the last reading for
10 s, then the tile is blank.

A provider's own 4xx/5xx does not toast. One `Chưa lấy được giới hạn tốc độ` toast (60 s gate) is
raised only when **every** source failed outright — no source answered 2xx. Goong's 401/403 keeps its
dedicated line instead.

The `ponytail:` comment on the interface marks where the VietMap Speed Alert SDK plugs in — measured
on 2026-12-08, its Android artifact is not public (maven `vn/vietmap/VietmapSpeedAlertSDK` → 404,
jitpack → 401) and `maps.vietmap.vn/api/route/v4` exposes `history_speed`, not a posted limit.

## Toast khi API lỗi

| Tình huống | Toast |
|---|---|
| VietMap + Nominatim đều fail/timeout/rỗng | `Không lấy được địa chỉ (kiểm tra mạng hoặc API key)` |
| Chỉ VietMap fail, Nominatim trả địa chỉ | `VietMap lỗi (401) — dùng Nominatim` (mã chỉ hiện khi là lỗi HTTP thật, không hiện cho timeout/rỗng) |
| Goong 401/403 | `Goong chưa bật Speed Limit` |
| Mọi nguồn giới hạn đều fail (không nguồn nào trả 2xx) | `Chưa lấy được giới hạn tốc độ` |

- `AddressToastGate`: tối đa **1 toast cho mỗi loại lỗi trong 60 s** (`ADDRESS_TOAST_INTERVAL_MS`);
  mỗi câu giữ cửa sổ riêng nên hai lỗi xen kẽ cũng không nhấp nháy. Xe chạy sang ô ~100 m mới mà API
  vẫn hỏng thì không toast lại cho tới khi hết 60 s.
- Toast là `Toast.LENGTH_SHORT`, hiện qua helper `toast()` của activity (context activity, gọi trên main
  thread từ coroutine IO). Thử bản `applicationContext` trước: trên emulator API 36
  `NotificationService` báo `Toast already killed` và toast không hiện, nên đường đi là activity —
  cũng là đường app đã dùng cho các toast khác.
- Địa chỉ đang hiển thị **không bị xoá khi lỗi**: ô mới không có cache thì dòng giữ địa chỉ cuối,
  chỉ thay khi có kết quả mới. Giới hạn tốc độ thì ngược lại — không có số là ô trống, không giữ số
  của ô trước và không vẽ dấu `—`.
- Cách tắt: bỏ `tomtom.apikey` (rơi về Valhalla) hoặc bỏ `goong.apikey` (nhánh Goong im hẳn) khỏi
  `local.properties` rồi build lại. Toast địa chỉ không có công tắc; nó chỉ xuất hiện khi API hỏng và
  tự hết khi mạng/API ổn.

## Log file để đọc lại

- Thư mục: `filesDir/logs` (thực tế `/data/data/com.magicpro97.za002launcher/files/logs`), không cần
  quyền ngoài.
- Chunk 15 phút theo giờ máy: `app-yyyyMMdd-HHmm.log` với phút `00/15/30/45`; sang mốc mới thì tự tạo
  file mới (`logChunkName`, thuần, có test).
- Giữ 30 ngày: mỗi lần mở chunk mới, file có mtime cũ hơn `LOG_RETENTION_MS` bị xoá (`logExpired`,
  thuần, có test).
- Mỗi dòng: thời gian ISO-8601, mức (`INFO/WARN/ERROR`), `provider=<tomtom|valhalla|goong>`,
  `status=<http|ok|null>`, `latencyMs=`, `lat=`, `lon=` (3 số lẻ), `maxspeed=<n|null>` (địa chỉ dùng
  `result=`). Kết quả cắt ở 200 ký tự.
- **Không** có API key, không có URL đầy đủ, không dump body.
- Ghi trong coroutine IO (cùng chỗ gọi HTTP), mỗi lần một dòng nối thêm; file lớn nhất là vài chục KB
  mỗi 15 phút khi chạy liên tục.
- Lấy ra: bản debug `adb shell run-as com.magicpro97.za002launcher ls files/logs` rồi
  `adb exec-out run-as com.magicpro97.za002launcher cat files/logs/<tên> > <tên>`; bản release trên
  máy đã root/eng `adb root && adb pull /data/data/com.magicpro97.za002launcher/files/logs`.
