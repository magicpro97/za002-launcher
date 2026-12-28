#!/usr/bin/env bash
# Offline fixtures only. Neither Drive nor an Android installation is needed.
set -euo pipefail
cd "$(dirname "$0")"
publisher=$PWD/publish_apk.sh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
export ANDROID_SDK_ROOT=$tmp PATH="$tmp:$PATH"
mkdir -p build-tools/35
printf '%s\n' '#!/bin/bash' 'echo "Signer #1 certificate SHA-256 digest: $DIGEST"' > build-tools/35/apksigner
printf '%s\n' '#!/bin/bash' 'echo "$*" >> calls' 'echo https://drive.google.com/open?id=test-123' > rclone
printf '%s\n' '#!/bin/bash' '[[ "$*" == *"download?id=test-123&export=download&confirm=t"* ]] || exit 1' \
  'while [[ $1 != -o ]]; do shift; done' 'printf %s "$DATA" > "$2"' > curl
chmod +x build-tools/35/apksigner rclone curl
printf apk > 'car test.apk'
publish() { bash "$publisher" 'car test.apk' drive:dir; }
export DATA=apk DIGEST=$(printf '%064d' 0)
if publish; then exit 1; fi
[[ ! -e calls ]]
export DIGEST=a70c71dc06ad28257e902db918f26cd9f66b42f24af63a1221686b6398edcce0
publish > result
grep -E '^copyto .*/input\.apk drive:dir/car test\.apk$' calls
grep -Fx 'link drive:dir/car test.apk' calls
tail -1 result | python3 -c 'import json,sys,hashlib
row=json.load(sys.stdin)
assert row["bytes"]==3 and row["file"]=="car test.apk"
assert row["sha256"]==hashlib.sha256(b"apk").hexdigest()'
for DATA in '<html>' apx short; do
  if publish; then exit 1; fi
done
