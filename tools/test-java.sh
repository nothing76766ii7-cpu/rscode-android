#!/bin/sh
set -eu
export LC_ALL=C.UTF-8
cd "$(dirname "$0")/.."
: "${ANDROID_JAR:=../android.jar}" "${JSON_JAR:=build/extdeps/usr/share/java/com.android.json.jar}" "${DEPS:=../jars}"
test -r "$ANDROID_JAR" && test -r "$JSON_JAR" || { echo 'Set ANDROID_JAR and JSON_JAR (Android org.json JVM implementation)' >&2; exit 1; }
mkdir -p build/classes
javac --release 11 -encoding UTF-8 -cp "$ANDROID_JAR:$DEPS/*" -d build/classes app/*.java tests/*.java
for t in tests/*Test.java; do
  name=$(basename "$t" .java)
  java -ea -cp "build/classes:$DEPS/*:$JSON_JAR:$ANDROID_JAR" "dev.rscode.mobile.$name"
done
