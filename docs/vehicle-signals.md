# Vehicle signals on the home

Where each value in the car-status pane (pane `car-status`, x 560..1040) comes from, and what the
em dash means. Everything here is read-only: the app binds, listens, and never sends a control.

## Live

| Value | Source | Notes |
| --- | --- | --- |
| Speed | `Settings.System.getInt("car_speed_value")` first, GPS second | AutoCan's *Chery* decoders write the CAN speed into `car_speed_value` with `Settings$System.putInt`. The VF3 decoder on this unit writes none of these keys (see "VF3 audit"), so on the car the value stays `0` and speed comes from GPS. A plain read needs no permission; polled every second (`CarSignals.readMirrors`) because the key has no change notification. GPS is the fallback only while that key is absent or negative: `LocationManager.requestLocationUpdates("gps", 1000L, 0.1f, ...)` + `Location.getSpeed()`, m/s → km/h truncated, then `preferred_speed_unit` mph factor `0.6213711`, then `speed_correction_value` percent (`CarSignals.kt: speedFrom`). Needs `ACCESS_FINE_LOCATION`, asked for on a speed-tile tap. |
| Gear | `Settings.System.getInt("key_can_gear")` | Written by AutoCan's `Util.setGear` on models whose decoder calls it; the VF3 decoder does not, so the key stays `-1` on this car. Codes as its `gearDisp` prints them: `-1` invaluable (dash), `0` N, `100` D, `101` P, `102` R, `103` S, `104` L, `1..10` the manual gear number. `CarSignals.kt: gearText`, pinned by `GearTextTest`. |
| Air path | same callback → `AIR.windMode` | Printed as `Gió <code>` right of `Km/h`. The vendor's `XZM_TMAS_Decoder.dealWindMode` is the identity on the CAN value 0..7, so this is the raw code, not a face/feet enum. |
| AC on/off | AutoCan `IAirCallBack.CallBackEvent(AIR)` → `AIR.powerFlag` | Label `AC` left of the fan pill: green = on, grey = off or not answered yet. |
| Left / right set temperature | same callback → `AIR.leftTempNum` / `rightTempNum`, falling back to `leftTempValue` / `rightTempValue` when the string is empty | Printed as `L 22.5`, `R 22.5`. |
| Fan level | same callback → `AIR.wind_level` | The number inside the blue fan pill. |
| Weather card location | `LocationManager.getCurrentLocation(network, gps)` then `getLastKnownLocation`, `ACCESS_COARSE_LOCATION` | Coordinates go to Open-Meteo; the city label still comes from the timezone (`zoneCity`). No permission, no fix, or no provider → Đà Nẵng's own coordinates, and the reason is logged as `Za002Weather`. |
| Battery % | `Settings.System.getInt("car_battery_volume")` first, otherwise unavailable (no verified traction-percent MCU contract) | See "Battery" below. When neither answers, the pane prints `—%`. |

## Battery

The USB frame is preferred when live; otherwise `Settings.System.getInt(contentResolver,
"car_battery_volume", -1)` is used only for values 0..100. No verified traction-percent
MCU getter exists in the documented ROM evidence. In the observed ZA002 interface,
the method called getBattery is accessory voltage, with an incompatible transaction layout.
Service presence, descriptor match and numeric range cannot prove traction-percent semantics.
Therefore no speculative MCU bind or call is made; absent Settings yields unknown.
A future ROM-independent documented read-only contract requires independent evidence first.

## Km / odometer

There is no odometer source on this unit - no broadcast, provider or AIDL exposes total km, so the
pane prints `— Km` and never fakes it from GPS. On the emulator `settings get system
car_total_mileage` is `null`. Add a source here if one is ever found.

## Em dash, and why

