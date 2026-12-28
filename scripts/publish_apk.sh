#!/usr/bin/env bash
set -euo pipefail
fail() { echo "$1" >&2; exit 1; }
[[ $# == 2 ]] || fail 'Usage: scripts/publish_apk.sh <apk> <rclone-remote:path-dir>'
apk=$1
[[ -f $apk && $apk == *.apk && $2 =~ ^[^:-][^:]*: ]] || fail 'Expected an APK and a Drive remote directory'
file=${apk##*/}
dir=${2%/}
target="${dir%:}/$file"
if [[ $dir == *: ]]; then target="$dir$file"; fi

source "$(dirname "$0")/apk_signer.sh"
umask 077
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Verify and upload the same snapshot even if Gradle replaces the original.
cp -- "$apk" "$tmp/input.apk"
cert=$(apk_signer_digest "$tmp/input.apk")
echo "Signer #1 certificate SHA-256 digest: $cert"
[[ $cert == "$pinned_cert" ]] || fail 'Wrong signer. Refusing to publish.'
bytes=$(wc -c < "$tmp/input.apk")
sha256=$(sha256sum < "$tmp/input.apk" | cut -d' ' -f1)

rclone copyto "$tmp/input.apk" "$target"
url=$(rclone link "$target")
if [[ $url =~ ^https://drive\.google\.com/(open\?id=|file/d/)([a-zA-Z0-9_-]+)([/?&].*)?$ ]]; then
  id=${BASH_REMATCH[2]}
else
  fail 'Unexpected Drive share URL'
fi
echo "$url"
curl -q -fsSL --proto '=https' --max-time 600 -o "$tmp/download" \
  "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
[[ $(head -c 1 "$tmp/download") != '<' ]] || fail 'Anonymous download returned HTML'
[[ $(wc -c < "$tmp/download") == "$bytes" ]] || fail 'Byte count mismatch'
[[ $(sha256sum < "$tmp/download" | cut -d' ' -f1) == "$sha256" ]] || fail 'SHA-256 mismatch'

python3 -c 'import json, sys
file, size, sha256, cert, url = sys.argv[1:]
print(json.dumps(dict(file=file, bytes=int(size), sha256=sha256, cert=cert, url=url)))' \
  "$file" "$bytes" "$sha256" "$cert" "$url"
