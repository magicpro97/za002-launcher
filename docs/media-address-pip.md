# Media, current address and the PiP probe

Phase A of item 22 on branch `media-address-pip`, from `integration` HEAD `0753054`.
Compose only; package `com.magicpro97.za002launcher` and the shared uid are unchanged, as is
everything in the car/360 panes except the one new address line at the bottom of the car column.

## 1. Media card: the real MediaSession

The card no longer prints a fixed "Music" title. `MediaWatcher` (`MediaSession.kt`) asks
`MediaSessionManager.getActiveSessions()` for the listeners it is granted, follows session
add/remove and metadata/playback changes, and the card prints:

- line 1: the playing app's own label (`YouTube Music`, `Spotify`, the vendor player),
- line 2: the track title from the session's `MediaMetadata` description,
- a dash (`—`) on either line whenever there is no verified value — never a made-up title.

`pickSession()` is a pure function (unit-tested, 4 cases): a playing session wins over any paused
one, otherwise the most recently active session is shown. This keeps a paused Spotify from hiding
the radio that is actually making sound.

Buttons: when a session exists the three buttons call `TransportControls` (`play`/`pause`,
`skipToNext`, `skipToPrevious`); with no session they fall back to the old
`AudioManager.dispatchMediaKeyEvent` path, so the vendor player still reacts.

Permission: `MEDIA_CONTENT_CONTROL` is signature-only, so the app declares
`MediaListener : NotificationListenerService` and uses the notification-access grant
(`Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`). Without the grant the card prints dashes plus
one link, "Cấp quyền đọc nhạc"; granting it and returning to the home re-checks in `onStart`.
The prompt is asked once, never on every launch, and the watcher is torn down in `onStop` (no
listener and no session callbacks while the home is not visible, no wake lock).

Bluetooth: on AOSP the AVRCP player publishes into this same MediaSession stack, so a paired
phone should appear here. **Not confirmed on the ZA002 ROM** — the emulator has no Bluetooth
audio source; verify on the car and record the result before claiming BT support.

## 2. Current address (Nominatim)

`AddressProvider` (`Address.kt`) listens to `LocationManager` (GPS, network fallback) and:

- reverse-geocodes only when the fix enters a new ~100 m cell (`gridCell()`, 0.001° — unit-tested
  for "same cell", "next cell" and negative coordinates),
- caches one file per cell under `files/address-cache/` (`AddressCache`, unit-tested miss→hit and
  cross-cell isolation), so a city drive mostly re-reads local files,
- allows at most one request per second process-wide (mutex + timestamp), queues the rest, and
  backs off 5 s then 15 s on HTTP 429/503 before giving up on that cell,
- sends a policy-compliant `User-Agent` (`za002-launcher/0.1 (magicpro97@users.noreply.github.com)`)
  and asks for `accept-language=vi`,
- shows `—` when there is no fix, no network and no cached cell. A new cell never shows the
  previous cell's street.

Endpoint lives in one constant (`NOMINATIM_ENDPOINT`) so a self-hosted Nominatim is a one-line
swap. No Google geocoder anywhere.

Measured on emulator-5554 (1600x720, density 160, location set to Hà Nội): the cache file was
`21030_105849.txt` and the line under the model chips read
`63, Phố Hàng Trống, Tổ dân phố Hàng Trống 1, Phường Hoàn Kiế…` (one line, ellipsised at 480 dp).
Text: 16 sp `#9AA1AF` on `#19233A` = **6.03:1** (WCAG AA needs 4.5:1).

## 3. Picture-in-picture

`logPipCapability()` (`DeviceLog.kt`) runs once in `onCreate` and writes to logcat (`Za002Car`) and
to `files/launcher.log`:

```
pip=true smallestWidthDp=720 densityDpi=160 sdk=36 device=Google sdk_gphone64_x86_64 at=2026-12-08 08:44:25
```

Emulator reading, from `adb shell run-as com.magicpro97.za002launcher cat files/launcher.log`
(path on the car will be `/data/user/0/com.magicpro97.za002launcher/files/launcher.log`).

Manifest: main activity gained `android:supportsPictureInPicture="true"` and
`configChanges` now includes `smallestScreenSize|screenLayout` on top of the previous set, so a PiP
resize is handled without restarting the composables. Nothing claims the car lacks PiP — the ROM
answer comes from that log line on the next install. **The ZA002 measurement is still pending**
(no device here); emulator says `true`.

## Evidence

- `docs/media-address-pip.png` — before granting notification access: media app/title `—` plus the
  "Cấp quyền đọc nhạc" link; address line at the bottom of the car pane.
- `docs/media-granted.png` — after the grant: link gone, dashes stay because the emulator has no
  playing session.

Both are 1600x720 `screencap` from emulator-5554, density 160, so 1 px = 1 dp.

## Tests and build

`./gradlew testDebugUnitTest`: **48 tests, 0 failures** (was 44 before this branch). New
`AddressTest` (4 tests): grid cell grouping/negative coordinates, cache miss→hit + cross-cell miss,
`speedText()` dash-vs-number, `pickSession()` 0/1/playing/most-recent. Speed text now goes through
the one pure `speedText()` everywhere in the car box.

`./gradlew assembleRelease`: 1 APK, `arm64-v8a` only (TFLite + androidx path .so),
9,292,737 B, sha256 `de1b510063c6f5c1c80f2e14f53fc7276b521a276225116a86784c2d81d164d4`.

## Not done / limits

- Bluetooth media on ZA002 not verified (needs the car); AOSP stack should expose it, but that is
  a hypothesis until a session shows up in `getActiveSessions()`.
- No playing app exists on the emulator, so the non-dash app/title path is covered by unit tests,
  not by a screenshot.
- PiP capability on the real unit still needs one install + the log line above.
- `speedText()` has no unit conversion of its own; it formats what `CarSignals` already produced.
