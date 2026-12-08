# Two app windows beside the launcher (3 apps on one screen)

The owner's item 15: the second app window must open **to the right**, so one screen holds the
launcher plus two apps. A 17th grid cell is not what was asked for; the grid stays exactly as it is
and the apps live in the space the car pane and widget column already use.

## How the owner opens a window

- **Tap** a tile: unchanged. `openTile` still tries `ActivityView`, then a freeform window over the
  grid pane, then full screen (`docs/pane-freeform.md`).
- **Long press** a tile: `openTileWindow` opens that app as a freeform window **right of the grid**,
  in the first empty slot. An app that already owns a slot keeps it (pressing it again just raises
  that window); with both slots taken by other apps, slot 0 is replaced. No window-close gesture
  exists on this ROM, so a rule has to choose.
- No new menu, no dialog, no manifest change, no permission.

## The slots

`Home.W = 1600`, `Home.SLOTS = 2`, `Home.SLOT = (1600 - 96 - 464) / 2 = 520`; `slotEdges(slot,
density)` in `AppPane.kt` scales those dp numbers to the running density:

| slot | dp / px at density 160 | window content bounds |
|------|------------------------|-----------------------|
| 0 | `Rect(560, 0 - 1080, 720)` | `[560,24][1080,744]` (dumpsys) |
| 1 | `Rect(1080, 0 - 1600, 720)` | `[1080,24][1600,720]` (uiautomator, clipped at the panel edge) |

Both windows are launched with the same `ActivityOptions.setLaunchBounds` + hidden
`setLaunchWindowingMode(5)` as the pane route; only the rect differs. The launcher keeps its own
96 px rail, 464 px grid, car pane and widget column at their measured sizes - nothing was shrunk.

## It only works while the launcher is the home activity

Measured on emulator-5554, and the reason is worth writing down: freeform tasks are placed **above**
the launcher task, but a *standard* fullscreen task that gets touched is raised above them. With the
default home still `NexusLauncher`, touching the launcher hid both windows
(`visible=false`, both tasks below `Task{...#1877 mode=fullscreen}` in the Z order). With the
launcher itself as home:

```
adb shell cmd package set-home-activity com.magicpro97.za002launcher/.MainActivity
```

the launcher task is `type=home` and stays at the bottom of the display, so a tap anywhere on it
leaves both windows visible and usable. The manifest already declares the HOME/DEFAULT filter, and
the car installs this launcher as home (`docs/install-checklist.md`), so on the unit this is the
normal state; on a dev emulator it is one adb line.

## Remembered across a reboot

`openTileWindow` writes the component into `SharedPreferences` file `windows`, keys `slot_0` /
`slot_1` (`ComponentName.flattenToString`). `restoreWindows()` runs from `onCreate` **only when
`savedInstanceState == null`** (boot or cold start - a rotation supplies a saved state and leaves the
windows alone), posted after the first layout, and reopens each remembered component at its slot
bounds. A package uninstalled since last run is dropped from the prefs instead of throwing a toast at
boot. Restore is skipped entirely when freeform is unavailable.

Measured: after force-stopping Chrome, Contacts and the launcher and pressing HOME, both windows came
back at `Rect(560,0-1080,720)` and `Rect(1080,0-1600,720)` with the launcher visible behind them, with
no long press - `docs/windows-slots-dumpsys.txt`, prefs file content:

```xml
<string name="slot_1">com.google.android.contacts/com.android.contacts.activities.PeopleActivity</string>
<string name="slot_0">com.android.chrome/com.google.android.apps.chrome.Main</string>
```

## No freeform on the image: full screen plus one toast

`freeformAvailable()` = the `enable_freeform_support` switch is on **and** this image still has the
@hide `ActivityOptions.setLaunchWindowingMode` (`NoSuchMethodException` on TE1A.240213.009 /
BE2A.250530.026.F3). When either is missing the long press falls back to the old `launch()` and says
one line: `Máy không bật freeform: mở toàn màn hình`. Measured with
`settings put global enable_freeform_support 0`: Chrome opened full screen, the toast is in
`docs/windows-freeform-off-toast.png`, and `logcat -s AndroidRuntime:E` stayed empty (no crash).

## Measured: three apps, and each region takes only its own touch

`docs/windows-three-apps.png` (emulator-5554, 1600x720, density 160): launcher grid 0-560, Chrome
560-1080, Contacts 1080-1600, no overlap, nothing clipped (24 px system caption strip at the top of
each window is the only loss, as in `docs/pane-freeform.md`).

Touch, one gesture per region, each measured as changed pixels (any channel delta > 8) per third of
the screen:

| gesture | x 0-560 | x 560-1080 | x 1080-1600 |
|---------|---------|------------|-------------|
| swipe the launcher pager, (500,300) → (140,300) | **60,212** | 0 | 0 |
| swipe inside Chrome, (800,520) → (800,300) | 0 | **228,577** | 0 |
| tap Contacts' FAB, (1548,620) | 0 | 0 | **78,608** |

Frames: `docs/windows-touch-{left,mid,right}-{before,after}.png`. No gesture leaked into a
neighbouring region, which is the property a pane that the launcher merely draws cannot give (the
system owns these windows, see `docs/pane-freeform.md`).

## Limits

- Bounds are a one-shot launch hint for a **new** task: an app that is already showing somewhere keeps
  the bounds it has, so re-pressing a tile only raises its existing window (measured: Chrome at
  `Rect(96,0-560,720)` stayed there when the tile was pressed again). The next cold start places it on
  its remembered slot.
- No close button from the launcher: a slot is replaced by the next long press, or cleared by
  uninstalling the app.
- The 24 px caption bar of each window is drawn by the system over the app's top edge. An app first
  opened by a plain *tap* keeps covering the grid pane (`docs/pane-freeform.md`), so press the grid
  again only while an app sits in a slot.
- **Not verified on the car**: the ZA002 is offline. All numbers above are emulator-5554 (API 36);
  the unit is Android 12 and its `setLaunchWindowingMode` presence is still unproven (same caveat as
  `docs/pane-freeform.md`). The fallback path is what the unit gets if it lacks the method.
