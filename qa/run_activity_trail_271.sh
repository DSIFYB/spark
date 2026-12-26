#!/usr/bin/env bash
# Exact app JAR (or optional compiled patch overlay), JVM projection + synthetic SSE, not Android visual QA.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:?pass exact app.jar}")"
OVERLAY="${2:-}"
TEST="$(mktemp -d)"
trap 'rm -rf "$TEST"' EXIT
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
CP="${OVERLAY:+$OVERLAY:}$APP:$LIB"
FRIEND="${OVERLAY:+$OVERLAY,}$APP"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$FRIEND" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/{SparkActivityTrailChecks,WorkReasoningProgressChecks}.kt \
 -d "$TEST/checks.jar"
java -cp "$TEST/checks.jar:$CP" dev.lumen.chat.SparkActivityTrailChecksKt
java -cp "$TEST/checks.jar:$CP" dev.lumen.chat.WorkReasoningProgressChecksKt
python3 qa/ui_activity_trail_271_checks.py
