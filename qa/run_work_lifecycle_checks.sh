#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-work-lifecycle.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$CP:$SPARK_QA_PDF_CP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/{WorkLifecycleChecks,WorkRepositoryChecks}.kt \
 "$SRC"/{Data,WorkspaceRepository,ArtifactStore,DocumentStructure,ChatArtifact,Api,Reasoning,CodingWorkspace,ConfirmedFileCommit,ApiWireJson,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,WorkCodingJournal,ApiCall,ApiDeadline,ApiDiagnostics,PdfReadback,WorkInputSources,WorkDocumentTools,DocumentToolProtocol,DocumentAccess,Attachment,WorkFollowupContext}.kt -d "$OUT/lifecycle.jar"
for entry in WorkLifecycleChecks WorkRepositoryChecks; do
 java -cp "$OUT/lifecycle.jar:$CP:$SPARK_QA_PDF_CP" "dev.lumen.chat.${entry}Kt"
done
