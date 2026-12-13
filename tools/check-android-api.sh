#!/bin/sh
# Use actual Android boot classes to catch JDK-only methods, not a JDK classpath build.
set -eu
cd "$(dirname "$0")/.."
export LC_ALL=C.UTF-8
: "${ANDROID_JAR:=../android.jar}" "${DEPS:=../jars}"
: "${JAVA_HOME:=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
mkdir -p build/lambda
# Android SDK omits LambdaMetafactory. Restore only this compile-time bootstrap symbol.
(cd build/lambda && jar xf "$JAVA_HOME/jmods/java.base.jmod" classes/java/lang/invoke/LambdaMetafactory.class)
javac -Xlint:-options -source 8 -target 8 -bootclasspath "build/lambda/classes:$ANDROID_JAR" -classpath "$DEPS/*" -d build/android-check app/*.java
