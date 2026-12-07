# Vehicle signals on the home

Where each value in the car-status pane (pane `car-status`, x 560..1040) comes from, and what the
em dash means. Everything here is read-only: the app binds, listens, and never sends a control.

## Live

| Value | Source | Notes |
| --- | --- | --- |
| Speed | `LocationManager.requestLocationUpdates("gps", 1000L, 0.1f, ...)`, `Location.getSpeed()` | Same call the stock `BaseCarStatusCard` makes. m/s → km/h truncated to int, then the `preferred_speed_unit` mph factor `0.6213711`, then the `speed_correction_value` percentage - `CarSignals.kt: speedFrom`. Both keys are `Settings.System` ints, read on every fix. Needs `ACCESS_FINE_LOCATION`, asked for when the speed tile is tapped; until granted the tile shows the em dash. |
| AC on/off | AutoCan `IAirCallBack.CallBackEvent(AIR)` → `AIR.powerFlag` | Label `AC` left of the fan pill: green = on, grey = off or not answered yet. |
| Left / right set temperature | same callback → `AIR.leftTempNum` / `rightTempNum`, falling back to `leftTempValue` / `rightTempValue` when the string is empty | Printed as `L 22.5`, `R 22.5`. |
| Fan level | same callback → `AIR.wind_level` | The number inside the blue fan pill. |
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
| Gear | Only inside AutoCan's CAN decoder (`XZM_TMAS_Decoder`); no broadcast, no provider, no AIDL, and `android.car` does not exist on this unit. |
| Range (`— Km`) | Same: an MCU value with no published API, and km is the odometer with no source (see above). |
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
- `CarSignals` binds on start, registers the callback, and unbinds on destroy. If the service dies
  it unbinds and re-binds with a 1 s → 30 s backoff. No AutoCan installed → no bind, no retry,
  no logging.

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
