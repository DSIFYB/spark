#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
SPARK_QA_PDF_CP="${T}/pdf/extracted/classes.jar:${T}/pdf/bcprov.jar:${T}/pdf/bcpkix.jar:${T}/pdf/bcutil.jar"
APP="$(realpath "$1")"
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
SRC=app/src/main/java/dev/lumen/chat
FRIEND="$APP"
if [[ "${2:---compiled}" == --source ]]; then
    java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" -Xfriend-paths="$APP" \
        "$SRC"/{WorkspaceRepository,WorkRunner,WorkService,WorkCodingPolicy,WorkCodingSession,WorkCodingJournal,CodingToolProtocol,CodingWorkspace,ConfirmedFileCommit,PartialGenerationJournal,WorkInputSources,WorkDocumentTools,DocumentAccess,DocumentToolProtocol,Attachment,WorkFollowupContext}.kt -d "$OUT/overlay.jar"
    CP="$OUT/overlay.jar:$CP"; FRIEND="$APP,$OUT/overlay.jar"
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" -Xfriend-paths="$FRIEND" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/arch_work_checks.kt -d "$OUT/check.jar"
java -Xmx768m -cp "$OUT/check.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.Arch_work_checksKt
