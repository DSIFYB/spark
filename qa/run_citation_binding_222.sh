#!/usr/bin/env bash
# Production JAR, controlled stream fixtures and local ChatStore. No network/key.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"
APP="$(realpath "${1:-out/work/app.jar}")"; OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"
CP="$APP:$C/stdlib.jar:$JSON:$T/sdk/android-35/android.jar"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/CitationBinding222Checks.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.CitationBinding222ChecksKt
