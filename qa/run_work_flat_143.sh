#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark143-flat.XXXXXX")";trap 'rm -rf "$TEMP"' EXIT
CP="$TC/compiler/stdlib.jar"
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
 "$SRC/WorkUiDiagnostics.kt" jvm/WorkFlat143Checks.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$CP" dev.lumen.chat.WorkFlat143ChecksKt "$SRC/WorkActivity.kt" "$SRC/WorkInputSources.kt" "$SRC/ExportStaging.kt"
