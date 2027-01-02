#!/usr/bin/env bash
# Offline replay harness. Use only with an authorized stationary test device/emulator.
# A successful invocation publishes adas-harness-results.jsonl in the current directory.
# Compare baseline and candidate by running their respective APKs with the same frame set.
set -euo pipefail

SERIAL="${SERIAL:-}"
FRAMES_DIR="${FRAMES_DIR:-}"
while [[ $# -gt 0 ]]; do
    case $1 in
        --frames) FRAMES_DIR="${2:?--frames requires a directory}"; shift 2 ;;
        --serial) SERIAL="${2:?--serial requires a device serial}"; shift 2 ;;
        *) echo "Unknown argument: $1" >&2; exit 2 ;;
    esac
done
ADB=(adb)
[[ -z "$SERIAL" ]] || ADB+=(-s "$SERIAL")

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
STAGING="$(mktemp -d ./.adas-harness.XXXXXXXXXX)"
REPORT_NAME="adas_harness_report-${STAGING##*.}.jsonl"
REMOTE_REPORT="/sdcard/$REPORT_NAME"
cleanup() {
    local status=$?
    # Remove only this invocation's unique, test-owned report.
    "${ADB[@]}" shell rm -f "$REMOTE_REPORT" >/dev/null 2>&1 || true
    rm -rf -- "$STAGING"
    if (( status != 0 )); then
        echo "Harness failed; any previous local report is unchanged and is NOT evidence of this run." >&2
    fi
}
trap cleanup EXIT

echo "=== AdasHarness: pushing frames ==="
if [[ -n "$FRAMES_DIR" ]]; then
    "${ADB[@]}" shell mkdir -p /sdcard/adas_harness
    "${ADB[@]}" push "$FRAMES_DIR/" /sdcard/adas_harness/
else
    echo "No --frames provided — assuming frames already on device at /sdcard/adas_harness/"
fi

echo "=== Running AdasHarnessTest ==="
if ! result=$("${ADB[@]}" shell am instrument -w \
    -e class 'com.magicpro97.za002launcher.detect.AdasHarnessTest#replayFramesAndEmitJsonl' \
    -e harnessReportName "$REPORT_NAME" \
    com.magicpro97.za002launcher.test/androidx.test.runner.AndroidJUnitRunner 2>&1); then
    printf '%s\n' "$result" >&2
    exit 1
fi
printf '%s\n' "$result"
# Some instrumentation runners return shell status zero with a failed JUnit result.
if grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED|shortMsg=' <<< "$result" ||
   ! grep -Eq '^OK \(1 test\)[[:space:]]*$' <<< "$result"; then
    echo "Instrumentation did not confirm one successful replay test." >&2
    exit 1
fi

echo "=== Pulling fresh report ==="
"${ADB[@]}" pull "$REMOTE_REPORT" "$STAGING/report.jsonl"
python3 "$SCRIPT_DIR/harness_report.py" "$STAGING/report.jsonl" > "$STAGING/summary.txt"
mv -- "$STAGING/report.jsonl" ./adas-harness-results.jsonl
echo "=== Summary (from fresh JSONL) ==="
cat "$STAGING/summary.txt"
