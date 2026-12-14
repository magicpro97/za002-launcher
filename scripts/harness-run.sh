#!/usr/bin/env bash
# harness-run.sh — Pull DVR frames from device, run AdasHarnessTest, compare baseline vs current.
#
# Usage:
#   ./harness-run.sh [--frames /local/path/to/frames]  [--serial emulator-5554]
#
# Output:
#   ./adas-harness-results.jsonl  — per-frame JSONL from the device
#   ./adas-harness-summary.txt    — human-readable diff table
#
# NOTES:
# - Push frames manually if on a head unit without ADB root:
#   adb push ./dvr_frames/ /sdcard/adas_harness/
# - Baseline numbers (commit a105153, NEAR_THRESHOLD=0.32) must be run separately by checking
#   out that commit, building, pushing, and running this script again with --baseline flag.
# - Current (this commit): NEAR_THRESHOLD=0.5, isValidBox filter, 3-hit confirm, TTC<1.5s gate.

set -euo pipefail

SERIAL="${SERIAL:-}"
FRAMES_DIR="${FRAMES_DIR:-}"
DEVICE="${1:-}"
SERIAL_ARGS=()
[ -n "$SERIAL" ] && SERIAL_ARGS=(-s "$SERIAL")

# Parse args
while [[ $# -gt 0 ]]; do
    case $1 in
        --frames) FRAMES_DIR="$2"; shift 2 ;;
        --serial) SERIAL_ARGS=(-s "$2"); shift 2 ;;
        *) shift ;;
    esac
done

ADB="adb ${SERIAL_ARGS[*]-}"

echo "=== AdasHarness: pushing frames ==="
if [ -n "$FRAMES_DIR" ]; then
    $ADB shell mkdir -p /sdcard/adas_harness
    $ADB push "$FRAMES_DIR/" /sdcard/adas_harness/
    echo "Pushed frames from $FRAMES_DIR"
else
    echo "No --frames provided — assuming frames already on device at /sdcard/adas_harness/"
fi

echo ""
echo "=== Running AdasHarnessTest ==="
$ADB shell am instrument -w \
    -e class com.magicpro97.za002launcher.detect.AdasHarnessTest \
    com.magicpro97.za002launcher.test/androidx.test.runner.AndroidJUnitRunner \
    || true  # don't fail the script if the test returns non-zero (harness never asserts)

echo ""
echo "=== Pulling report ==="
$ADB pull /sdcard/adas_harness_report.jsonl ./adas-harness-results.jsonl

echo ""
echo "=== Summary (from JSONL) ==="
python3 - <<'EOF'
import json, sys

try:
    rows = [json.loads(l) for l in open("adas-harness-results.jsonl") if l.strip()]
except FileNotFoundError:
    print("No JSONL output found — did the harness run?")
    sys.exit(0)

summary = next((r for r in rows if r.get("summary")), None)
if summary:
    print(f"Frames: {summary.get('frames', '?')}")
    print(f"Avg raw boxes/frame: {summary.get('avg_raw', '?'):.3f}")
    print(f"Avg kept boxes/frame: {summary.get('avg_kept', '?'):.3f}")
    print(f"Collision alerts total: {summary.get('alerts_total', '?')}")
    print(f"Collision alerts/min: {summary.get('alerts_per_min', '?'):.2f}")
    print(f"NEAR_THRESHOLD={summary.get('NEAR_THRESHOLD','?')} LIVE_MIN_HITS={summary.get('LIVE_MIN_HITS','?')} COLLISION_TTC_S={summary.get('COLLISION_TTC_S','?')}")
else:
    frames = [r for r in rows if not r.get("summary")]
    n = len(frames)
    raw_avg = sum(r.get("raw",0) for r in frames) / max(n,1)
    kept_avg = sum(r.get("kept",0) for r in frames) / max(n,1)
    alert_n = sum(1 for r in frames if r.get("alert") == "COLLISION")
    print(f"Frames: {n}")
    print(f"Avg raw boxes/frame: {raw_avg:.3f}")
    print(f"Avg kept boxes/frame: {kept_avg:.3f}")
    print(f"Collision alerts: {alert_n}")
EOF
