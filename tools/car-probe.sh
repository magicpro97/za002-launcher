#!/bin/sh
# The two probes the launcher answers over the tailnet, run against the car:
#   tools/car-probe.sh                 -> opens the vendor car screen (AIR frames start flowing)
#   tools/car-probe.sh com.android.settings -> opens that app in the pane rect
# Prints the app log's own verdict, so a question about the unit is answered by real lines.
# The unit has no adb: Termux sshd on 8022 is the only way in.
set -eu
HOST=${ZA002_HOST:-root@100.126.77.127}
KEY=${ZA002_KEY:-$HOME/.ssh/za002_key}
PKG=${1:-}
CMD=pane
[ -n "$PKG" ] || CMD=can
ssh -p 8022 -i "$KEY" -o IdentitiesOnly=yes -o BatchMode=yes "$HOST" \
  "am broadcast -n com.magicpro97.za002launcher/.ProbeReceiver --es cmd $CMD --es pkg '$PKG' >/dev/null
   sleep 4
   tail -80 /sdcard/Download/za002-launcher/logs/app-\$(date +%Y%m%d).log | grep -E 'probe |air (push|refresh)'"
