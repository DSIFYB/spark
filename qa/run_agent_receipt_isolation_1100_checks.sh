#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-receipt1100.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/AgentReceiptIsolation1100Checks.kt \
 "$SRC"/{GenerationState,ChatArtifact,ArtifactStore,DocumentStructure,DirectToolIntent,CalculatorSequence,ModelCalculatorTool,WeatherIntent,CalculatorIntent,NativeCalculator,RouteIntent,WebSearch,DeepResearch,ChatCapabilities,WidgetProtocol,Data,Api,Reasoning,StudyPrompt,SparkHarnessInstructions,ApiWireJson,ConfirmedFileCommit,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,GenerationPartialBuffer,ApiDeadline,ApiCall,ApiDiagnostics,PdfReadback,DocumentTurnScope,DocumentToolProtocol,DocumentAccess,Attachment}.kt -d "$OUT/receipt.jar"
java -cp "$OUT/receipt.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.AgentReceiptIsolation1100ChecksKt
