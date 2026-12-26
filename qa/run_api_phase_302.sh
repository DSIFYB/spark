#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar"
sources=()
if [[ "${SPARK_PHASE_OVERLAY:-0}" == 1 ]]; then
  sources+=(app/src/main/java/dev/lumen/chat/{Api,ApiDiagnostics}.kt)
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
  "${sources[@]}" qa/jvm/{ApiPhase302Checks,ApiDiagnostics210Checks}.kt -d "$OUT/checks.jar"
sha256sum "$APP"
for test in ApiPhase302Checks ApiDiagnostics210Checks; do
  java -cp "$OUT/checks.jar:$CP" "dev.lumen.chat.${test}Kt"
done
