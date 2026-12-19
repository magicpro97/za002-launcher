# App in the right column (replaces clock, media, calendar)

The owner asked (e581): "mở app bên phải thì thay cho khu vực lịch, âm nhạc và thời tiết cũng được
mà". So one tile press now opens the app on the **whole widget column** instead of over the grid, and
the three widget cards step aside while it is up.

## How it behaves

- **Tap** a tile: `openTile` tries `ActivityView` in the grid pane first (`docs/pane-freeform.md`);
  when the platform refuses, it opens a freeform window on the widget column.
- The column is `Home.RAIL + Home.GRID + Home.CAR = 1040` … `+ Home.COL = 1504` dp wide, and
  `Home.COLUMN_H = CARD_A + CARD_B + CARD_C = 656` dp tall - the three cards as drawn, sitting under the
  64 dp status strip (`Home.STATUS`) and running to the 720 dp panel edge. `columnEdges(density)` /
  `columnBounds(density)` in `AppPane.kt` scale that to pixels (`y = Home.STATUS .. Home.STATUS +
  Home.COLUMN_H`, i.e. `64..720` in dp), so the window covers the cards' own rectangle and the car pane
  keeps its place.
- The system hangs a caption strip above a freeform window (24 px on the unit's density, drawn by
  SystemUI, not by the app) and the app's content starts under it. The `launchInColumn`/`captionPx` path
  that gave the system `column.bottom - captionPx()` is gone; its measurements below are for the old
  718 dp column (caption + content spanning `0..718`).
- The widgets hide while the window has focus (`columnTaken` in `MainActivity`, set from
  `onWindowFocusChanged`) and come back when it closes. Nothing else in the layout moves: the column
  keeps its width as an empty box, so the right rail does not jump.
- **Long press is gone.** It used to open a second, narrower window; now that a tap takes the whole
  column the two did the same thing, so the extra path was deleted instead of kept in sync.
- No new menu, no dialog, no permission change.

Measured on emulator-5554 (1600x720, density 160), launcher as home activity:

| state | dumpsys frame | screenshot |
|---|---|---|
| cards, no app | cards fill rows 0..717, column ends at 718 | `docs/column-cards-emulator.png` |
| YouTube Music open | `[1040,24][1504,718]`, caption 0..23, content 24..717 | `docs/column-app-emulator.png` |
| after BACK | window gone, three cards back | `docs/column-app-closed-emulator.png` |

A pixel scan of the two screenshots (column x=1045..1500) puts the card content at rows `0..717` and
the app's caption + content at rows `0..717` as well, with rows `718..719` launcher in both - same top,
same bottom, no overhang.

`enable_freeform_support` went from 0 to 1 by itself when the tile was pressed (`freeformEnabled()`
writes it; the app needs WRITE_SECURE_SETTINGS for that write, see `docs/pane-freeform.md`).

The bottom edge is pulled in by the caption height (`captionPx`), because this ROM places a freeform
window's content one caption below the top it is handed - the rect above is the result, not a guess.

## It only works while the launcher is the home activity

Freeform tasks sit **above** the launcher task, but a standard fullscreen task that gets touched is
raised above them. With the launcher itself as home the launcher task is `type=home` and stays at the
bottom, so the window survives a tap on the grid:

```
adb shell cmd package set-home-activity com.magicpro97.za002launcher/.MainActivity
```

The manifest already declares the HOME/DEFAULT filter and the car installs this launcher as home
(`docs/install-checklist.md`), so on the unit this is the normal state.

## Remembered across a reboot

`launchInColumn` writes the component into the `windows` prefs file under `pane_app`
(`ComponentName.flattenToString`). `restoreWindows()` runs from `onCreate` **only when
`savedInstanceState == null`** (boot or cold start - a rotation leaves the window alone), posted after
the first layout, and reopens it on the column bounds. A package uninstalled since last run is dropped
from the prefs instead of throwing a toast at boot, and restore is skipped when freeform is missing.

## No freeform on the image: full screen plus one toast

`freeformAvailable()` = the `enable_freeform_support` switch is on **and** this image still has the
@hide `ActivityOptions.setLaunchWindowingMode` (`NoSuchMethodException` on TE1A.240213.009 /
BE2A.250530.026.F3). When either is missing the tap falls back to `launch()` and says one line:
`Bật freeform để app chạy trong pane`. Measured with `settings put global enable_freeform_support 0`
before: the switch reads 1 after the tap and the window is placed correctly, so the fallback only
applies to images without the method.

## Limits

- Bounds are a one-shot launch hint for a **new** task: an app already showing somewhere keeps the
  bounds it has, so pressing its tile again only raises the existing window.
- No close button from the launcher: BACK or the app's own exit closes it, and the next tile press
  replaces it.
- The system draws the window's own caption strip (24 px); it is counted in the column height, so the
  block as a whole still ends where the cards end, but the strip is SystemUI's grey, not launcher navy.
- **Not verified on the car**: the ZA002 is offline. All numbers are emulator-5554 (API 36); the unit
  is Android 12 and its `setLaunchWindowingMode` presence is still unproven. The fallback path is what
  the unit gets if it lacks the method.
- With the app open the window is `[1040,24][1504,718]`: the caption strip sits above it (rows 0..23)
  and the app's bottom is row 717, level with the last card content. The system bars come back for a
  focused foreign window - `policy_control=immersive.full=*` is a measured no-op on API 36, so the
  panel only looks edge-to-edge while the launcher itself has focus.
