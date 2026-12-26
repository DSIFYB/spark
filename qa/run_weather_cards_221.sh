#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; APP="$(realpath "${1:-out/work/app.jar}")"; C="$T/compiler"
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"; OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/WeatherCards221Checks.kt qa/jvm/WeatherCardChecks.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.WeatherCards221ChecksKt
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.WeatherCardChecksKt
