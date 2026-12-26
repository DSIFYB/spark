#!/usr/bin/env bash
# Exact app JAR by default; optional overlay while implementation is being compiled.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
SPARK_QA_PDF_CP="${T}/pdf/extracted/classes.jar:${T}/pdf/bcprov.jar:${T}/pdf/bcpkix.jar:${T}/pdf/bcutil.jar"
APP="$(realpath "${1:-out/work/app.jar}")"
S=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-timer-context.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OVERLAY=()
if [[ "${SPARK_TIMER_COMPILE_OVERLAY:-0}" == 1 ]]; then
    OVERLAY=("$S"/{AgentTimerIntent,SparkTimerReceipt,SparkTimers,GenerationState,GenerationService,ChatStatePolicy,PartialGenerationJournal,GenerationPartialBuffer,DocumentTurnScope,DocumentToolProtocol,DocumentAccess,Attachment}.kt)
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP:$SPARK_QA_PDF_CP" \
    qa/jvm/TimerContext240Checks.kt "${OVERLAY[@]}" -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.TimerContext240ChecksKt