| Value | Reason |
| --- | --- |
| Range (`— Km`) | An MCU value with no published API, and km is the odometer with no source (see above). |
| Battery (`—%`) when live USB and Settings decline | `car_battery_volume` absent / outside 0..100 and no live USB percent; unverified MCU unavailable. |
| Door, trunk, TPMS, outdoor temperature, lights other than the headlight | Same. `android.carstatus` carries the headlight bit only, which this pane does not draw. |
| The three red telltales (park brake, door, seatbelt) | Art copied from the owner's screenshot, not live values - the bits they would draw are in the list above. |
| Climate on the emulator | AutoCan is not installed there, so `CarSignals` resolves no service and stays silent; the pane keeps the dashes. That is the expected emulator state, not a failure. |

## AutoCan binding

- Package `com.hcn.autocan`, service `com.hcn.autocan.service.CanService`, intent-filter action
  `com.hcn.autocan.CanService`, `exported=true` with no `android:permission`, so binding needs no
  permission of our own.
- Declarations live in `app/src/main/aidl/`, copied from the APK:
  - `com/hcn/autocan/aidl/IAirCtrlServices.aidl` - `airCtrl(int,int)` (transaction 1),
    `registerCallBack` (2), `unRegisterCallBack` (3).
  - `com/hcn/autocan/aidl/IAirCallBack.aidl` - `CallBackEvent(in AIR)` (transaction 1, repliable).
  - `com/hcn/autocan/hiworld/gm/air/AIR.aidl` - the parcelable.
- `CarSignals` binds on start with the service's explicit `ComponentName` **and** the action (the
  action selects which binder `onBind` returns), registers the callback, and unbinds on destroy. If
  the service dies it unbinds and re-binds with a 1 s → 30 s backoff.
- Every outcome is one logcat line under `Za002Car`: `no AutoCan CanService on this build`,
  `AutoCan bound, air callback registered`, `air ClimateState(...)` once per real change, plus
  `bindService refused` / `registerCallBack failed` with the exception. On the unit
  `adb logcat -s Za002Car` is therefore enough to tell "not installed" from "installed but silent".
- **Liveness caveat:** AutoCan only pushes `CallBackEvent(AIR)` from its own air popup
  (`CanAirWindowDisp.Update()`) and its CAN settings screen (`CansetActivity`). Nothing in its AIDL
  is a getter, so a cold home sees the last pushed frame and nothing newer until AutoCan's own air
  window refreshes. The values shown are therefore real, but they can be stale: they are the last
  frame the vendor itself emitted.

## Vendor callback ownership and overload (SOURCE audit, 2026-12-31)

- The production reverse and parking receiver has no coroutine mailbox: apply the delivered
  event directly. Reverse transitions never enter a drop-oldest queue. No change to reverse
  authority, OEM camera priority, vehicle controls or permissions.
- Normal climate ServiceConnection notifications use the platform main callback only to
  invalidate the old token, clear state and offer the latest typed lifecycle event to a one-slot
  mailbox. Descriptor check, registration and cleanup are on a single process-wide optional
  IPC worker isolated from the essential mirror handler. Never queue/drop opaque Android
  executor runnables; no main vendor Binder call. One current plus latest
  desired source and one reconciliation task; a blocked vendor call cannot create replacement
  workers on HOME recreation. Reconnect remains one delayed callback with 1–30 s backoff;
  retired binding tokens are rejected at actual state commit. Climate persistence is a latest
  snapshot mailbox on the same serial optional owner; previously admitted historical cache
  writes cannot overwrite later writes, queued frames are discarded on revocation. State commit
  locks contain no Binder or disk operations. A stopped mirror cannot publish an in-flight
  read, and only the current owner can publish/clear the process-wide reverse fallback.
  `data/VehicleMirror.kt` owns Settings sampling, the one mirror poll and its published
  flows; CarSignals keeps lifecycle ownership and USB/climate coordination. The same lifecycle
  lock, claim/release/clear order, USB cadence and fallback rules are preserved.
  Binder may still block optional climate; stationary slow-ROM workload and soak remain required.
