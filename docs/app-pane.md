# Running another app inside a launcher pane

The owner's request: a tapped tile should run its app **inside** the launcher pane, not full screen,
the way the stock unit's own launcher does. This is what the build does and what the platform allows.

## What the build does

`AppPane.kt`. A tile tap sets `hostedTile`; the grid pane then draws `AppPane(component, ...)` over
itself, inside the same pane bounds (`Modifier.at(0, 0, Home.GRID, 720)`, semantics tag
`app-pane`). Nothing outside the grid pane moves: the car pane, the widget column and both rails are
pixel-identical before and after a tap (verified by diffing `docs/fix-app-pane-before.png` against
`docs/fix-app-pane-refused.png` to the right of x = 559 — no differing pixel).

The host is the platform's own embedded-activity container, `android.app.ActivityView` — @SystemApi
since API 29, not in the public SDK, so it is reached by reflection (`Class.forName`, the
`setCallback` / `startActivity` / `release` methods). Everything is guarded: the virtual-display call
the view makes internally is tried first, so a platform that refuses the app returns that exception
as a value instead of crashing inside the framework's surface callback.

## What happens on the emulator

```
W Za002Car: app pane unavailable: java.lang.ClassNotFoundException: Didn't find class "android.app.ActivityView"
    at com.magicpro97.za002launcher.AppPaneKt.startAppHost(AppPane.kt:86)
```

The emulator image (`sdk_gphone64_x86_64`, API 36) does not ship the class at all — the same reason
its `framework.jar` lists no `ActivityView` entry. The pane prints the refusal verbatim, with a `✕`
chip back to the grid; see `docs/fix-app-pane-refused.png`. The app never falls back to a full-screen
launch, by instruction.

Not a permission failure: on that emulator the probe's `DisplayManager.createVirtualDisplay(...)`
call succeeded for a third-party uid, so `blockedReason()` returned null and the code went on to the
class lookup. The exception above is therefore about the class, not about privileges.

## What the platform requires (API 29..31)

From AOSP `core/java/android/app/ActivityView.java`:

- `@hide`, `@SystemApi` -- not in `android.jar` for SDK 30..36, nor in the emulator's
  `framework.jar` stub list.
- "Creation of this view is only allowed to callers who have INJECT_EVENTS permission"
  (`signature|privileged`), and the virtual display behind it is created without a `MediaProjection`
  token, i.e. `CAPTURE_VIDEO_OUTPUT`.
- The hosted activity must be resizable (`android:resizeableActivity="true"`); a foreign activity
  also needs its own opt-in to be embedded.
- `startActivity` before the display is ready throws
  `IllegalStateException("Trying to start activity before ActivityView is ready.")` -- the build
  waits for the `StateCallback.onActivityViewReady` before handing the intent over.
- `MediaProjection` + `Presentation` is the other route, but it needs a user consent dialog per
  session; a launcher cannot ask for that on every tile tap.

## What would unlock it on the unit

Either of:

1. Install this launcher as a system/priv-app signed with the platform key (then `INJECT_EVENTS` and
   `CAPTURE_VIDEO_OUTPUT` can be granted, and `ActivityView` is present on the unit — the stock
   launcher's own dex carries `showWithActivityView` / `showWithActivityWindow`); or
2. Keep it a normal app and accept the grid + full-screen launches.

The build deliberately does **not** set `sharedUserId="android.uid.system"` (see
`docs/vehicle-signals.md`), so it takes route 2's constraints today. Note the unit's own
`ActivityView` presence and `createVirtualDisplay` permission are unverified: the unit was not
reachable over adb while this was written, and the emulator can only prove the class-missing path.

## What actually happens now: freeform

A tile tap no longer stops at the grid: when `ActivityView` is refused the launcher opens the app as
a freeform window placed on the pane's own rect, and only falls back when freeform is off. Order,
bounds, the two global settings and the measured evidence are in `docs/pane-freeform.md`; a unit
without freeform that has PiP opens the app in a pinned PiP window instead (`docs/pane-pip.md`). A
**long press** instead opens the app in one of the two windows right of the grid (launcher + 2 apps
on one screen), remembered across a cold start: `docs/windows.md`.

## Going Home after expanding

**Phóng to** from the launcher rail or pane header opens the app fullscreen. Tap **Về Home** near
the top center to return to the default Home without reopening the pane. This does not send Back
to YouTube or change Android's system-bar or gesture settings. A fullscreen launch failure reported
by Android leaves the existing pane open.

In **Android Settings → Apps → Special app access**, allow **Display over other apps** and **Usage
access** for the launcher. The launcher reads foreground transitions only during the expand session,
does not store or send usage data, and hides the button if it cannot confirm the app is still active.
Without these permissions, use the physical Home key. The button goes away on Home, changing apps,
screen-off, or reverse/360; taps outside the button still go to the fullscreen app.

