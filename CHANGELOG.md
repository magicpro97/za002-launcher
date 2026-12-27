# Changelog

## Unreleased

- Blind spots only report vehicles within about 5 real metres of the car's side, with or without the turn signal.
  Farther ones are neither drawn nor heard. The metres on the side cameras are now real ones: the box reads a car
  about 1.5 times too far, so what said "5m" was about 3 m away.

- Metres in front: people and motorcycles no longer read 3 m when they are 1 m away, a car or van the detector calls
  a truck no longer reads four times too far, and under 2 m the screen says "<2m". A car that came near and that the
  detector then loses keeps "<2m" for up to ten seconds. Warnings and TTC for cars, people and motorcycles start as
  before; a truck-sized box that reaches the near road uses its width (so a near van called a truck still turns red),
  while a far truck box keeps its height and does not warn early.

- Blind spots: the detector now sees the left and right cameras upright. It was fed the picture that is laid along
  the car's body for the driver, and kept no car in two days of driving. Each side is looked at every two to three
  seconds even with something close ahead. A vehicle that stays beside the car beeps once; with the turn signal
  towards it, it keeps beeping. What the driver sees of the side cameras is unchanged.

- Alerts and the analysis behind them go on in D and N when another app covers all of Home, in a small window on
  top. Before, both stopped 3 ms after Home was hidden. In P the camera is released as before.

- New reminder "Xe trước đã đi": standing in D or N behind a vehicle that drives off, one soft tone and one line,
  once per stop. Switch in Settings, on by default. It does not mean the road is clear.

- Reverse: red behind the car always beeps, faster when closer; a vehicle further away is amber and silent. With the
  rear view closed in R, a floating button over any app brings it back.

- Settings have "Thử tiếng". If the notification volume is at zero, alerts use the music or alarm stream; no volume
  is ever changed. New log lines: see [app log](docs/app-log.md).

- Lane departure needs three readings within 2.5 seconds, no longer three in a row.

- Reverse and the 360 screen follow the drawing the owner approved on 26 December: the four-camera picture on the
  left, one camera edge to edge on the right, and a bottom bar that hides after ten seconds. Reverse shows only the
  close button; a closed reverse view keeps detecting and beeping, and any 360 button brings it back. Leaving
  reverse shows the front camera for five seconds, or the turn signal camera when a signal is on.
  A 360 screen opened by hand closes after fifteen seconds without a touch. Tap a part of the car to see its camera,
  tap twice for one camera on the whole screen.

- A turn signal shows the four-camera picture and the camera of that side, and leaves the right column free.

- Home stands still while a camera window covers it, so the camera drops fewer pictures. Its alerts go on.
  Going from one camera screen to the next no longer closes and opens the camera. `camdraw` log lines say how
  many pictures a second each camera screen really showed. See [app log](docs/app-log.md).

- Reverse guide lines bend the way the wheel turns, start from the last known steering angle and no longer
  fall back to the fixed lines on a bad packet or a flickering reverse signal.

- While reversing, a car lost by the detector at the bumper keeps its warning for up to 10 s, the warning box
  sits on the mirrored picture, close cars beep, and `rear R` log lines say what was analysed.
  See [rear range](docs/rear-range-fix.md).

- SSH `snapshot` writes to shared storage and prints a path that `ls` and `cat` accept.

- One vehicle shows one box with a steady class instead of overlapping car and truck boxes.

- Rear camera distances show `?` until a measured calibration exists. The temporary 2 m ceiling applies only while
  reversing; driving forward keeps the previous rear warnings. See [rear range](docs/rear-range-fix.md).

- Enabling SSH also starts a read-only HTTP browser on port 8080 for published launcher screenshots and recordings.
  Anyone who can reach the port can view or download this media without authentication.

- The fullscreen Về Home button now logs touches while Android handles clicks and accessibility actions.

- Skip one automatic pane restore after tapping Về Home in the fullscreen overlay.
  Carprobe now records overlay touches, Home requests, lifecycle and focus changes,
  restore decisions and pane launch sources.

- **One driving strip + floating bubble:** Launcher keeps the driving status only in Column 1's
  `StatusStrip`; the duplicate strip in `RightPaneHeaderStrip` and the 86 sp speedometer in
  `CarStatusPane` are gone. While another app is foreground, a small draggable overlay bubble shows
  the 3 Hz snapshot (speed, speed limit, turn signals, gear); it hides when the launcher is
  foreground or the car is reversing, collapses or dismisses on tap, and reuses the existing
  **Display over other apps** permission.

