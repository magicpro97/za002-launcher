#!/usr/bin/env bash
# Signed build and verified Drive delivery for canonical main pushes.
set -euo pipefail
fail() { echo "$1" >&2; exit 1; }

decode_base64() {
    local LC_ALL=C encoded=$1
    # GNU base64 also accepts concatenated padded inputs.
    [[ -n $encoded && $((${#encoded} % 4)) == 0 && $encoded =~ ^[A-Za-z0-9+/]+={0,2}$ ]] ||
        return 1
    printf '%s' "$encoded" | base64 -d 2>/dev/null
}

guard() {
    [[ ${GITHUB_REPOSITORY:-} == magicpro97/za002-launcher &&
       ${GITHUB_REF:-} == refs/heads/main &&
       ${GITHUB_EVENT_NAME:-} == push &&
       ${GITHUB_SHA:-} =~ ^[0-9a-f]{40}$ ]] || fail "Not an authorized main push"
    [[ $(git rev-parse HEAD) == "$GITHUB_SHA" ]] || fail "Checkout does not match event commit"
}

verify_apk() {
    [[ $# == 1 && -f $1 && ! -L $1 && $1 == *.apk ]] || fail "Expected exactly one release APK"
    sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Android SDK required}}
    shopt -s nullglob
    signers=("$sdk"/build-tools/*/apksigner)
    [[ ${#signers[@]} -gt 0 ]] || fail "apksigner unavailable"
    signer=$(printf '%s\n' "${signers[@]}" | sort -V | tail -1)
    report=$("$signer" verify --min-sdk-version 29 --print-certs "$1") ||
        fail "APK signature verification failed"
    digest=$(sed -nE 's/^(V[0-9.]+ +)?Signer( #[0-9]+)?:? +certificate SHA-256 digest: +([[:xdigit:]]+)[[:space:]]*$/\3/p' <<< "$report")
    [[ $digest =~ ^[[:xdigit:]]{64}$ ]] || fail "Expected exactly one APK signer"
    expected=a70c71dc06ad28257e902db918f26cd9f66b42f24af63a1221686b6398edcce0
    [[ ${digest,,} == "$expected" ]] || fail "APK signer mismatch"
    badging=$("${signer%/*}/aapt" dump badging "$1") || fail "APK metadata unreadable"
    package=$(sed -nE "s/^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'.*/\\1 \\2 \\3/p" <<< "$badging")
    [[ $package == com.magicpro97.za002launcher\ * && $package != *$'\n'* ]] ||
        fail "Unexpected APK metadata"
    read -r _ version_code version_name <<< "$package"
    [[ -n $version_name ]] || fail "Missing APK version"
    apk_bytes=$(wc -c < "$1")
    apk_hash=$(sha256sum < "$1" | cut -d' ' -f1)
    echo "Main build commit: $GITHUB_SHA"
    echo "Package/versionCode/versionName: $package"
    echo "Signer SHA-256: ${digest,,}"
    echo "APK bytes: $apk_bytes"
    echo "APK SHA-256: $apk_hash"
}

guard
case ${1:-} in
    guard)
        [[ $# == 1 ]] || fail "Unexpected arguments"
        echo "Main build commit: $GITHUB_SHA"
        ;;
    restore)
        [[ $# == 1 && -n ${ANDROID_DEBUG_KEYSTORE_B64:-} ]] || fail "Missing configured signing key"
        umask 077
        mkdir -p "$HOME/.android"
        key="$HOME/.android/debug.keystore"
        [[ ! -e $key && ! -L $key ]] || fail "Refusing to overwrite existing debug keystore"
        tmp=$(mktemp "$HOME/.android/.debug-keystore.XXXXXX")
        trap 'rm -f -- "$tmp"' EXIT
        decode_base64 "${ANDROID_DEBUG_KEYSTORE_B64//$'\n'/}" > "$tmp" ||
            fail "Invalid signing key encoding"
        [[ -s $tmp ]] || fail "Empty decoded signing key"
        chmod 600 "$tmp"
        ln -- "$tmp" "$key" || fail "Could not install signing key"
        ;;
    verify|publish)
        operation=$1
        shift
        verify_apk "$@"
        [[ $operation == publish ]] || exit 0
        apk=$1
        [[ $version_code =~ ^[0-9]{1,10}$ ]] && (( 10#$version_code > 419 )) ||
            fail "Publishing requires versionCode above 419"
        [[ $version_name =~ ^[A-Za-z0-9._+-]+$ ]] || fail "Unsafe APK version name"
        [[ -n ${RCLONE_CONF_B64:-} ]] || fail "Missing Drive configuration"

        umask 077
        tmp_conf=$(mktemp)
        tmp_dl=
        trap 'rm -f -- "$tmp_conf" "$tmp_dl"' EXIT
        tmp_dl=$(mktemp)
        chmod 600 "$tmp_conf"
        decode_base64 "${RCLONE_CONF_B64//[$' \t\r\n']/}" > "$tmp_conf" ||
            fail "Invalid Drive configuration encoding"
        unset RCLONE_CONF_B64
        [[ -s $tmp_conf ]] && grep -Eq '^\[gdrive\]'$'\r''?$' "$tmp_conf" ||
            fail "Missing Drive configuration section"

        remote_dest="gdrive:za002-launcher/za002-launcher-v${version_name}-${version_code}-arm64-v8a-release-${GITHUB_SHA:0:7}.apk"
        rclone --config "$tmp_conf" copyto --checksum --no-traverse "$apk" "$remote_dest" >/dev/null 2>&1 ||
            fail "Drive upload failed"
        drive_url=$(rclone --config "$tmp_conf" link "$remote_dest" 2>/dev/null) ||
            fail "Drive link creation failed"
        open_url='^https://drive\.google\.com/open\?id=([A-Za-z0-9_-]+)(&usp=sharing)?$'
        file_url='^https://drive\.google\.com/file/d/([A-Za-z0-9_-]+)/(view)?(\?usp=sharing)?$'
        [[ $drive_url =~ $open_url || $drive_url =~ $file_url ]] || fail "Invalid Drive link"
        drive_id=${BASH_REMATCH[1]}
        printf '::add-mask::%s\n' "$drive_url"
        printf '::add-mask::%s\n' "$drive_id"

        curl -fsSL "https://drive.usercontent.google.com/download?id=${drive_id}&export=download&confirm=t" \
            -o "$tmp_dl" >/dev/null 2>&1 || fail "Anonymous download failed"
        [[ $(od -An -tx1 -N2 "$tmp_dl" | tr -d ' ') == 504b ]] || fail "Download lacks PK signature"
        [[ $(wc -c < "$tmp_dl") == "$apk_bytes" ]] || fail "Download size mismatch"
        [[ $(sha256sum < "$tmp_dl" | cut -d' ' -f1) == "$apk_hash" ]] || fail "Download digest mismatch"
        echo "Verified anonymous download (PK, bytes, SHA-256): $remote_dest"
        ;;
    *) fail "Unknown main build operation" ;;
esac
