#!/usr/bin/env bash
# Production WorkRunner/repository and actual SSE parsing; fake model and Android PDF writer only.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-helper120.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 \
 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" \
 jvm/android/Context.kt jvm/android/Cursor.kt jvm/android/Uri.kt jvm/android/AtomicFile.kt jvm/WorkNaturalHelperChecks.kt \
 "$SRC"/{Data,WorkspaceRepository,ArtifactStore,DocumentStructure,ChatArtifact,WorkRunner,WorkHelperIntent,Api,Reasoning,CodingWorkspace,CodingToolProtocol,CodingTerminal,CodingJavaScript,SparkHarnessInstructions,ConfirmedFileCommit,WorkCodingPolicy,ApiWireJson,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,WorkCodingJournal,ApiCall,ApiDeadline,ApiDiagnostics,PdfReadback,WorkInputSources,WorkDocumentTools,DocumentToolProtocol,DocumentAccess,Attachment,WorkFollowupContext}.kt -d "$OUT/work-natural-helper.jar"
java -cp "$OUT/work-natural-helper.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.WorkNaturalHelperChecksKt