- **Về Home after expanding a pane:** The fullscreen return button no longer requires the physical Home
  key once overlay and Usage Access are granted. See [pane controls](docs/app-pane.md#going-home-after-expanding).

- **Shared camera calibration:** ADAS, the four-camera pane, turn-signal and DVR side views, and full-screen
  360 use the same camera positions and rotations. A camera tile opens the selected view in 360 with one tap.
  See [emulator evidence](docs/camera-map/).

- **Quad ADAS:** Recover some dim rear-car detections without lowering the daytime or far threshold;
  add an overlay-only fallback for faint lane markings and counters for both. The front-camera
  [fisheye calibration](docs/adas-fisheye-calibration.md) can compare measured range against the old
  estimate in logs, without changing warnings or shipping guessed calibration values.

- **4 Cam calibration:** Open **Căn chỉnh** in full-screen 4 Cam to drag, pinch or rotate a camera
  without clipping it at the seam. **Căn chỉnh tinh** in Launcher Settings keeps the live sliders.
  Both share the saved, exportable calibration; **Cắt mép cam** still adjusts the source crop independently.

- **Launcher night mode:** Tự động follows device time (18:00–06:00), with Sáng and Tối
  overrides that apply immediately. DataStore keeps the selection on update; configuration JSON
  includes `night_mode`, and older exports without it load as Tự động. See [night-mode evidence](docs/night-mode/).

- **`air-scan` measures every climate channel on the car, and the SystemUI bar is ruled out as the
  source of the number the owner sees.** `SystemUI` has one climate input - the `IAirCallBack` that
  posts message 1005 into `updateAir` (`StatusBar.java:1186-1197`, `:2209-2218`) - and both of its
  draw paths are shut on this build: the landscape row needs `persist.sys.skin == xt685` and the
  portrait row needs `isPortraitWindowMode` (`NavigationBarView.java:1726,1741-1746`). The registered
  `ACTION_AIR_INFO` receiver (`StatusBar.java:1145`) never handled that action
  (`StatusBar.java:873-927`). With zero frames, nothing else feeds it - so the changing number lives
  inside AutoCan (its popup / car screen), which exports nothing. `ProbeReceiver --es cmd air-scan`
  now registers the AIDL callback, `ACTION_AIR_INFO`, `action.hcn.air.control`,
  `hcn.air.outdoor_temp`, `ACTION_OUTDOOR_TEMP_DATA` and the `android.mcu.device.action.*` family,
  polls the three air settings, and writes one counted line a minute for fifteen rounds
  (`ProbeReceiver --es cmd air-scan-stop` ends it early); `CarSignals` also absorbs `ACTION_AIR_INFO`
  directly, so a unit whose car model is wired portrait gets climate without the binder.
  `AirScanTest` pins the channel mapping. `docs/vehicle-signals.md` carries the trace, and corrects
  the earlier claim that opening `CanActivity` opens the push gate: `onResume` sets
  `air_show = Util.isPort()`, i.e. false in landscape (`CanActivity.java:410-414`), and the gate sits
  in `readAirInfo`, which no frame type ever calls (`XZM_VF3_Decoder.java:114-129,311`).
- **A unit without freeform opens the app in its Picture-in-Picture window instead of full screen.**
  The ZA002 reports `feature:android.software.picture_in_picture` and no freeform, and a side-loaded
  app cannot flip `enable_freeform_support` (the write throws, the read-back stays 0), so the pane
  route is now decided by capability in `AppPane.paneMode`: freeform, else a pinned PiP window
  (`setLaunchBounds` + the @hide `setLaunchWindowingMode(2)`), else full screen. The decision prints
  one line per launch - `pane mode=pip|freeform|fullscreen why=... rect=...` - and `ProbeReceiver`
  takes the same decision over the tailnet (`am broadcast -n
  com.magicpro97.za002launcher/.ProbeReceiver --es cmd pane --es pkg <package>`), with `--es cls`
  aiming it at one activity of that package. Measured on emulator-5554 with
  freeform off and `WRITE_SECURE_SETTINGS` revoked: `pane mode=pip why=ok rect=96,0,560,720`,
  Chrome's task `mode=pinned`, the launcher's own task `mode=fullscreen visible=true`
  (`docs/pane-pip.png`, `docs/pane-pip-dumpsys.txt`). An app without
  `android:supportsPictureInPicture` (`flags=0x310200`, no bit `0x400000`) is still refused to full
  screen with the reason, and so is a device whose hidden-API policy withholds the @hide setter
  (`pane mode=fullscreen why=pip none NoSuchMethodException`). Limits - the window's aspect ratio,
  corner and source rect belong to the pane app's own `PictureInPictureParams` - are in
  `docs/pane-pip.md`.
- **The last climate frame survives a restart, and every other AutoCan channel is closed with
  evidence.** Pushes are change-driven (the decoder compares the climate byte with `old_air_data`,
  then `air_show`, then `wind_level > 0 || powerFlag == 1`), so the pane would go blank on every
  restart; the frame is now cached as one pref (`car_climate_last`, `encodeClimate`/`decodeClimate`,
  `ClimateCacheTest`). `docs/vehicle-signals.md` now also records why the remaining doors are shut:
  the custom-data binder's `updateDataMsg*` have no caller, `Util.sendAirInfo` broadcasts
  `ACTION_AIR_INFO` only from the same window path, and neither `AutoSetting.apk` nor
  `AutoFloatWindow.apk` binds `CanService` or names an air field.
- **The car pane's AC block opens the vendor's own car screen, and a pane launch now names the
  freeform windowing mode.** On VF3 the decoder pushes an AIR frame only while `CanApp.air_show` is
  true, and that flag is written only by `CanActivity`'s resume/pause, so a cold boot never gets one;
  the AC block is now a tap target that opens that screen (logged as `air refresh ...`), which is the
  one live channel for L/R temperatures, AC, fan and wind path. `startOpen` also reflects the @hide
  `setLaunchWindowingMode(5)` - a bounds-only launch is ignored by images that need the mode named -
  and `freeformEnabled` flips `force_resizable_activities` next to `enable_freeform_support`, the
  pair the stock launcher sets together. `ProbeReceiver` answers two commands over the tailnet
  (`can`, `pane`) so both paths are measured on the unit itself. Channels the unit rules out and the
  smali that proves it: `docs/vehicle-signals.md`.
- **The detection overlay is opt-in and no longer appears when the launcher hides.** `MainActivity`
  asked for MediaProjection on every resume and restarted the capture service each time, so the
  warning window kept drawing over the 360 app while the launcher was paused - what the owner
  reported as "tự bật mỗi khi launcher ẩn đi". The standing choice now lives in `DetectGate`
  (SharedPreferences, off by default) and is only set by the detect screen's own Start/Stop; the
  projection grant is kept in the process and reused, never re-asked by the launcher. The overlay
  permission dialog moved from `MainActivity.onCreate` to `DetectTestActivity.onCreate`. Every
  add/remove logs `win overlay=… trigger=… launcher=foreground|hidden pane=…`, and the launcher logs
  `win launcher=foreground|hidden|focus-home|pane|resume-home` with the pane rect.
- **App log: one file per day, mirrored line by line.** `/sdcard/Download/za002-launcher/logs/
  app-yyyyMMdd.log` replaces the 15-minute `Download/za002-log` chunks, and each line is copied to
  the mirror as it is written instead of every 10 s, so a killed process loses no unmirrored tail.
  A failed mirror is logcat-only (would recurse otherwise) and one `AppLog.shared()` per process
  ends the duplicated lines the unit's chunks showed (two instances appended to the same chunk).
- **CAN probe: per-bind gid list, wrapped causes, a channel verdict and the raw-UART answer.**
  Every vendor bind logs `can bind groups=… aid_inet=… service=…`; `binderCall` logs success and
  appends the exception's cause chain (`cause=…`); the decoder line now carries both
  `hcnhw/can_type_settings` and `hcnhw/car_model_settings` (13811 → VF3) plus the lookup's exact
  error; and the minute heartbeat adds `can channels frames=… settings_speed=… settings_gear=…
  air_pushes=… serial=…` so a silent bus is never mistaken for an idle one. `probeSerialPort` logs
  the real `/dev/ttyS2` open failure. Findings and the vendor-code evidence: `docs/vehicle-signals.md`
  ("VF3 audit").
- **The detector runs while the launcher is visible, when a real app window is on screen, and the
  launcher's own drawing is masked out of every frame.** The gate in `ScreenCaptureService.onFrame`
  skipped every frame while the launcher was visible, which killed detection for the whole
  freeform-pane layout. `LauncherWindow.appPane` (set by `MainActivity.startPane` /
  `onWindowFocusChanged`) now carries the screen-px rect of the freeform window that took focus;
  with it the service captures, paints everything outside that rect black
  (`launcherMaskBands`, mirror px, edges rounded inwards) and runs the same tiles/thresholds, logging
  `detect mask pane=… bands=…`. No pane → the old skip line and null bus; a full-screen app still
  leaves the launcher paused, which is the unchanged path. `LauncherMaskTest` pins the mapping.
- **Frames are paced by their own measured cost, and the far tile runs every 2nd frame — 3.0 → 8.1 fps
  on the emulator, 68 → 52 ms of work per frame.** The fixed `DETECT_INTERVAL_MS = 334` cap made
  every box up to a third of a second stale, and both tiles ran on every frame although the far band
  moves ~5 m per far frame. `DetectPacer` waits `detectMs + 50` clamped to 120..400 ms and `FAR_STEP=2`
  halves the two-tile spend (near tile always runs); the per-tile `Bitmap` and the per-run output-tensor
  allocation are gone. Every frame logs `detect ms=.. tiles=.. far=..`. Method, raw medians and the
  still-unverified car risks: `docs/detect-latency.md`.
- **The 360 warning layer now sees out to the legal safe distance for the current speed, has three
  warnings, and draws a third of its old size.** (1) The detector fed the whole 1600x720 frame through
  one square, shrinking by 0.2: a 1.5 m car at 50 m is 20 px on the frame but 4 px in the model, far
  under SSD300's 21 px floor (its smallest default box is 0.07 of the input, Liu et al. ECCV 2016
  §3.4), so distant traffic was invisible. The far tile is now one square native crop whose width
  follows the legal minimum following distance - Thông tư 31/2019/TT-BGTVT Điều 11: V ≤ 60 → 35 m,
  60..80 → 55, 80..100 → 70, 100..120 → 100 - with `cropW = 14400 / d` (computed, no table), clamped
  to 140..600 px and scaled into the 300 input: 411 px at 35 m (zoom 0.73), 261 at 55, 205 at 70
  (zoom 1.46), 144 at 100 (zoom 2.08). Truncated, not rounded, because 262 puts a 55 m car at 20.98
  px. Speed comes from AutoCan's own `car_speed_value` mirror, averaged over one second with 3 km/h
  hysteresis at 60/80/100 so the crop does not flap; no speed at all keeps the 55 m band and logs
  `range speed=none band=55`. Each band change logs `range speed=64 band=55 crop=261 zoom=1.15`.
  The old 1000x420 near crop at scale 0.3 stays on every frame for 0..25 m, both kerbs, blind spots
  and lane offset. Two inferences per frame; past 150 ms the far tile runs every second frame
  (`far every=2`). The service logs `cap started ... detect max=50m model=ssd300`. (2) Classes:
  person / motorcycle / car / truck (COCO 0/3/2/7) with Vietnamese labels, bicycle and bus dropped.
  (3) Warnings: blind spot (nearer than 6 m and beyond 0.6 of the half-width, chip `ĐIỂM MÙ`),
  forward collision from TTC = distance / closing speed, closing measured per track
  (`warn bs dist=`, `warn fc dist= ttc=`, `warn lane off=`), and the lane offset line. (4) The car
  model and its lane shrink to a third about the car's bottom centre (`OVERLAY_SCALE = 1/3`).
