#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "$1")"
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/arch_work_baseline_checks.kt -d "$OUT/check.jar"
java -Xmx768m -cp "$OUT/check.jar:$CP" dev.lumen.chat.Arch_work_baseline_checksKt
