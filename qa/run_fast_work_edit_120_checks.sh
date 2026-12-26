#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-fastdoc120.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/FastWorkAndEdit120Checks.kt \
 "$SRC"/{Data,WorkspaceRepository,ArtifactStore,DocumentStructure,ChatArtifact,WorkRunner,WorkHelperIntent,WorkInternet,DirectToolIntent,CalculatorSequence,CalculatorIntent,NativeCalculator,WeatherIntent,RouteIntent,Api,Reasoning,DocumentEditPolicy,DocumentVersions,CodingWorkspace,CodingToolProtocol,CodingTerminal,CodingJavaScript,SparkHarnessInstructions,ConfirmedFileCommit,WorkCodingPolicy,ApiWireJson,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,WorkCodingJournal,ApiCall,ApiDeadline,ApiDiagnostics,PdfReadback,WorkInputSources,WorkDocumentTools,DocumentToolProtocol,DocumentAccess,Attachment,WorkFollowupContext}.kt -d "$OUT/fast.jar"
java -cp "$OUT/fast.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.FastWorkAndEdit120ChecksKt
