#!/usr/bin/env bash
# Actual runner, OpenAI and keyless MCP wire (synthetic HTTP connections only).
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-search-planner-wire.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 \
 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" \
 jvm/SearchPlannerWireChecks.kt jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
 "$SRC"/{GenerationState,ChatArtifact,ArtifactStore,DocumentStructure,DirectToolIntent,CalculatorSequence,ModelCalculatorTool,WeatherIntent,CalculatorIntent,NativeCalculator,RouteIntent,WebSearch,DeepResearch,ChatCapabilities,WidgetProtocol,Data,Api,Reasoning,StudyPrompt,WorkspaceRepository,WorkRunner,WorkHelperIntent,WorkInternet,CodingWorkspace,CodingToolProtocol,CodingTerminal,CodingJavaScript,SparkHarnessInstructions,ApiWireJson,ConfirmedFileCommit,NativeToolContract,WorkCodingPolicy,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,GenerationPartialBuffer,ApiDeadline,ApiCall,ApiDiagnostics,WorkCodingJournal,PdfReadback,DocumentTurnScope,DocumentToolProtocol,WorkInputSources,WorkDocumentTools,DocumentAccess,Attachment,WorkFollowupContext}.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.SearchPlannerWireChecksKt
