# Running a tile's app in a freeform window over the grid pane

The owner's request: tap a tile and the app must really appear **inside the launcher's grid pane**,
not full screen, and without any system privilege. `docs/app-pane.md` covers the privileged route
(`ActivityView`); this is route 2, freeform, which works on a normal app.

## Order the build tries

`openTile(entry)` in `MainActivity.kt`:

1. **`AppPane` / `ActivityView`** - only when the platform lets this app create a virtual display
   (`paneRefusal()` is null). That is the better pane: the launcher owns the surface, can clip it and
   draw over it. On an ordinary app the class is missing or the display is refused, so this usually
   drops through.
2. **Freeform** - when the global setting `enable_freeform_support` is on: the app is started with
   `ActivityOptions.setLaunchBounds(paneBounds(density))`, so the system puts it in its own window
   exactly over the grid pane. This is the normal path today.
3. **Picture-in-Picture** - freeform off but the app opted into PiP: the same launch with the pinned
   windowing mode instead of freeform, on the same pane rect. `docs/pane-pip.md` has the route,
   the measured evidence and the limits (the window's size and corner are the system's).
4. **Full screen** - neither mode is usable (no freeform switch, no `PICTURE_IN_PICTURE` feature, or
   the app has no `android:supportsPictureInPicture`). One toast says `Bật freeform để app chạy trong
   pane` (once per launcher start, not per tap), then the old `launch()` behaviour, and the probe log
   carries `pane mode=fullscreen why=... rect=...`.

## Why no permission is involved

Freeform is a **global setting the owner flips over adb**, not an app permission:

```
settings put global enable_freeform_support 1
settings put global force_resizable_activities 1
```

`tools/car-freeform.sh` does both, verifies them with `settings get`, and test-launches Settings as a
freeform window so the car's adb/ssh session can prove the setting took. Run it on the unit, never
inside the app.

The app then only passes `ActivityOptions` to its own `startActivity`; nothing is granted to it and
nothing is declared in the manifest. The window itself is drawn and owned by the system
(`system_server`), which is why it needs no `INJECT_EVENTS` (`signature`, `pm grant` refuses it) and
no `sharedUserId`.

## The bounds, measured

`paneBounds(density)` = `Rect(Home.RAIL * d, 0, (Home.RAIL + Home.GRID) * d, Home.H * d)` - the same
numbers the Compose pane uses (`Modifier.at(0, 0, Home.GRID, Home.H).pane("app-pane")`), scaled to
physical pixels by the running display's density instead of assuming the panel's 160.

On emulator-5554 (API 36, 1600x720, density 160), tapping the Chrome tile:

```
* Task{6dcc2d6 #1869 type=standard A=10150:com.android.chrome ... mode=freeform ...}
  mBounds=Rect(96, 0 - 560, 720)
  mLastNonFullscreenBounds=Rect(96, 0 - 560, 720)
  mNonOccludedFreeformAreaRatio=96
```

`Rect(96, 0 - 560, 720)` is exactly rail 96 → rail+grid 560, full height. Raw dump:
`docs/pane-freeform-dumpsys.txt`. Screenshot: `docs/pane-freeform.png` - Chrome over the grid column,
left rail, car pane and widget column untouched.

Touch reaches the app and only the app. A single `input tap` on the window (the Chrome privacy
dialog's *Got it*, at 500,700) dismissed the dialog: 225,251 pixels changed inside x 96..560 and 897
outside - the launcher's own clock tick, nothing else. A swipe inside the window moves the page the
same way: 98,031 pixels inside, **0** outside. Both from the same run;
`docs/pane-freeform-touch.png` is the frame after the tap.

## Limits (they are the system's, not the launcher's)

- The window is drawn by the system: it carries its own **24 px caption/title bar**, so the task is
  `[96,0][560,720]` while the window's own bounds are `[96,24][560,744]`. The app's content therefore
  starts 24 px lower and its bottom 24 px fall below the panel.
- The launcher **cannot clip it, cover it or move it**: z-order belongs to the window manager. A
  change to the pane geometry means the app has to be opened again (bounds are a one-shot hint).
- The user can drag/resize the window like any other freeform window; the launcher does not fight it.
- `ActivityOptions.setLaunchWindowingMode(5)` is @hide. It exists on the framework builds this
  launcher targets (API 33/36 images with `setLaunchWindowingMode` present: measured on
  emulator-5554, BP22.250325.006), but **is gone on some newer images** (`NoSuchMethodException` on
  TE1A.240213.009 and BE2A.250530.026.F3) - there `setLaunchBounds` alone is ignored and the launch
  lands full screen. The code applies the mode when the method is there and logs the verdict and the
  rect on every pane launch as `pane mode=freeform why=ok|none ... rect=l,t,r,b`, then opens the app
  anyway.

## Two settings on the car

`enable_freeform_support=1` and `force_resizable_activities=1` - both read at launch, both set by
`tools/car-freeform.sh`, and both flipped by `MainActivity.freeformEnabled` when the launcher holds
`WRITE_SECURE_SETTINGS`. Without them the launcher falls back to full screen and says so once.

## Measuring it on the car from a shell

`am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver --es cmd pane --es pkg <package>` (or `--es cmd
can` for the vendor car screen) from the unit's own Termux writes `probe pane ... bounds=...
mode=... start=...` into the app log. A background shell cannot start another app's activity on
Android 10; this process is the home and holds `SYSTEM_ALERT_WINDOW`, so it can. The component has
to be named: a manifest receiver does not see an implicit broadcast since API 26.
