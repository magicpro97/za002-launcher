#!/usr/bin/env bash
# Enables the launcher's pane fallback on the unit, over adb (or ssh -> adb).
#
# The launcher opens a tapped app as a freeform window placed on the app grid's rect when the
# platform refuses its embedded ActivityView. Two global settings decide whether that is possible
# at all; both need to be on, and the unit has to be rebooted-free for them to apply (they are read
# at launch, per app start).
#
# Runs OUTSIDE the app: adb/ssh on the car, never from the launcher itself. Idempotent.
#
#   tools/car-freeform.sh                 # adb, single device attached
#   tools/car-freeform.sh -s emulator-5554
set -euo pipefail

ADB=(adb)
if [[ "${1:-}" == "-s" && -n "${2:-}" ]]; then ADB=(adb -s "$2"); fi

echo "== turning on freeform"
"${ADB[@]}" shell settings put global enable_freeform_support 1
"${ADB[@]}" shell settings put global force_resizable_activities 1

echo "== verify"
printf 'enable_freeform_support  = %s\n' "$("${ADB[@]}" shell settings get global enable_freeform_support | tr -d '\r')"
printf 'force_resizable_activities = %s\n' "$("${ADB[@]}" shell settings get global force_resizable_activities | tr -d '\r')"

# One freeform window; windowingMode 5 is WINDOWING_MODE_FREEFORM. There is no --launch-bounds
# shell flag (checked on API 36), so the stack places the window itself - this only proves an app
# can live in a freeform task, the launcher's own start passes its bounds through ActivityOptions.
echo "== test launch: settings as a freeform window"
"${ADB[@]}" shell am start --windowingMode 5 -n com.android.settings/.Settings

sleep 2
echo "== task in freeform"
"${ADB[@]}" shell dumpsys activity activities | grep -A3 'mode=freeform' | head -8

echo "== done. Tap a tile in the launcher: the app should open over the grid pane, not full-screen."
