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
| Battery % | `Settings.System.getInt("car_battery_volume")` first, then the vendor `android.carsource.IMcuManager.getBattery()` when a service for action `android.carsource.IMcuManager` resolves | See "Battery" below. When neither answers, the pane prints `—%`. |

## Battery

Two sources, tried in this order, never a guess:

1. `Settings.System.getInt(contentResolver, "car_battery_volume", -1)` - no permission needed; the
   value is used only when it is 0..100. On the emulator the key does not exist, so the read returns
   the `-1` default and the pane keeps `—%` (`adb shell settings get system car_battery_volume` ->
   `null`).
2. `android.carsource.IMcuManager.getBattery()` (`app/src/main/aidl/android/carsource/IMcuManager.aidl`)
   bound by action `android.carsource.IMcuManager`. The app binds best-effort only when
   `resolveService` finds something (`CarSignals.bindMcu`); on the emulator `cmd package
   query-services -a android.carsource.IMcuManager` reports `No services found`, so no bind is made.
   On the real unit the service is system-owned: a call from this app throws `SecurityException`
   because it does not hold uid system (the manifest's `sharedUserId` is left unchanged by design),
   which the code catches and turns into a dash.

## Km / odometer

There is no odometer source on this unit - no broadcast, provider or AIDL exposes total km, so the
pane prints `— Km` and never fakes it from GPS. On the emulator `settings get system
car_total_mileage` is `null`. Add a source here if one is ever found.

## Em dash, and why

| Value | Reason |
| --- | --- |
| Range (`— Km`) | An MCU value with no published API, and km is the odometer with no source (see above). |
| Battery (`—%`) only when both sources decline | `car_battery_volume` absent / outside 0..100 and no `android.carsource.IMcuManager` service (or its call is refused); otherwise the real percent is shown. |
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
- The AIR push is gated by the vendor's own state: `XZM_VF3_Decoder` calls `mAirView.Refresh()` only
  when `CanApp.air_show` is true, and `air_show` is set only while the vendor's `CanActivity` is on
  screen. On a cold boot the callback therefore never fires even with the AC running, until the owner
  opens the AutoCan app once (or its air popup is shown).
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
  `KEY_VALUE_LEFTTEMP`, ... - a real broadcast, but its callers are `CanAirWindowDisp`,
  `CanAirWindow` and the JEEP decoder, i.e. the same window path, so it adds no channel.
- `AutoSetting.apk` and `AutoFloatWindow.apk` were decompiled whole: neither binds `CanService`
  (no `com.hcn.autocan.action`, no `IAirCtrlServices`/`ICustomDataServices`), and neither contains
  an air field name. AutoSetting only declares its own `UtilsFileProvider`, AutoFloatWindow is the
  gesture/float-window app (`GestureService`, `GestureProvider`).
- `XZM_VF3_Decoder` and its TMAS sibling push the AIR parcel from two lines each, both behind
  `CanApp.air_show`. That boolean is false at `CanApp`'s static init and is written only inside
  `CanActivity.onResume`/`onPause` (true while `mCurrentFragment` is set) - so nothing pushes a frame
  until the vendor car screen has been opened once. Even then the push happens only when the
  climate byte actually changes *and* the AC is on (`wind_level > 0 || powerFlag == 1`):
  `XZM_VF3_Decoder` compares it with `old_air_data` before `CanAirWindowDisp.Refresh()`, so the
  launcher sees one frame per change, not a stream. The last frame is cached in
  `car_climate_last`, which is why a restart still shows the state the car last reported. The car pane's AC block is a tap target that
  opens it (`air refresh ...` in the log).

Consequence for this launcher: speed (GPS), battery (`car_battery_volume` / `IMcuManager`) and the
AIR frame while the vendor car screen is open are the only live channels on VF3. Gear is not in the
AIR parcel at all, and doors, lights and TPMS have no public source in this build, so they print the
em dash. A live gear needs a vendor build that writes `key_can_gear`, or system uid.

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
