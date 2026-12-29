#!/usr/bin/env bash
# Main CI build evidence only. Never upload or distribute the APK.
set -euo pipefail
fail() { echo "$1" >&2; exit 1; }

guard() {
    [[ ${GITHUB_REPOSITORY:-} == magicpro97/za002-launcher &&
       ${GITHUB_REF:-} == refs/heads/main &&
       ${GITHUB_EVENT_NAME:-} == push &&
       ${GITHUB_SHA:-} =~ ^[0-9a-f]{40}$ ]] || fail "Not an authorized main push"
    [[ $(git rev-parse HEAD) == "$GITHUB_SHA" ]] || fail "Checkout does not match event commit"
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
        printf '%s' "$ANDROID_DEBUG_KEYSTORE_B64" | base64 --decode > "$tmp" 2>/dev/null ||
            fail "Invalid signing key encoding"
        [[ -s $tmp ]] || fail "Empty decoded signing key"
        chmod 600 "$tmp"
        ln -- "$tmp" "$key" || fail "Could not install signing key"
        ;;
    verify)
        shift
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
        package=$(sed -nE "s/^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']*)'.*/\\1 \\2 \\3/p" <<< "$badging")
        [[ $package == com.magicpro97.za002launcher\ * ]] || fail "Unexpected APK metadata"
        echo "Main build commit: $GITHUB_SHA"
        echo "Package/versionCode/versionName: $package"
        echo "Signer SHA-256: ${digest,,}"
        echo "APK bytes: $(wc -c < "$1")"
        echo "APK SHA-256: $(sha256sum < "$1" | cut -d' ' -f1)"
        ;;
    *) fail "Unknown main build operation" ;;
esac
