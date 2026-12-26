#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-$PWD/../../spark-toolchain}"
APP="$(realpath "$1")"
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/work_document_access_baseline.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.Work_document_access_baselineKt
