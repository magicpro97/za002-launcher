# Changelog

## Unreleased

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
