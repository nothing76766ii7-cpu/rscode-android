#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export LC_ALL=C.UTF-8
export DEPS=${DEPS:-"$PWD/../jars"}
: "${ANDROID_JAR:?}" "${BT:?}" "${NATIVE_LIB:?}"
out=build/test-apk
mkdir -p "$out"
work=$(mktemp -d "$out/compile.XXXXXX")
mkdir -p "$work/classes" "$work/dex"
python3 tools/dependencies.py "$DEPS"
"$BT/aapt2" compile --dir res -o "$work/resources.zip"
"$BT/aapt2" link -I "${RESOURCE_JAR:-$ANDROID_JAR}" --manifest AndroidManifest.xml --rename-manifest-package dev.rscode.mobile.test --java "$work/gen" -o "$work/unsigned.apk" "$work/resources.zip"
javac --release 11 -encoding UTF-8 -cp "$ANDROID_JAR:$DEPS/*" -d "$work/classes" app/*.java $(find "$work/gen" -name '*.java')
jar cf "$work/classes.jar" -C "$work/classes" .
"$BT/d8" --release --min-api 29 --lib "$ANDROID_JAR" --output "$work/dex" "$work/classes.jar" "$DEPS"/*.jar
mv "$work/unsigned.apk" "$out/unsigned.apk"
if [[ -d "$out/dex" ]]; then mv "$out/dex" "$work/old-dex"; fi
mv "$work/dex" "$out/dex"
python3 tools/package-test.py "$NATIVE_LIB"
"$BT/zipalign" -f 4 "$out/unsigned.apk" "$out/aligned.apk"
"$BT/aapt2" dump badging "$out/aligned.apk" >"$out/badging.txt"
grep -F "package: name='dev.rscode.mobile.test'" "$out/badging.txt"
grep -F "launchable-activity: name='dev.rscode.mobile.Main'" "$out/badging.txt"
