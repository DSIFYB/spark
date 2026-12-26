#!/usr/bin/env bash
# Exact app JAR by default, optionally overlay the single changed source.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-weather-civil.XXXXXX")"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
src=()
if [[ "${SPARK_WEATHER_OVERLAY:-0}" == 1 ]]; then
  src+=(app/src/main/java/dev/lumen/chat/AgentWeather.kt)
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
  "${src[@]}" qa/jvm/{WeatherCivilTime300Checks,WeatherCancellationChecks,WeatherRepeat201Checks,WeatherCompound131Checks}.kt \
  -d "$OUT/checks.jar"
sha256sum "$APP"
for test in WeatherCivilTime300Checks WeatherCancellationChecks WeatherRepeat201Checks WeatherCompound131Checks; do
  java -cp "$OUT/checks.jar:$CP" "dev.lumen.chat.${test}Kt"
done
