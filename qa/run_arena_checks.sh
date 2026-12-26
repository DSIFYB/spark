#!/usr/bin/env bash
# Exact production Arena runner + shared API types. Fake transport only; never calls provider.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-arena-checks.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 1.8 \
  -classpath "$TC/compiler/stdlib.jar:$JSON" \
  jvm/ArenaChecks.kt jvm/ArenaUiStateChecks.kt "$SRC/ArenaUiState.kt" "$SRC/ArenaRunner.kt" "$SRC/ApiDeadline.kt" "$SRC/ApiCall.kt" "$SRC/WorkExecutionLease.kt" "$SRC/Api.kt" "$SRC/ApiDiagnostics.kt" "$SRC/ApiWireJson.kt" "$SRC/NativeToolContract.kt" "$SRC/Reasoning.kt" -d "$TEMP/arena.jar"
for entry in ArenaChecks ArenaUiStateChecks; do
  java -cp "$TEMP/arena.jar:$TC/compiler/stdlib.jar:$JSON" "dev.lumen.chat.${entry}Kt"
done
python3 ui_arena_source_checks.py