- Runtime and optional scan observations are direct callbacks, not buffered flows. Diagnostic
  last payloads and counters are bounded by fixed channel set; raw log admission is separate.
  No mailbox stores an unlimited backlog of frames or intents. AirScan has one lazily allocated process-owned
  diagnostics worker, no background polling once stopped, and at most one reconciliation task
  plus one current and latest desired session. Admission and observation commits are fenced by
  per-session identity; caller stop cannot be undone by a blocked worker. Duplicate vendor
  AIDL binding is retired from AirScan; it reports aidl=unavailable rather than a false count.
  CarProbe debug vendor-data binding, arbitrary service discovery and raw serial access are
  retired; it observes the existing runtime climate stream and Settings only and explicitly logs
  unavailable for retired probes. No diagnostic callback can inject climate values.
  A wedged remote IPC is not cancellable by claiming a timeout stopped it; the runtime shared
  climate owner does not launch replacement workers.
- Supported: described climate callback, Settings, accessibility/cache fallback. Missing service,
  unknown/mismatched descriptor or denied call: no guessed reading. Vendor reflection is
  metadata only: no method invocation based on name/signature/return type, and no guessed
  control. The observed TMAS climate interface above has no getter; a future documented
  vendor getter requires independent read-only evidence and test before enabling.
- Acceptance: regression tests check ordinary 1000-event and 4096-event direct bursts and overload/coalescing,
  retired callback rejection across reconnect, unverified MCU non-binding, blocked registration/mirror lifetime and commit fences.
  Unit/Build must run in CI; parked comparison, OEM reverse handoff and 10-hour PSS/FD/
  thread/CPU soak remain physical evidence, not source conclusions.

## VF3 audit (on-car, 2026-12-12)

Decompiled the unit's own `AutoCan.apk` (46 MB, `com.hcn.autocan`) and compared it with two days of
on-car probe logs. The result is a property of **this vendor build**, not of our bind:

- `XZM_VF3_Decoder` (`com/hcn/autocan/XZM/VF3/`) contains **zero** `Settings` calls. It parses CAN
  frames into `mCanBaseData` and draws the vendor's own car-info page; it never writes
  `car_speed_value`, `key_can_gear`, the battery percent or any door/light key. So those mirrors stay
  at the values `CanService.onCreate` seeds (`0`, `-1`) for the life of the boot.
- `CanService.updateDataMsgByte` / `updateDataMsgString` (the only methods that invoke the
  `ICustomDataServices` callbacks) have **no caller anywhere in the APK**. Registering the data
  callback succeeds and then never receives a frame: the log shows `can frames=0` for 48 h.
- The AIR push has one producer and it is unreachable on VF3. `CanService.updateAirMsg` (the method
  that fans an `AIR` parcel out to every bound `IAirCallBack`) has exactly two callers in the whole
  APK: `CanAirWindowDisp.Update()` (`CanAirWindowDisp.java:795`) and `CansetActivity.clearStatus()`
  (`CansetActivity.java:864`, which pushes `new AIR()` - the one empty frame the launcher receives,
  logged as `air_pushes=1`). `CanAirWindowDisp.Update()` is only reached from
  `XZM_VF3_Decoder.readAirInfo` (`XZM_VF3_Decoder.java:311-326`), and **`readAirInfo` has no caller**:
  `ParseData` handles frame type 3 (`readVelInfo` → door/radar/angle/car-info, which reads the
  climate byte only for the car-info list) and type 113 (`readVersionInfo`), nothing else
  (`XZM_VF3_Decoder.java:114-129`). So the `CanApp.air_show` gate inside `readAirInfo`
  (`:317`) is dead code too.
- The raw UART (`/dev/ttyS2`) is SELinux-labelled for the `system` uid: our process's read-only open
  fails with `EACCES (Permission denied)`, logged verbatim as `can serial path=/dev/ttyS2 read=…`.
  The stock `HLauncher`'s car card therefore takes speed from GPS and battery from
  `android.carsource.McuManager`, not from CAN, which is consistent with the above.

## What the unit itself rules out (2026-12-12, read-only, on the car)

