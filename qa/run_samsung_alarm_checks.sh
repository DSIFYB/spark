#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-samsung-alarm.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$TC/compiler/stdlib.jar:$JSON" \
 jvm/SamsungAlarmTimingChecks.kt "$SRC"/{AlarmIntent,AlarmLedger,SparkAlarmReceipt}.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$TC/compiler/stdlib.jar:$JSON" dev.lumen.chat.SamsungAlarmTimingChecksKt
