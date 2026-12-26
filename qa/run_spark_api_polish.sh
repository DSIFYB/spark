#!/usr/bin/env bash
# Eight targeted production-JAR fixtures. No live API key, network or Android device required.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"
APP="$(realpath "${1:-out/work/app.jar}")"; OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"
CP="$APP:$C/stdlib.jar:$JSON:$T/sdk/android-35/android.jar"
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/SparkApiPolishChecks.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.SparkApiPolishChecksKt
