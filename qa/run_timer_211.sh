#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="${LUMEN_TOOLCHAIN:-../spark-toolchain}"; T="$(realpath "$T")"
APP="${SPARK_TIMER_BASELINE_JAR:-../spark210/out/work/app.jar}"; APP="$(realpath "$APP")"
S=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d /tmp/spark-timer-XXXXXX)"; trap 'rm -rf "$OUT"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$APP"
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/SparkTimer211Checks.kt "$S"/{AgentTimerIntent,SparkTimerReceipt,SparkTimers,SparkTimerReceiver,SparkTimerOperations}.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.SparkTimer211ChecksKt "$S/SparkTimers.kt" "$S/SparkTimerReceiver.kt" "$S/SparkTimerOperations.kt"