- **The 360 warnings draw in a system overlay window, and the five HTTP calls share one Ktor
  client.** (1) The warning drawing lived in the launcher's Compose tree, so while the stock
  360 view was in front there was nothing on screen but the camera image - the lane line and the
  ghost never appeared. `ScreenCaptureService` now adds a `TYPE_APPLICATION_OVERLAY` view
  (`FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCHABLE`, full screen) whose `onDraw` calls the same
  `OverlayRenderer.draw`, and invalidates it on every detected frame; the launcher's own screen
  still gets nothing because the service keeps dropping frames while it is visible. That Compose
  preview canvas is deleted (`DetectTestActivity` keeps its start/stop buttons and one status
  line): one drawing path, not two. `SYSTEM_ALERT_WINDOW` is declared and asked once per process
  from `onCreate` (`ovl request`), the service logs `ovl perm=<bool>`, `ovl add ok|fail=<...>`,
  `ovl draw objs=<n> lane=<ok|off>` each minute and `ovl remove`. (2) Weather, reverse geocoding,
  speed limits and both probes used `HttpURLConnection` - a new connection per call, no pool. They
  now go through `Http` (Ktor 3.6.2 with the OkHttp engine): one client, HTTP/2 multiplexing,
  transparent gzip, 4 MB disk cache in `cacheDir/http`, 8 s connect / 10 s read, one line per call `http code=<n>
  bytes=<n> url=<host>`, per-call timeouts preserved (speed limits 5 s, weather 10 s).
  `Http.install(this)` runs in `onCreate` before the first probe call; the probe's own HEAD now runs
  on the default route (the engine has no per-request `Network` pin) and still logs its code or
  failure. Parsing, retries, timeouts and cache logic are untouched.
