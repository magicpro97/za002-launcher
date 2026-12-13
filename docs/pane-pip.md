# Running a tile's app in the unit's Picture-in-Picture window

The unit measured on 2026-12-13 (ProbeReceiver over the tailnet) has **no freeform** and **does have
PiP**:

```
2026-12-13T03:11:30.243Z tag=carprobe pane fallback fullscreen why=list freeform off
```

```
$ pm list features
feature:android.software.picture_in_picture        # present
                                                    # no android.software.freeform_window_management
$ getprop ro.build.characteristics
default
```

Freeform is a global switch the launcher can only flip with `WRITE_SECURE_SETTINGS`, which a
side-loaded app does not get (the write throws, the read-back stays 0). So the pane route is chosen
by capability, in `AppPane.paneMode`:

| freeform usable | app opted into PiP | route |
|---|---|---|
| yes | - | freeform window on the pane rect (`docs/pane-freeform.md`) |
| no | yes | pinned PiP window (`WINDOWING_MODE_PINNED`) |
| no | no | full screen, with the reason in the log |

"Opted in" is the manifest attribute, read as `ActivityInfo.flags & 0x00400000`
(`FLAG_SUPPORTS_PICTURE_IN_PICTURE`; the platform stubs hide the constant, the bit is measured below).

## The launch

`openPip` builds the pane's `ActivityOptions` (`setLaunchBounds(paneBounds(density))`) and asks the
window manager for the pinned mode through the @hide `setLaunchWindowingMode(2)` - the same
reflection the freeform path uses with mode 5. One log line per decision:

```
pane mode=pip why=ok rect=96,0,560,720
pane mode=freeform why=ok rect=96,0,560,720
pane mode=fullscreen why=freeform off no supportsPictureInPicture flags=0x310200 rect=96,0,560,720
```

`why` is either the route reason or the reflection verdict (`ok`, `none NoSuchMethodException`).

## Measured on emulator-5554 (API 33, 1600x720, density 160)

Freeform off and `WRITE_SECURE_SETTINGS` revoked, so the emulator takes the same branch as the unit:

```
pane mode=pip why=ok rect=96,0,560,720
probe pane com.android.chrome mode=pip why=ok bounds=96,0,560,720 start=ok

* Task{#39 A=10125:com.android.chrome  mode=pinned    visible=true}
* Task{#38 A=10186:com.magicpro97.za002launcher mode=fullscreen visible=true}
```

The pane app's task is pinned, the launcher's own task stays full screen and visible - screenshot
`docs/pane-pip.png`, raw dump `docs/pane-pip-dumpsys.txt`. Chrome's window sits at
`Rect(1203, 466 - 1584, 680)`, i.e. the system's default PiP slot in the bottom-right corner.

An app without the attribute is refused before the launch: `com.android.settings` reports
`flags=0x310200`, no bit `0x400000`, and stays full screen.

## What the launcher cannot do (and why)

- **The aspect ratio and the source rect hint are the pane app's own `PictureInPictureParams`.**
  `enterPictureInPictureMode(params)` only ever moves the *calling* activity: calling it in the
  launcher would shrink the launcher, not the store app. A launcher can ask the window manager for
  the pinned mode and nothing more, so the window lands at the system's default size and corner
  (bottom-right), not on the pane rect. Same reason it cannot set `setAutoEnterEnabled`.
- **The @hide setter can be withheld.** On this API 33 image a release (non-debuggable) build gets
  `NoSuchMethodException` until `settings put global hidden_api_policy 0` (or `1`) is set, and tries
  it anyway on a debug build. Both outcomes are in the log, measured:

  ```
  hidden_api_policy unset : pane mode=fullscreen why=pip none NoSuchMethodException rect=96,0,560,720
  hidden_api_policy 0     : pane mode=pip why=ok rect=96,0,560,720
  ```

  i.e. when the request is refused the launch is a plain full screen start and the line says so -
  the same degradation `docs/pane-freeform.md` records for freeform. The unit's own Android 10 build
  is unproven here; its `pane mode=` line is what answers it.
- **PiP is not persisted.** `restoreWindows` reopens the column app only when freeform is available,
  so on a PiP-only unit a restart leaves the home alone.

## Probing it

`tools/car-probe.sh com.android.chrome` (or the raw broadcast) writes the route the launcher takes:

```
adb shell am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver \
  --es cmd pane --es pkg com.android.chrome
```

`--es cls <activity>` aims it at one activity of the package instead of the launch activity; that is
how the emulator stands in for the unit's store app (`com.auto.hcamera` does not exist there).
