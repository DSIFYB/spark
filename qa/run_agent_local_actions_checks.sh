#!/usr/bin/env bash
# Exact user command parser, real runner, pure mutation seam; synthetic data only.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-agent-actions.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" \
 jvm/AgentLocalActionChecks.kt "$SRC"/{AgentActionLogic,GenerationState,ChatArtifact,ArtifactStore,DocumentStructure,DirectToolIntent,CalculatorSequence,ModelCalculatorTool,WeatherIntent,CalculatorIntent,NativeCalculator,RouteIntent,WebSearch,DeepResearch,ChatCapabilities,WidgetProtocol,Data,Api,Reasoning,AgentWeather,AgentWeatherActivity,AgentWeatherJobService,WeatherChatTool,WeatherCityRanking,SparkHarnessInstructions,ApiWireJson,ConfirmedFileCommit,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,GenerationPartialBuffer,ApiDeadline,ApiCall,ApiDiagnostics,PdfReadback,DocumentTurnScope,DocumentToolProtocol,DocumentAccess,Attachment}.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.AgentLocalActionChecksKt
