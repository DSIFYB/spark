#!/usr/bin/env bash
# Final app JAR, controlled disk/clock/permission/notification fixtures only.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
C="$T/compiler"; CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-local-tool-polish.XXXXXX")"; trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
  qa/jvm/LocalToolPolishChecks.kt qa/jvm/{AgentAlarmChecks,SamsungAlarmTimingChecks,TimerContext240Checks,WeatherCancellationChecks,WeatherRepeat201Checks,WeatherIntentChecks}.kt \
  -d "$OUT/checks.jar"
for check in LocalToolPolishChecks AgentAlarmChecks SamsungAlarmTimingChecks TimerContext240Checks WeatherCancellationChecks WeatherRepeat201Checks WeatherIntentChecks; do
  java -cp "$OUT/checks.jar:$CP" "dev.lumen.chat.${check}Kt"
done