- **The pane never went full screen because three vendor broadcasts were missing, and the weather
  card was blind because the uid had no network.** (1) The pane path only set bounds; HLauncher's
  `Workspace.startFreeform`/`startFreeformActivity` also tell the vendor window service
  `action.hcn.launcher.freeform.start` before the activity and `...freeform.move` right after, and
  `Launcher` listens for `...freeform.stop`. `launchPane` now sends the same three (`pane bcast
  start|move|stop`), keeps the bounds and `NEW_TASK|LAUNCH_ADJACENT`, and the automatic
  full-screen fallback is gone: a pane that has not taken focus after 1.2 s logs `pane nofocus
  try=<n>` and is retried exactly once, never replaced by full screen. `onResume` with no pane up
  sends `stop`. (2) `netdiag`/`netdiag2` on the unit show `inet=granted net=none tcp=fail:
  SocketException: socket failed: EPERM` while Termux on the same box pings 1.1.1.1 and reaches
  Open-Meteo, so the app now asks `ConnectivityManager` for a network instead of assuming the
  default one: `net api active=<handle|none> caps=<...> bindok=<bool>`, one `requestNetwork`
  waited on for 10 s (`net req onAvailable=<id>` / `onUnavailable`), `net info` with every
  network's type/state and `TrafficStats.getUidRxBytes`, a read-only `net settings` dump of
  `restrict_network_type0`, `net_uidfw`, `mobile_data`, `hcn_AirplaneMode`, `data_saver_mode`, and
  the weather request goes over that `Network` (`Network.openConnection`) logging `weather
  via=bind|direct ok=<temp>` or `weather via=<via> failed <Exception>: <msg>`. Needs
  `ACCESS_NETWORK_STATE`. (3) CAN: the data binder is bound by `DATA_CTRL_SERVICE` explicitly
  (`com.hcn.autocan/com.hcn.autocan.service.CanService`, `BIND_AUTO_CREATE`), and the log now says
  `can action bind ok descriptor=<...>`, `can cb bytes=<n> first=<16 hex>`, `can decoder=<class>
  type=<can_type_settings>`, `can sys <key>=<value>` per `Settings.System` change
  (`car_speed_value`, `key_can_gear`, `key_can_average_speed`, `key_can_speed_unit` - keys the
  vendor's own decoders `putInt`, e.g. `RaiseChery5XDomesticDataDecoder:8189`) and a
  `can frames=<n> sys_speed=<v>` heartbeat each minute. The unit's type `...->VF3->...` maps to
  `com.hcn.autocan.XZM.VF3.XZM_VF3_Decoder`, which `CanService:5477` instantiates; the class is
  only looked up in AutoCan's own ClassLoader, never run. Displayed speed already reads
  `car_speed_value` first, GPS is the fallback.
- **Light-mode glyphs, the pane crash, and the silent CAN bus.** (1) Weather, telltale and calendar
  glyphs were drawn with dark-theme literals (`#D8DCE3` cloud, `#D6D8DC` snowflake, `#B9BEC6`
  battery, `#8D929D` chevrons, `#4A5568`-ish), i.e. white on the light surface at 1.0-1.6:1. They
  now take `LauncherPalette.glyph` (inkDim by day, the old snow by night) and `LauncherPalette.sun`
  (`#B45309` by day, `#F2C94C` by night); the battery fill uses `palette.green` (`#11702F` by day,
  5.5:1). The lane-state label and the 360 warning label ride their own colour as a chip with
  `inkOn(fill)` ink, and the lane streaks take `palette.ink` instead of `Color.White`.
  `ContrastTest.chromeGlyphsClearGraphicsAaInBothThemes` and `colouredChipLabelsClearAaOnTheirOwnFill`
  assert 3:1 graphics / 4.5:1 text. (2) Opening an app from the grid threw
  `IllegalArgumentException: ActivityView.StateCallback is not interface` - the embedded
  `android.app.ActivityView` path built a `Proxy` over an abstract class. That path is deleted;
  every open (rail, list, widget) goes through one `launchPane(component, from)` that starts a
  system freeform window on the pane rect (`makeCustomAnimation` + `setLaunchBounds` +
  `NEW_TASK|LAUNCH_ADJACENT`), logs `open <pkg>/<class> from=rail|list|widget launch=ok|<Exception>:
  <msg> [resolve=.. exported=..]` for vendor packages, checks `hasWindowFocus()` 1.2 s later
  (`pane focus <from>=app|launcher`) and falls back to full screen only when that call threw or no
  window came up. (3) `netdiag2` follows the `EPERM` socket: interfaces, active network + caps, UDP,
  TCP by name to 443 and 80, one `ping -c 1 8.8.8.8` exit code, one HTTP HEAD through the explicit
  `Network`. (4) CAN discovery once per start: every service of `com.hcn.*`, `com.tmas.*`,
  `com.rambo.tmas`, `com.ahzc.*`, `com.autochips.*`, `ivicar.*` is listed and bound 2 s with its
  `interfaceDescriptor` logged, `car_*`/`hcn_*` Settings keys and `*can*` properties are read, and a
  minute with zero frames logs `can silent services=<n> bound=<n>`.

- **Light theme is a light theme, and the 360 warning can finally see the screen.** The chrome used
  to keep its navy (one white card on a navy surface with `Color.White` text); every chrome colour
  is now a field of `LauncherPalette` - `ink`, `inkDim`, `green`, `panel`, `onCard` (picked by
  `Contrast.inkOn(card)`), `onAccent` - so `values/` draws near-black ink on `#EDF1F7` with light
  panels while `values-night/` keeps the exact navy set it had. Contrast is asserted, not eyeballed:
  `ContrastTest.lightThemeIsLightAndItsChromeClearsAa` holds ink, dim ink, panel ink, card label and
  the green accent to WCAG AA, and `nightThemeKeepsTheOldChrome` pins the night palette. Model art
  (wheels, glass, speed-sign face, streaks, the YouTube triangle) keeps its own literals. The
  MediaProjection consent the 360 detector needs is now asked by the launcher itself on the first
  resume of each process (the car has no adb), and `ScreenCaptureService` holds the session while
  the launcher is visible, stopping on `onStop` so the model is not run off-screen. The probe file
  gets `cap request`, `cap granted`, `cap denied <Exception>: <msg>|resultCode=<n>`,
  `cap started display=<w>x<h>`, `cap stopped why=<launcher not visible|projection ended|...>` and a
  `detect frames=<n> last=<label> conf=<0..1>` heartbeat every 10 s.

- **The three failures the owner's log showed now name their cause.** (1) Network: the app's own
  socket was refused with `EPERM` although the manifest holds INTERNET, so every start and every
  failed weather fetch writes one `netdiag uid=<uid> inet=granted|denied net=<wifi|mobile|ethernet|
  none> dns=ok|fail:<Exception>: <msg> tcp=ok|fail:<Exception>: <msg>` line (INTERNET checked for the
  app's own uid, one `InetAddress.getByName("api.open-meteo.com")`, one connect to `1.1.1.1:443`
  closed at once, 4 s cap): `inet=denied` is the ROM/kernel keeping the uid out of AID_INET,
  `inet=granted` with a failed tcp is a firewall/SELinux, not this code. (2) Location: Android 12
  ignores a FINE request that does not also ask COARSE, so both the weather card and the speed tile
  now ask `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION` in one request (the speed tile used to
  ask FINE alone). (3) Taps: every route that can open another app writes
  `pane tap <pkg>/<class> path=openTile|column|widget|other` before the pane attempts, so a tap that
  misses `launchInPane` shows which path it took. UI, package and launch behaviour unchanged.

- **Probe now says why weather, climate and pane launches fail, in the file the owner can pull.**
  Weather: `weather perm coarse=.. fine=.. providersAllowed=gps,network|none locationEnabled=0|1`
  at every fetch, `fix gps|network|last <lat>,<lon>`, `no fix from <provider> within 6s`,
  `refused <provider> <Exception>: <msg>`, and `weather ok city=.. temp=.. source=.. latencyMs=..`
  or `weather failed <Exception>: <msg> url=<first 120 chars>`. AutoCan air bind:
  `air bound, callback registered` / `air no CanService on this build` / `air bind refused ...`
  and one `air first callback ac=.. left=.. right=.. fan=.. flow=..`. First chunk after start also
  carries `app net=wifi|mobile|none` and one real `app http status=<code> latencyMs=<n>` request
  from the app's own process (8 s timeout, background, never blocks start). Pane: one
  `pane features freeform=.. secondaryDisplays=.. embed=..` at start; two logged launch attempts -
  A copies the stock HLauncher (`pane A stock bounds=l,t,r,b flags=10001000`, bounds only, ROM
  places the window) and B keeps the @hide windowing mode (`pane B freeform-mode bounds=..
  reflection=ok|missing`) - each checked 1.5 s later with `pane A|B ok|fullscreen`; both failing
  writes `pane both failed` and `pane fallback fullscreen why=..`. Screens and behaviour unchanged
  otherwise; the weather URL still is Open-Meteo, and nothing here writes to the car.

- **Every readable car signal in one chunk.** The launcher now logs, into the same
  `files/logs/app-yyyyMMdd-HHmm.log` chunk it already writes:
  a full dump of `system`, `global` and `secure` Settings (read straight from the provider's
  `name`/`value` rows, truncated at 64 chars, no `car_*` filter — the vendor mirrors its keys under
  other names too), a per-key delta for later changes in any of those namespaces, every
  `persist.vendor.*` / `persist.sys.*` / `init.svc.*` property (reflection on
  `SystemProperties.get()` first; the API 36 emulator answers `NoSuchMethodException` once and
  `getprop` is used instead), the AutoCan climate state, and **both** AutoCan data callbacks
  (`CallBackDatatEventByte` as hex + length + ms since the previous frame, `CallBackDatatEventString`
  as text) through the new `ICustomDataServices` binding on
  `com.hcn.autocan.service.CanService` / action `com.hcn.autocan.action.DATA_CTRL_SERVICE`.
  Each chunk starts with `chunk begin version=<> boot=<>`. Nothing new on screen.
  Measured on emulator-5554 with `autocan-sim` answering the data binder: one chunk of 497 lines
  holding 84 property lines, the full 3-namespace dump, live deltas for `car_seat_belt` (system),
  `probe_global_2` (global) and `probe_secure_2` (secure), the climate change, and frames
  `frame kind=byte len=5 sinceMs=2009 data=02021000ff` /
  `frame kind=string len=11 sinceMs=1 data=sim frame=1` arriving every 2 s. Tests 82 / 14 / 0.
  arm64 `app-release.apk` 9,509,565 B, sha256
  `2a5a5ccc54d7fa65e4eee1fdb1e8c7e43cb0d0c1d60c7161a61e130284a450e5`.

- Each chunk is also mirrored to **`Download/za002-log/<chunk>.log`** (MediaStore Downloads, no
  permission needed on API 29+), appended in place every 10 s, so the log can be pulled from the unit
  with `adb pull /sdcard/Download/za002-log/` or copied off with any file manager — no root, no
  `run-as`. Measured: internal chunk and `/sdcard/Download/za002-log/app-20261208-1600.log` hold the
  same 48,661 bytes (md5 `44b40d6b42d330957a4fbd01bc86e496`); the mirror reuses the existing document
  after a restart instead of creating `(1)` copies.


- The launcher now owns the whole panel: `applyStatusBar` calls
  `WindowCompat.setDecorFitsSystemWindows(window, false)` before hiding the bars, so nothing is
  reserved for a status or navigation strip and the 1600x720 board starts at y=0. Measured with the
  launcher focused: `type=statusBars` and `type=navigationBars` both `visible=false`, and a pixel scan
  of `docs/fullscreen-launcher.png` shows rows 0 and 719 launcher navy `25,35,58`, no `48,48,48`
  strip. A swipe down still shows the bars for a moment with light icons
  (`docs/transient-bars-emulator.png`). A freeform app in the column is a foreign window and brings
  the bars back; the global `policy_control=immersive.full=*` covers the Android 12 unit but is a
  measured no-op on the API 36 emulator.

- The speed streaks behind the car: `streaks()` in `MainActivity.kt` draws 7 short dashes per lane
  line, sliding from the horizon to the bumper, growing and brightening as they come closer. One
  `rememberInfiniteTransition` drives both strips; `streakDurationMs()` (CarLayout) sets the cycle to
  `24_000 / kmh`, clamped to 180..1600 ms so slow speeds do not strobe and fast ones do not blur,
  and returns null at 0 or no speed so a parked car shows no streaks at all.

- The car's plate reads **VF3** (was TMAS): `DEFAULT_PLATE` is the model the pane draws by default.

- The sign row is half its old size: the limit sign 52 dp (was 104), the other signs 38 dp (was 76),
  gap 4 dp (was 8), same scroll, same order, same place above the car; the Compose-drawn disc's
  number follows at 26 sp (was 52). Tests 75 / 13 / 0. arm64 `app-release.apk` 9,509,565 B, sha256
  `9a7af2e6d7ef3db14672e06a1c73d852ab42eef9d8e04a14e9195bf22bee5901`.

- The column app now ends where the cards end, not past them: the freeform window is launched on
  `Home.COLUMN_H = CARD_A + CARD_B + CARD_C = 718` dp (the drawn cards, 2 px short of the panel edge)
  minus the 24 px caption strip SystemUI hangs above a freeform window, so caption + content cover
  `0..718` together. Measured frame `[1040,24][1504,718]` (was `[1040,24][1504,720]`, which ran into
  the strip under the cards); a pixel scan of `docs/column-cards-emulator.png` and
  `docs/column-app-emulator.png` puts both at rows `0..717` in the column.
  `PaneBoundsTest.appTakesTheWidgetColumnWhole` now derives its expectation from `Home` instead of
  literal numbers. Tests 74 / 13 / 0. arm64 `app-release.apk` 9,509,565 B, sha256
  `381bbe996ee82845d9cc9af935eccf3b932a7d444d3aafd8d319f438996540bd`.

- Pressing a tile now opens the app on the **whole right-hand widget column** instead of a 232 dp
  half-slot: the clock, media and calendar cards step aside while the window is up and come back when
  it closes (`columnTaken`, driven by window focus), and the column keeps its width so the right rail
  never jumps. `columnEdges()` replaces `slotEdges()`, so the window lands on `[1040,24][1504,720]`
  measured on the emulator - the same rect the cards occupied - and the car pane and speed cluster
  stay fully visible. Long press is deleted: with the column taken whole it did exactly what a tap
  does, so the second path and its `onTileWindow` plumbing are gone. The remembered app moved from
  `slot_0`/`slot_1` to one `pane_app` pref. Tests 74 / 13 / 0; emulator frames and screenshots in
  `docs/windows.md`. arm64 `app-release.apk` 9,509,565 B, sha256
  `ec28bf9269b01660a17edd7d690f8dc60607472be192ba7ea4351735bf4d83cd`.

- The posted limit is now a **real Vietnamese P.127 sign**, not a line of text: `SignRow` above the
  car draws the bundled 330×330 PNG for the number a source returned (104 dp) and throws away the
  small "Giới hạn 30" line — 30 on a 20 sp row was unreadable from the driver's seat. Speeds the
  artwork set does not carry (35, 55 …) draw the same disc in Compose; no number draws nothing, and
  the row scrolls sideways when more signs arrive instead of wrapping or shrinking. P.130, P.131a,
  I.407a/b and W.203b are bundled for the same row (`docs/road-signs.md` has file ↔ Commons URL ↔
  public-domain licence). Every `—`/`--` placeholder is gone from the pane — fan, AC set points,
  gear, battery, weather, media rows, range slot — and the value is simply blank (fixed slots, so
  nothing moves); the vendor `airFlow` field is labelled **Quạt** now that it is not mistaken for
  outside wind. `-PfakeSignals=true` compiles a stand-in CAN feed (`BuildConfig.FAKE_SIGNALS`) so one
  emulator shot shows every field with three signs; the release APK is built with it off
  (`docs/fake-signals-emulator.png`, `docs/app-in-slot-emulator.png`). Freeform slots moved out from
  under the car pane: they are the two halves of the widget column (1040–1272, 1272–1504), and a
  plain tap now opens the app there — the launcher and the car pane stay visible. `freeformEnabled()`
  flips `enable_freeform_support` itself (the write needs WRITE_SECURE_SETTINGS; a normal install
  falls back to full screen with one toast), so the car no longer needs adb. Tests: 74 / 13 / 0
  (`speedText` went with the old text row); arm64 `app-release.apk` 9,509,565 B, sha256
  `7c0ec15888af4c7e7c3a7667092e8d5a6761cad5ae6f66c992311758aac9fbf9`.

- Posted limit is no longer Goong-first: the chain is **TomTom → Valhalla → Goong**, first number
  wins. TomTom Snap to Roads runs when `local.properties` has `tomtom.apikey` (→
  `BuildConfig.TOMTOM_APIKEY`); it needs two points (one point is `400 INVALID_REQUEST`), so the
  second point is the previous fix within 300 m, else 20 m behind the GPS bearing, and TomTom is
  skipped when neither exists; `route` is an array, the limits live in `properties.speedLimits`, the
  last non-null entry wins, `Maximum` beats `Recommended` (`source=tomtom-recommended`) and only
  `unit=kmph` is used. Without a TomTom key the free public OSM Valhalla
  (`valhalla1.openstreetmap.de/trace_attributes`) answers instead — keyless, `shape_match=map_snap`
  with the same two points, `edges[].speed_limit` from the last edge. Goong stays as the final source
  with its 401/403 `Goong chưa bật Speed Limit` toast. Placeholders are gone: no number → the limit
  row, the address line and the 96sp GPS speed (after `SpeedHold`'s 10 s) render an empty string, no
  `—`. A provider's own 4xx/5xx is silent; the single `Chưa lấy được giới hạn tốc độ` toast (60 s
  gate) fires only when every source failed. Log lines are now `provider= status= latencyMs= lat= lon=
  maxspeed=` in the same 15-minute chunks kept 30 days. `:app:testDebugUnitTest` 75 tests / 13 suites /
  0 failures (71 / 13 before); arm64 `app-release.apk` 9,309,121 B, sha256
  `7a92d8be325b2390d0e00e1c87fe64e411a77534365dee99a290bb9b55aa15c7`. Emulator evidence, real replies:
  `docs/speedlimit-tomtom-emulator.png` (`Giới hạn 30`, Quan Hoa HN, logcat `speed limit 30 from
  tomtom`) and `docs/speedlimit-empty-emulator.png` (no number → the limit row is blank, no dash).

- Address failures now raise one short toast, and the phone-keyed API attempts land in a 15-minute
  chunked log kept 30 days. Address chain: `VietMap lỗi (401) — dùng Nominatim` when only VietMap
  fails, `Không lấy được địa chỉ (kiểm tra mạng hoặc API key)` when VietMap and Nominatim both fail.
  Goong speed limit (`speedlimit.goong.io`, `max_speed`) joins as the first `SpeedLimitSource`;
  401/403 from Goong is the normal "service not enabled" state → `Goong chưa bật Speed Limit` toast
  and `Giới hạn —` in the pane, so enabling the service needs no new build. Both toasts are gated to
  one per distinct message per 60 s (`AddressToastGate`) and shown through the activity's own
  `Toast`. The last address stays on screen while a new ~100 m cell is fetching; a Goong failure
  shows `—`, never the previous cell's limit. Log: `filesDir/logs/app-yyyyMMdd-HHmm.log`, slots at
  :00/:15/:30/:45, files older than 30 days pruned on each new chunk, one line per API attempt
  (ISO time, level, provider, HTTP status or exception class, latency, lat/lon 3 dp, short result),
  no key, no URL, no body. `:app:testDebugUnitTest` 71 tests / 13 suites / 0 failures (63 / 12 before
  the merge), arm64 `app-release.apk` 9,309,121 B, sha256
  `51ea3eba220e30c5357adbf5de361fb81553ca66c4060e1fe26872a3a148a8ca`. Emulator evidence:
  `docs/address-toast-emulator.png` (`VietMap lỗi (401) — dùng Nominatim`),
  `docs/goong-toast-emulator.png` (`Goong chưa bật Speed Limit`); details in `docs/address-vietmap.md`.
- An empty weather card recovers in 20 s instead of 15 min: the `produceState` loop now sleeps
  `RETRY_MS` (20 s) while `weather == null` and keeps `REFRESH_MS` (15 min) once a reading exists, so a
  first fetch that fails (fresh install, no data after boot, no location fix yet) no longer leaves the
  clock-plus-icons card blank for a whole refresh period. No placeholder was added and a failed fetch
  still keeps the cached reading. Skipped an `ON_RESUME` refetch: the home activity stays alive and
  the short retry already covers the cold-start case. `:app:testDebugUnitTest` 63 tests / 12 suites /
  0 failures, arm64 `app-release.apk` 9,292,737 B, sha256
  `b32551e8820c2d3e7f8e23de8d3917fb86f5ded5bad88338ffd6983643cd982d`. Emulator evidence
  (`emulator-5554`, wifi off then on, cache wiped with `pm clear`): logcat `Za002Weather` shows
  `15:21:00` attempt, `fetch failed: UnknownHostException`, next attempt `15:21:26` — 20 s later —
  then `15:22:11 weather from 21.045,105.791: 30°C Ít mây`; frame in
  `docs/weather-card-emulator.png` (`15:22`, `Đà Nẵng`, `30°C`, `Ít mây`, `62,0%`, `5,8 km/h`).

- Street address now comes from VietMap reverse geocoding (`maps.vietmap.vn/api/reverse/v3`), with
  Nominatim kept as the fallback on non-2xx, timeout, empty body or a blank `display`. `display` is
  tidied into one line by starting each `boundaries[].full_name` on a new `, ` part. The key is read
  from `local.properties` (`vietmap.apikey`) into `BuildConfig.VIETMAP_APIKEY`; a missing key compiles
  to an empty field and silently keeps the Nominatim path. The ~100 m grid cache and the 1 req/s
  pacing stay, keyed per provider (`vietmap:<cell>` / `nominatim:<cell>`); 5 s per request, ~6 s per
  refresh, off the main thread. `:app:testDebugUnitTest` 63 tests / 12 suites / 0 failures (59 / 12
  before), arm64 `app-release.apk` 9,292,737 B, sha256
  `4a5e717da49c02ac4e82b653138c826a64d165d94aa30467809a81d3612c5f88`. Emulator evidence:
  `docs/address-vietmap.md`, `docs/address-vietmap-emulator.png` (VietMap street),
  `docs/address-vietmap-fallback-emulator.png` (key removed → Nominatim).

- Integration APK for the car, now with the freeform slot route (item 15: pane-freeform `a9815e3`
  merged into integration as `b507dd0`): arm64 `app-release.apk` 9,292,737 B, sha256
  `8ea94aa54d851ad1368f57f75010b8c5aa9b945b6f9fdb85794a5b8ab21bdd12`, `:app:testDebugUnitTest`
  59 tests / 12 suites / 0 failures (56 / 11 before the merge, +3 from `PaneBoundsTest`). Served at
  `http://127.0.0.1:8901/za002-launcher-integration-b507dd0.apk` (download-back sha256 matches).
  Both features confirmed in one frame on `emulator-5554` (arm64+x86_64 variant of the same commit):
  `docs/integration-b507dd0.png` — `Nhập model` chip, media card, Nominatim street line — and
  `docs/integration-b507dd0-windows.png` — launcher plus two freeform window slots.
- Integration APK for the car (item 13 + item 22 merged into one build): arm64 `app-release.apk`
  9,292,737 B, sha256 `65aca5ff1b7a9abd418dbca63fd9dd9859a6211e78316830c2494dd1667b716f`,
  56 tests / 0 failures. Home screen on `emulator-5554` (arm64+x86_64 variant of the same commit):
  `docs/integration-7010163.png` — `Nhập model` chip, media card and the Nominatim street line all
  present in one frame.
- One speed, resolved once: CAN (`car_speed_value`) wins, GPS (`Location.getSpeed()*3.6f`, only when
  `hasSpeed()`) is the fallback, and the GPS listener is only registered while the bus is silent. Both
  the 96sp tile and the 34sp row read the same resolved number via `SpeedHold` (`ModelImport.kt`); with
  both sources gone the last reading holds for at most 10 s then shows `—`, never a fabricated 0. The
  model-name chips under the car are gone; the 360 chip and the five paint dots are unchanged.
- Import a car model from an image: the "Nhập model" chip opens `ActivityResultContracts.OpenDocument`
  (`image/*`, no new permission), copies the bytes into `filesDir/models/<id>.img` under an 8 MB cap,
  and decodes it at a bounds-derived `inSampleSize` so a large photo cannot OOM the 4 GB unit. The
  image renders fit-centre in the existing slot (no crop, no stretch); imports are listed, reselectable
  after reboot, and deletable from the same sheet. A file over 8 MB or one that does not decode keeps
  the current model and toasts once instead of crashing. Evidence: `docs/model-import.md`,
  `docs/model-import-before.png`/`docs/model-import-after.png`/`docs/model-import-restart.png`,
  `52 tests / 10 suites green` (`ModelImportTest` 8), release `app-release.apk` 9,292,569 B,
  sha256 `31d501ff290746c0781f38a710a7980a5b769130cf62727b0d494173b4ae7da1`.
- The media card is bound to the real `MediaSession` instead of a fixed "Music" label: app label
  and track title from the active controller, three buttons on `TransportControls`, `—` when
  nothing is playing. Access comes through a new `MediaListener` notification-listener (the
  signature `MEDIA_CONTENT_CONTROL` cannot be requested); without the grant the card shows a single
  "Cấp quyền đọc nhạc" link and dashes, and the old AudioManager media-key dispatch stays as the
  no-session fallback. Session choice is a pure, tested `pickSession()` (playing first, else most
  recently active).
- The car column now prints the current street from GPS + Nominatim on one line under the model
  chips: reverse geocode on a new ~100 m grid cell, one disk-cached address per cell, at most one
  request/second process-wide with 5 s/15 s backoff on 429/503, a policy User-Agent, and `—` with
  no fix/network/cache — never a stale cell's or an invented address. Endpoint is one constant for
  a future self-host.
- PiP: the main activity declares `supportsPictureInPicture` and the matching `configChanges`, and
  every launch appends `pip=<bool> smallestWidthDp=… densityDpi=…` to `files/launcher.log` and
  logcat, so the next install on the car records whether this ROM really has PiP.
- `./gradlew testDebugUnitTest` 56 tests / 0 failures after the merge with the speed/model import
  branch (up from 44 there and 52 before it; new `AddressTest` covers the address grid + cache,
  `speedText()` and `pickSession()`). Evidence and limits (Bluetooth and PiP on the car still
  unmeasured): `docs/media-address-pip.md`, `docs/media-address-pip.png`, `docs/media-granted.png`.

- **Long press a tile and its app opens as a freeform window right of the launcher**, so the grid
  stays usable and one screen holds three apps (launcher + 2 windows). Two 520x720 slots fill the
  1040 px right of the grid: `slotEdges(0)` = `Rect(560, 0 - 1080, 720)`, `slotEdges(1)` =
  `Rect(1080, 0 - 1600, 720)`, same `setLaunchBounds` + hidden `setLaunchWindowingMode(5)` path as the
  pane route. Tap keeps its old behaviour (pane → freeform over the grid → full screen). The
  arrangement lives in `SharedPreferences` (`windows`, `slot_0`/`slot_1`) and a cold start reopens it;
  no freeform on the image means full screen plus one toast, no crash. Measured on emulator-5554
  (1600x720, density 160, launcher set as HOME): both windows `mode=freeform` at their slots with the
  launcher visible behind, and one gesture per third of the screen changed 60,212 px (launcher swipe),
  228,577 px (Chrome swipe), 78,608 px (Contacts FAB) - 0 px in either neighbouring region.
  Evidence: `docs/windows-three-apps.png`, `docs/windows-touch-*`, `docs/windows-slots-dumpsys.txt`,
  `docs/windows-freeform-off-toast.png`; method and limits in `docs/windows.md`. 47 unit tests green
  (46 before, 1 new for `slotEdges`).

- A grid tile's app now really runs over the grid pane: `openTile` keeps the embedded
  `ActivityView` as route 1, opens the app as a **freeform window on the pane's own rect**
  (`ActivityOptions.setLaunchBounds(paneBounds(density))` + hidden `setLaunchWindowingMode(5)`) as
  route 2, and only falls back to full screen - with one toast - when the global
  `enable_freeform_support` is off. No new permission, no `sharedUserId`, manifest untouched;
  `tools/car-freeform.sh` turns the two global settings on over adb. Measured on emulator-5554
  (1600x720, density 160): `mode=freeform`, `mBounds=Rect(96, 0 - 560, 720)` = rail 96 → rail+grid
  560, and a swipe inside the window changed 98,031 pixels inside x 96..560 and 0 outside, so the
  app takes touch and the launcher around it does not. Evidence: `docs/pane-freeform.png`,
  `docs/pane-freeform-touch.png`, `docs/pane-freeform-dumpsys.txt`; mechanism and limits in
  `docs/pane-freeform.md`. 44 unit tests green (2 new for `paneEdges`).

- The centre car pane now fills the room the half-size VF3 left empty: plate (38sp) and speed
  (34sp, same `speedKmh` source, `—` when neither CAN nor GPS answers) above the model, lane-keeping
  state (32sp) and an obstacle warning (30sp, shown only when `DetectionBus` has a live frame) below
  it. Lane colour (blue/yellow/orange/red) comes from a new pure function, `laneStatus()` in
  `CarLayout.kt`, tested at all four thresholds plus the lane-line interpolation (45 tests / 0
  failures, up from 43). Text sizes and contrast ratios measured on-device via `screencap`, not
  estimated: 26–30 px tall, 6.2:1–13.6:1 against the `rgb(25,35,58)` background (WCAG AA floor is
  4.5:1). Evidence: `docs/pane-fill.md`, `docs/pane-fill-{before,after}.png`.
- The owner can repaint the VF3: five 14dp dots under the model chips (yellow, white, black, red,
  blue, ~10dp apart, selected one ringed white) swap the centre-pane render instantly, and the pick
  is kept in `SharedPreferences` (`car`, key `car_color`) so a restart opens on it. All five
  `res/drawable-nodpi/vf3_model_<colour>.webp` share one geometry (285,31-1891,1585), so a tap only
  changes the drawable; `vf3_model.webp` is gone, yellow lives once as `vf3_model_yellow.webp`.
  Mapping is pure (`carDrawable`), pinned by 2 unit tests (27 tests / 7 suites green). Evidence:
  `docs/car-color-{yellow,white,black,red,blue}.png` and `docs/car-color-restart.png` (emulator-5554,
  1600x720; the restart shot is pixel-identical to the blue one and `car.xml` holds `car_color=blue`).
- Integration build: `integration` merges `toolchain` (e601f06), `contrast` (88e07ca), `ondine`
  (020ac17), `shrimp` (16ba49d) and `rasbora` (dd743c8: `IconChip` glyph centring + theme-following
  app list) into one APK for a first install on the car. Only `CHANGELOG.md` conflicted (overlapping
  Unreleased lists); both sides were kept. Toolchain
  stays Gradle 9.9.3 + AGP 9.6.0-alpha08 because `assembleDebug` and 35 unit tests (8 suites) pass on
  it. Evidence: `docs/integration-home.png` plus the merged-theme shots `docs/final-light.png`,
  `docs/final-dark.png`, the five paints `docs/final-car-{yellow,white,black,red,blue}.png`, the
  2x icon crop `docs/final-icons.png`; install run-through in `docs/install-checklist.md`.
- The centre pane draws the VF3 as a real photograph (`res/drawable-nodpi/vf3_model_yellow.webp`, 512×495
  RGBA rear-view render, `ContentScale.Fit`) instead of the hand-drawn vector; the VF5 picker entry
  has no photo yet and keeps its vector. Render: carimage.dev (meterapp) —
  `docs/credits.md`.
- Toolchain moved to Gradle 9.9.3 + AGP 9.6.0-alpha08 (9.6.0 has no stable release yet; latest
  stable is 9.5.3) with built-in Kotlin, so `org.jetbrains.kotlin.android` is gone and `kotlinOptions`
  became `kotlin.compilerOptions`; Kotlin Compose compiler plugin 2.5.0, Compose BOM 2026.09.00 (2026.11+
  needs compileSdk 37.1, above AGP 9.6's API 37 ceiling), compileSdk 37. minSdk 29 / targetSdk 31 stay
  as they are for the real unit. Measurements and versions: `docs/toolchain.md`.
- Release builds are minified and resource-shrunk (R8 full mode) and signed with the debug key for
  test installs: 21,040,651 B unshrunk unsigned → 2,760,732 B. A Baseline Profile generated by the
  `:baselineprofile` macrobenchmark module (12,303 rules) ships in the release APK; it made no
  measurable cold-start difference on emulator-5554 (median 1368 ms vs 1370 ms without).
- `lint { disable += "ExpiredTargetSdkVersion" }`: the targetSdk 31 fatal lint error only applies to
  Play uploads, and a side-loaded head-unit launcher never goes through Play.
- Icons that sit on a chip are centred by one shared helper now (`IconChip` / `chipInsets`,
  IconChip.kt): the glyph gets the same inset on all four sides, so its centre is the chip's
  centre. Used for the three telltales in the car pane (40dp chip, 36dp glyph, inset 2) and the
  fan-icon slot in the blue climate pill; the pill centres the icon + level group as one row.
  Glyph geometry that was off inside its own box was re-centred too (door translated +0.0625/+0.10,
  seatbelt +0.05 in y, fan blades moved from 0.44 to 0.5 with a 0.06 y correction, parking ring
  0.46 to 0.44 so it no longer clips the chip edge). Measured on the emulator: door ink was
  (-3.0, -4.0) of its box, seatbelt (0.5, -2.0), fan group 4px left / 18px right inside the pill;
  after the fix every telltale is within 1px on both axes and the pill has 17px left / 14px right
  with 15px above and below. `IconChipTest` covers the inset maths for each pair in use. Evidence:
  `docs/home-pane.png`, `docs/vehicle-info-icons.png` (2x crop of the vehicle info cluster).

- The app list is horizontal pages now (Compose `HorizontalPager`, 4 x 4 = 16 tiles per page), not a
  vertical scroll, and its card follows the launcher's own palette for the active theme
  (`launcherPalette`, selected by the `launcher_night` resource qualifier — not MaterialTheme, not
  `Configuration.uiMode`): white in light, the launcher's navy background in dark, so the list can
  never drift from the rest of the launcher the way the old ivicar launcher did. The 14sp label ink
  is derived from that card (`inkOn`, Contrast.kt) and asserted >= 4.5:1 in both themes;
  `ContrastTest` fails if the card is the same constant in both. Evidence:
  `docs/app-list-light.png`, `docs/app-list-dark.png`, `docs/app-list-page-2.png`.

- Status bar is hidden at all times and re-hidden on resume, focus gain and configuration change
  (`isAppearanceLightStatusBars = false`, transient bars still swipeable). The window stays
  edge-to-edge, so when it does flash in its icons are white on the launcher's own navy: no
  `statusBarColor`, no system scrim (`isStatusBarContrastEnforced = false`). Navigation bar handling
  is unchanged. `docs/contrast/statusbar-hidden.png` / `statusbar-swiped.png`.
- Text contrast fixed against WCAG 2.1 AA: app labels on the light card `0x707070 -> 0x4A4A4A`
  (3.9:1 -> 7.0:1), telltale red on navy `0xC0282F -> 0xE04A4F` (2.7:1 -> 3.9:1), page-indicator dots
  `white -> navy/pill` on the light card (1.3:1 -> 12.3/7.3:1). Hardcoded glyph colours (snowflake,
  chevron, humidity, battery, plate) moved into the `Home` palette. `Contrast.kt` (WCAG luminance +
  ratio, pure) plus `ContrastTest`, which walks every fg/bg pair the home draws and fails below its
  threshold — e.g. `app label on paper card: 3.89:1 < 4.5:1` when the old ink is restored.

- Vehicle signals now come from real sources: speed from AutoCan's `car_speed_value` (GPS only as the
  fallback), gear from `key_can_gear` mapped exactly as the vendor's `Util.setGear` prints it (`—` for
  its "invaluable"), air path from `AIR.windMode`, and every bind/callback outcome logged under
  `Za002Car` so `adb logcat -s Za002Car` separates "AutoCan missing" from "installed but silent".