- `Settings` is not a channel. The probe dumps every `Settings.System` row on the unit; the only
  vehicle-looking rows are `car_speed_value=0`, `key_can_gear=-1`, `key_can_average_speed=0`,
  `key_can_speed_unit=0`, `car_serial_baud=19200` and the `can_ignore_*` toggles - the keys the
  decoder declares and never writes. There is no climate key at all.
- The vendor's system-uid binders in `ivicar` (`mcu_service`, `carstatus`, `sourceinfo`, added by
  `android/carserver/carservices`) were read from their AIDL: `getBattery()F`, key injection,
  ACC/headlight/parking/reversing, media state. None carries a climate value, so binding them buys
  battery and lights, never AC.
- The second AutoCan channel is dead: `CanService$MyBinderData` answers the
  `com.hcn.autocan.action.DATA_CTRL_SERVICE` bind and fans `updateDataMsgByte/String` out to
  `ICustomDataCallBack` clients, but those two public methods have no caller in the APK, so nothing
  ever reaches a registered client.
- `Util.sendAirInfo` builds an `ACTION_AIR_INFO` broadcast with `KEY_VALUE_WIND_LEVEL`,
  `KEY_VALUE_LEFT_TEMP`, ... - a real broadcast, but its only caller is `CanAirWindowDisp.Update()`
  (`CanAirWindowDisp.java:796-797`, right after the `updateAirMsg` line), gated by
  `Util.isPort()`, so it adds no channel. SystemUI registers a receiver for it
  (`StatusBar.java:1145`) but its `onReceive` (`StatusBar.java:873-927`) has no branch for that
  action, so even a sent broadcast would change nothing.
- `AutoSetting.apk` and `AutoFloatWindow.apk` were decompiled whole: neither binds `CanService`
  (no `com.hcn.autocan.action`, no `IAirCtrlServices`/`ICustomDataServices`), and neither contains
  an air field name. AutoSetting only declares its own `UtilsFileProvider`, AutoFloatWindow is the
  gesture/float-window app (`GestureService`, `GestureProvider`).
- `CanActivity` does not open that gate on this unit: `onResume` sets
  `CanApp.air_show = Util.isPort()` (`CanActivity.java:410-414`), i.e. **false** on a 1600x720
  landscape unit, and `onPause` sets it **true** (`:433`). Opening the vendor car screen therefore
  cannot turn the push on here, and the device log agrees: `air_pushes=1` stayed at 1 after
  `probe can start CanActivity ok` (`za002-logs/2026-12-13/logs/app-20261213.log`, 03:12:45). The
  last frame the launcher ever receives is cached in `car_climate_last`, and the car pane's AC block
  is a tap target that opens the vendor screen (`air refresh ...` in the log).

Consequence for this launcher: speed (GPS), battery (`car_battery_volume` / `IMcuManager`) are live,
and the AIR frame is not - on VF3 nothing produces one. Gear is not in the
AIR parcel at all, and doors, lights and TPMS have no public source in this build, so they print the
em dash. A live gear needs a vendor build that writes `key_can_gear`, or system uid.

## Where the number on the vendor's own screen comes from

