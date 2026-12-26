#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
C="$T/compiler"; CP="$C/stdlib.jar:$T/api-test-json.jar"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
    qa/jvm/ApiDiagnostics210Checks.kt app/src/main/java/dev/lumen/chat/{Api,Reasoning,ApiWireJson,NativeToolContract,ApiCall,ApiDeadline,ApiDiagnostics}.kt -d "$OUT/diagnostics.jar"
java -cp "$OUT/diagnostics.jar:$CP" dev.lumen.chat.ApiDiagnostics210ChecksKt
