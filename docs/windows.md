# App in the right column (replaces clock, media, calendar)

The owner asked (e581): "mở app bên phải thì thay cho khu vực lịch, âm nhạc và thời tiết cũng được
mà". So one tile press now opens the app on the **whole widget column** instead of over the grid, and
the three widget cards step aside while it is up.

## How it behaves

- **Tap** a tile: `openTile` tries `ActivityView` in the grid pane first (`docs/pane-freeform.md`);
  when the platform refuses, it opens a freeform window on the widget column.
- The column is `Home.RAIL + Home.GRID + Home.CAR = 1040` … `+ Home.COL = 1504` dp wide, full 720
  height. `columnEdges(density)` / `columnBounds(density)` in `AppPane.kt` scale it to pixels, so the
  window lands exactly where the cards were and the car pane keeps its place.
- The widgets hide while the window has focus (`columnTaken` in `MainActivity`, set from
  `onWindowFocusChanged`) and come back when it closes. Nothing else in the layout moves: the column
  keeps its width as an empty box, so the right rail does not jump.
- **Long press is gone.** It used to open a second, narrower window; now that a tap takes the whole
  column the two did the same thing, so the extra path was deleted instead of kept in sync.
- No new menu, no dialog, no permission change.

Measured on emulator-5554 (1600x720, density 160), launcher as home activity:

| state | dumpsys frame | screenshot |
|---|---|---|
| YouTube Music open | `[1040,24][1504,720]` | `docs/column-app-emulator.png` |
| after BACK | window gone, three cards back | `docs/column-app-closed-emulator.png` |

`enable_freeform_support` went from 0 to 1 by itself when the tile was pressed (`freeformEnabled()`
writes it; the app needs WRITE_SECURE_SETTINGS for that write, see `docs/pane-freeform.md`).

The window is pulled in by the status bar height at the bottom (`statusBarPx`), because this ROM drops
a freeform window down by exactly that much - the rect above is the result, not a guess.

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
- The system draws the window's own caption strip; the status-bar offset above is the measured part.
- **Not verified on the car**: the ZA002 is offline. All numbers are emulator-5554 (API 36); the unit
  is Android 12 and its `setLaunchWindowingMode` presence is still unproven. The fallback path is what
  the unit gets if it lacks the method.
