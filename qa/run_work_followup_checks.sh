#!/usr/bin/env bash
# Actual pure Work snapshot/Study protocols on the JVM plus Android source gates.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-work-followup.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$CP:$SPARK_QA_PDF_CP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/{WorkFollowupChecks,StudyPromptChecks}.kt \
 "$SRC"/{Data,WorkspaceRepository,ArtifactStore,DocumentStructure,ChatArtifact,Api,Reasoning,WorkFollowupContext,StudyPrompt,CodingWorkspace,ConfirmedFileCommit,ApiWireJson,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,WorkCodingJournal,ApiCall,ApiDeadline,ApiDiagnostics,PdfReadback,WorkInputSources,WorkDocumentTools,DocumentToolProtocol,DocumentAccess,Attachment}.kt \
 -d "$OUT/followup.jar"
for entry in WorkFollowupChecks StudyPromptChecks; do
 java -cp "$OUT/followup.jar:$CP:$SPARK_QA_PDF_CP" "dev.lumen.chat.${entry}Kt"
done
python3 ui_work_followup_checks.py
python3 ui_work_message_continuation_checks.py
