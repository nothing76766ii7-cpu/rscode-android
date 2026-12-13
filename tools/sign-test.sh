#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${BT:?}" "${TEST_APK_KEY:?}" "${TEST_APK_PASS:?}"
umask 077
key=$(mktemp)
trap 'rm -f "$key"' EXIT
printf '%s' "$TEST_APK_KEY" | base64 -d >"$key"
mkdir -p build/test-output
cd build/test-output
file=RSCode-Mobile-test-arm64.apk
"$BT/apksigner" sign --ks "$key" --ks-type PKCS12 --ks-pass env:TEST_APK_PASS --key-pass env:TEST_APK_PASS --ks-key-alias test --out "$file" ../test-apk/aligned.apk
"$BT/apksigner" verify --verbose --print-certs "$file" | tee verify.txt
grep -Fi 'certificate SHA-256 digest: b424ccd877b57bfcba56f79ed70946405688c088d17f6d53722d34c1903ca814' verify.txt
"$BT/zipalign" -c 4 "$file"
sha256sum "$file" >SHA256SUMS
