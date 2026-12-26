#!/usr/bin/env bash
# Exact app JAR and local JNI worker; provider transport is a controlled fixture.
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "${1:?pass full compiled application jar}")"
NATIVE="$(realpath "${2:?pass directory of host library}")"
TEMP="$(mktemp -d)"
trap 'rm -rf "$TEMP"' EXIT
hash="$(sha256sum "$APP" | awk '{print $1}')"
printf 'Compiled application JAR SHA-256: %s\n' "$hash"
cp "$APP" "$TEMP/app.jar"
test "$(sha256sum "$TEMP/app.jar" | awk '{print $1}')" = "$hash"
APP="$TEMP/app.jar"
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar:../vendor/jsoup-1.24.1.jar:../vendor/okhttp-4.12.0.jar:../vendor/okio-jvm-3.6.0.jar"
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
  jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/QuickJsModelRoute.kt -d "$TEMP/checks.jar"
java -Djava.library.path="$NATIVE" -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.QuickJsModelRouteKt