- Calendar card prints the âm lịch (Vietnamese lunar) day under every solar day, `1/tháng` on a lunar
  month start, computed locally (Hồ Ngọc Đức's algorithm, UTC+7) — `Lunar.kt` + `LunarTest` pinning
  Tết 2024–2026, both Trung thu, the 2025 tháng 6 nhuận and the day the build was cut.
- Weather card asks Open-Meteo for the unit's own position (`LocationManager.getCurrentLocation`,
  coarse permission asked once at start, Đà Nẵng only when nothing answers) and logs why a fetch
  failed instead of silently keeping the cache. The wind value's slot was 76dp wide and cut
  `14,3 km/h` to `14,3 km...`; it is 110dp now.
- A tapped tile now asks the grid pane to host the app (`android.app.ActivityView`, reflection): it
  stays inside the pane, and when the platform refuses, the pane prints the exact exception and a `✕`
  chip instead of launching full screen — `docs/app-pane.md`. On the emulator the refusal is
  `ClassNotFoundException: android.app.ActivityView` (the image ships no such class); the panes to its
  right are pixel-identical before and after the tap.
- Radio button resolves the app's own main activity instead of the first MAIN+LAUNCHER match (the
  skin/widget picker it used to land on), logged as `radio -> pkg/activity`.

- Centre pane is now a car screen: two lane lines converging toward the top, and the car drawn as a
  Compose Path/Canvas vector (nose up, roof + rear window + trunk + tail-light bar + bumper + two
  rear wheels), no bitmap and no company photo asset. Speed number + `Km/h` and the climate strip
  are unchanged; the gear dash and range row stay.
