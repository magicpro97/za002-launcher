#!/bin/sh
# The probes the launcher answers over the tailnet, run against the car:
#   tools/car-probe.sh                 -> opens the vendor car screen
#   tools/car-probe.sh com.android.settings -> opens that app in the pane rect
#   tools/car-probe.sh air             -> starts the climate channel scan (one counted line a minute)
#   tools/car-probe.sh air-stop        -> stops the scan and prints its final tally
# Prints the app log's own verdict, so a question about the unit is answered by real lines.
# The unit has no adb: Termux sshd on 8022 is the only way in.
set -eu
HOST=${ZA002_HOST:-root@100.126.77.127}
KEY=${ZA002_KEY:-$HOME/.ssh/za002_key}
ARG=${1:-}
case "$ARG" in
  air) CMD=air-scan ;;
  air-stop) CMD=air-scan-stop ;;
  "") CMD=can ;;
  *) CMD=pane ;;
esac
SAFE_ARG=$(printf '%s' "$ARG" | sed "s/'/'\\\\''/g")
ssh -p 8022 -i "$KEY" -o IdentitiesOnly=yes -o BatchMode=yes "$HOST" \
  "am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver --es cmd $CMD --es pkg '$SAFE_ARG' >/dev/null
   sleep 4
   tail -80 /sdcard/Download/za002-launcher/logs/app-\$(date +%Y%m%d).log | grep -E 'probe |air-scan|air (push|refresh)'"
