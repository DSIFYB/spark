#!/usr/bin/env bash
# Focused JVM checks using the current app JAR for unchanged dependencies.
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "${SPARK_APP_JAR:-../out/work/app.jar}")"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-weather-cancel.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
 jvm/WeatherCancellationChecks.kt "$SRC"/{AgentWeather,AgentLocalActions,DirectToolIntent}.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.WeatherCancellationChecksKt