The question was: with zero AIR frames, where does the SystemUI nav bar (or whatever draws the
climate on the unit's own home screen) get its numbers? Traced through `SystemUI.apk` and
`AutoCan.apk`, read whole:

1. **SystemUI has exactly one climate input.** `StatusBar` registers an `IAirCallBack`
   (`StatusBar.java:1186-1197`) that posts message 1005, and the handler calls
   `getNavigationBar().updateAir(air)` (`StatusBar.java:2209-2218`); the callback is registered once,
   20 s after `start()` (`:1198`, `:2216-2218`). There is no `Settings` read, no provider, no file
   and no other broadcast that reaches the bar.
2. **Both draw paths are gated off on this build.** `NavigationBarView.updateAir` (`:1741`) takes the
   landscape branch only when `persist.sys.skin == xt685` (`:1742`) and otherwise draws only inside
   `isPortraitWindowMode` (`:1746`); `showAirData` (`:1726`) is portrait-only as well. The unit runs
   the `sa205` skin in landscape, so the bar would not draw a climate row even with data.
3. **Zero frames means zero updates.** Nothing in SystemUI polls, so the bar shows the layout's own
   defaults and never changes - it cannot be the changing number the owner saw.
4. That leaves AutoCan's own surfaces, which are in-process and never exported: its air popup
   (`CanAirWindowDisp`, a `CanFloatWindowAll` overlay over the launcher) and its car screen
   (`CanActivity` → `AirSetFragment`), both reading the `air_obj` the decoder holds. Those are the
   only code paths in the build that can repaint a climate value, and the launcher cannot read them:
   no provider, no getter on the binder (`IAirCtrlServices` is `airCtrl`/`registerCallBack` only),
   no settings key (the probe dumps every `Settings.System` row - no climate key exists).

So: no app-visible source exists for a normal app on this firmware. Rather than assert that from
code alone, the launcher now measures it on the car - see below.

## `air-scan`: the measurement that settles it

`ProbeReceiver` answers the existing scan command, which observes known broadcast channels and
Settings mirrors. The duplicate debug AIDL bind is retired; normal runtime climate is the only
registered climate callback, and the scan labels AIDL unavailable rather than guessing.

```sh
am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver --es cmd air-scan
# ... owner changes the AC on the car's own panel while it runs ...
am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver --es cmd air-scan-stop
```

One `tag=carprobe` line a minute, fifteen rounds then it stops by itself:

```
air-scan round=3/15 aidl=unavailable airinfo=0 airctrl=0 outdoortemp=0 outdoortempshow=0 mcu=0 other=0 \
  settings[air_navigationbar_data=1,air_temp_reverse_flag=0,outdoor_temp_show=unset] last[]
```

`aidl=unavailable` means the scan deliberately does not acquire a second callback; `airinfo` is `ACTION_AIR_INFO` decoded from its
`KEY_VALUE_*` extras, `airctrl` is `action.hcn.air.control`, `outdoortemp`/`outdoortempshow` are the
outdoor-temperature pair, and `mcu` is the `android.mcu.device.action.*` family (`McuConstant.GID_AIRCON`
exists in `carservices.jar:5`, but `McuService` only ever fans `onByteEvent` out of the MCU-IAP path,
`McuService.java:1830-1853`, so it is counted to prove that, not because it can carry climate).
A zero counter is only a scoped observation during the active scan, not proof of unsupported
hardware. A moving counter provides evidence for review, not authorization to invoke vendor code.

## AIR parcel layout

`com/hcn/autocan/hiworld/gm/air/Air.kt` (`AirWire`) is the wire format, slot for slot from
`AIR.smali` in the APK:

- 103 slots, in the order of `AIR.writeToParcel`: `TAG` (string), `powerFlag`, `wind_level`, ...,
  `chairBackHeatRight`. The Kotlin comments name each slot so the list can be diffed against the
  smali directly.
- The vendor's `readFromParcel` reads 105 slots: it also expects `airDualZoneFlag` and
  `rightWindSpeed`, which its writer never writes. The wire is defined by the writer, so this app
  reads 103. The two extra vendor reads can only ever consume the next message's bytes, and nothing
  in this app depends on them.
- The AIDL parameter is marshalled as `writeTypedObject`: an int "present" flag, then the 103 slots.
  AGP generates that helper as `Int != 0 ? CREATOR.createFromParcel(...) : null`, so it still works
  on Android 12 (API 31, the unit) and not only on API 33+.
- `app/src/test/java/com/hcn/autocan/hiworld/gm/air/AirWireTest.kt` round-trips `powerFlag`,
  `wind_level` and both temperature strings through `AirWire` on a byte buffer, asserts 103 slots,
  and asserts the reader consumed the writer's bytes exactly - reorder or drop a slot and it fails.

Not used this round: `airCtrl` (no control buttons, no writes to the car).
