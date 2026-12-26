#!/usr/bin/env bash
# Pure classifier and result-format tests; no API, no actual Android JNI execution.
set -euo pipefail
cd "$(dirname "$0")/.."
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; C="$T/compiler"; JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"
OUT=qa/.tmp/calculator-intent; mkdir -p "$OUT"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar:$JSON" \
    qa/jvm/CalculatorIntentChecks.kt app/src/main/java/dev/lumen/chat/CalculatorIntent.kt app/src/main/java/dev/lumen/chat/NativeCalculator.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$C/stdlib.jar:$JSON" dev.lumen.chat.CalculatorIntentChecksKt
