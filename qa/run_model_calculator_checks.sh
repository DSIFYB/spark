#!/usr/bin/env bash
# Strict streaming protocol, optional real Linux host JNI smoke (not Android ART).
set -euo pipefail
APP=""
if [[ $# -gt 0 ]];then APP="$(realpath "$1")";fi
cd "$(dirname "$0")/.."
APP="${APP:-$PWD/out/work/app.jar}"
test -r "$APP" || { printf 'Build app.jar first, or pass its path: %s\n' "$APP" >&2; exit 1; }
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
if [[ -z "${LUMEN_TOOLCHAIN:-}" && ! -d "$T/compiler" ]];then T=../spark-toolchain;fi
C="$T/compiler"; JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"; AJ="$T/sdk/android-35/android.jar"; OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$C/stdlib.jar:$JSON:$AJ"
java -XX:ActiveProcessorCount=2 -XX:-UsePerfData -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
 qa/jvm/ModelCalculatorToolChecks.kt -d "$OUT/checks.jar"
CP="$OUT/checks.jar:$CP"
if [[ -n "${SPARK_HOST_JNI_DIR:-}" ]];then
  java -Djava.library.path="$SPARK_HOST_JNI_DIR" -cp "$CP" dev.lumen.chat.ModelCalculatorToolChecksKt --native
else java -cp "$CP" dev.lumen.chat.ModelCalculatorToolChecksKt
fi