- Car model picker: VF3 and VF5 chips (same frame, different body proportions and colour), choice
  saved in `SharedPreferences("car")` and restored on start.
- Plate text (default `TMAS`) is editable: long-press it for a one-line editor, max 12 characters,
  newline rejected, empty falls back to `TMAS`; saved across reboot.
- 360 bubble: a round `360` button draggable over the whole panel (clamped to the 1600x720 bounds,
  corner persisted), tap opens `ivicar.cn.ivicaravm` (MAIN/LAUNCHER, then ACTION_VIEW; hides itself
  when the app is not installed), with a `360` chip to toggle it; all state persists.
- Battery percent now reads a real source (`Settings.System "car_battery_volume"`, then the vendor
  `android.carsource.IMcuManager.getBattery()`), `—%` when neither answers; km stays `—` since there
  is no odometer source and it is never faked from GPS.
- Added `CarLayoutTest` (plate cleaning, bubble clamping, two distinct models) and `CarLayout.kt`.
- Not done: a ghost car read from the 360 camera with estimated distance - the camera app exports no
  frame API and `/dev/video` needs root; documented in `docs/home-panes.txt`.

- Widget column: hide/show the Calendar ("Lịch") and Media ("Đài") cards from two chips in a thin
  strip along the bottom of the column, below the last card's content (they never cover card
  text). A filled dot + pill marks a shown card, a hollow dot + outline a hidden one. Hidden
  cards are not drawn and leave no gap (the remaining card fills the space); the clock card
  cannot be hidden. State persists in `SharedPreferences("widgets")` across reboot.
- App grid: every tile opens its real app with `ACTION_MAIN` + `CATEGORY_LAUNCHER` +
  `FLAG_ACTIVITY_NEW_TASK`. Tiles for apps that are not installed are dropped instead of
  launching a store page. The launcher never re-raises itself over the opened app, so Home / back
  returns to it normally.
- Added `WidgetLayoutTest` covering the column height rules (measured 179/179/360 kept, no hole
  when a card is hidden, clock never hidden).

## Earlier

- Car pane reads GPS speed and the AutoCan climate values.
- One tile per installed app; weather from Open-Meteo; pinned music tiles.
- Home rebuilt from the unit screenshot layout (five panes, measured geometry).
