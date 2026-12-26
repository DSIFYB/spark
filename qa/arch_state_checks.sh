#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mode="${1:-overlay}"
TC="${LUMEN_TOOLCHAIN:-../spark-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
APP="$(realpath "${2:-../spark_refactor_audit/out/work/app.jar}")"
SRC=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d)"
trap 'rm -rf -- "$OUT"' EXIT
DEPS="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
CP="$APP:$DEPS"
FRIEND="$APP"
if [[ "$mode" == overlay ]]; then
    java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" -Xfriend-paths="$FRIEND" \
        "$SRC"/{Data,ConfirmedFileCommit,PartialGenerationJournal,GenerationState,ChatStatePolicy,GenerationPartialBuffer,DocumentTurnScope,DocumentToolProtocol,DocumentAccess,Attachment}.kt -d "$OUT/patch.jar"
    CP="$OUT/patch.jar:$CP";FRIEND="$OUT/patch.jar,$FRIEND"
elif [[ "$mode" != exact ]]; then echo "overlay or exact <jar>";exit 2;fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" -Xfriend-paths="$FRIEND" \
    qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/arch_state_journal.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.Arch_state_journalKt
java -Xmx192m -cp "$OUT/check.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.Arch_state_journalKt heap-prepare "$OUT/heap"
if [[ "$mode" == overlay ]]; then
    set +e
    java -Xmx96m -cp "$OUT/check.jar:$APP:$DEPS:$SPARK_QA_PDF_CP" dev.lumen.chat.Arch_state_journalKt heap "$OUT/heap" > "$OUT/baseline.log" 2>&1
    before=$?
    set -e
    if [[ $before -eq 0 ]];then echo "WARN baseline heap control passed";else
        grep -q 'OutOfMemoryError' "$OUT/baseline.log" || { cat "$OUT/baseline.log";exit 1; }
        echo "Baseline failed scoped-list workload under 96 MiB heap (expected)"
    fi
fi
java -Xmx96m -cp "$OUT/check.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.Arch_state_journalKt heap "$OUT/heap"
