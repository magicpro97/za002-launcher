# Changelog

## Unreleased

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
