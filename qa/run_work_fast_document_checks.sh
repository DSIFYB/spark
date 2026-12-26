#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-fast-doc.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
SOURCES=("$SRC"/{Data,WorkspaceRepository,ArtifactStore,ChatArtifact,Api,Reasoning,WorkRunner,WorkHelperIntent,CodingWorkspace,CodingToolProtocol,CodingTerminal,CodingJavaScript,SparkHarnessInstructions,ConfirmedFileCommit,ApiWireJson,NativeToolContract,WorkCodingPolicy,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,WorkCodingJournal,ApiCall,ApiDeadline,ApiDiagnostics,PdfReadback,WorkInputSources,WorkDocumentTools,DocumentToolProtocol,DocumentAccess,Attachment,WorkFollowupContext}.kt)
if [[ -f "$SRC/DocumentStructure.kt" ]]; then SOURCES+=("$SRC/DocumentStructure.kt"); fi
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$CP:$SPARK_QA_PDF_CP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/WorkFastDocumentChecks.kt \
 "${SOURCES[@]}" -d "$OUT/fast.doc.jar"
java -cp "$OUT/fast.doc.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.WorkFastDocumentChecksKt
