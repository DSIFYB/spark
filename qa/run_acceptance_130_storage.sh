#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark130-acceptance-storage.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 \
 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar" \
 jvm/Acceptance130StorageChecks.kt jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
 "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar" dev.lumen.chat.Acceptance130StorageChecksKt
