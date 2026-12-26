#!/usr/bin/env bash
# Pure classifier/exact rounding and optional actual Linux host JNI sequence execution.
set -euo pipefail
cd "$(dirname "$0")/.."
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; C="$T/compiler"; JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"; AJ="$T/sdk/android-35/android.jar"; OUT=qa/.tmp/calculator-sequence
mkdir -p "$OUT"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar:$JSON:$AJ" \
 qa/jvm/CalculatorSequenceChecks.kt app/src/main/java/dev/lumen/chat/{Data,CalculatorIntent,CalculatorSequence,NativeCalculator,ConfirmedFileCommit,ChatStatePolicy,PartialGenerationJournal}.kt -d "$OUT/checks.jar"
CP="$OUT/checks.jar:$C/stdlib.jar:$JSON:$AJ"
if [[ -n "${SPARK_HOST_JNI_DIR:-}" ]];then
  java -Djava.library.path="$SPARK_HOST_JNI_DIR" -cp "$CP" dev.lumen.chat.CalculatorSequenceChecksKt --native
else java -cp "$CP" dev.lumen.chat.CalculatorSequenceChecksKt
fi
