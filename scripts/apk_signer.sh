#!/usr/bin/env bash
# Sourced by CI and the publisher. Keep one pin and reject multiple signers.
readonly pinned_cert=a70c71dc06ad28257e902db918f26cd9f66b42f24af63a1221686b6398edcce0

apk_signer_digest() {
  local sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_SDK_ROOT or ANDROID_HOME}}
  local signer report digest
  signer=$(printf '%s\n' "$sdk"/build-tools/*/apksigner | sort -V | tail -1)
  report=$("$signer" verify --print-certs "$1") || return 1
  digest=$(sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: //p' <<< "$report")
  [[ $digest =~ ^[[:xdigit:]]{64}$ ]] || { echo "Expected one APK signer" >&2; return 1; }
  printf '%s\n' "${digest,,}"
}
