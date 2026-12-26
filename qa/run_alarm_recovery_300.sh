#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
C="$T/compiler"; J="$T/api-test-json.jar"
OUT="$(mktemp -d /tmp/spark-alarm-recovery-XXXXXX)"; trap 'rm -rf "$OUT"' EXIT
S="${SPARK_ALARM_SOURCE_ROOT:-app/src/main/java/dev/lumen/chat}"
CP="$C/stdlib.jar:$J"
INPUTS=()
if [[ -n "${SPARK_ALARM_PRODUCTION_JAR:-}" ]]; then
    [[ -s "$SPARK_ALARM_PRODUCTION_JAR" ]]
    CP="$CP:$SPARK_ALARM_PRODUCTION_JAR"
    INPUTS+=("-Xfriend-paths=$SPARK_ALARM_PRODUCTION_JAR")
else
    INPUTS+=("$S"/{AlarmIntent,AlarmLedger,SparkAlarmReceipt}.kt)
fi
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
    "${INPUTS[@]}" qa/jvm/AlarmRecovery300Checks.kt qa/jvm/AgentAlarmChecks.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.AlarmRecovery300ChecksKt
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.AgentAlarmChecksKt
