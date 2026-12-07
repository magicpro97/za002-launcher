# Changelog

## Unreleased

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
