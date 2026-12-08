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
