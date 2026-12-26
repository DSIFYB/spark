#!/usr/bin/env bash
# Production GenerationRunner + WeatherChatTool.resolve/rank using fixture geocode and forecast.
# Android SDK only for compilation; no Android runtime or external network.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
S=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" \
 jvm/BuzulukGenerationChecks.kt "$S"/{GenerationState,ChatArtifact,ArtifactStore,DocumentStructure,DirectToolIntent,WeatherIntent,CalculatorIntent,CalculatorSequence,ModelCalculatorTool,NativeCalculator,RouteIntent,WebSearch,DeepResearch,ChatCapabilities,WidgetProtocol,Data,Api,Reasoning,AgentWeather,AgentWeatherActivity,AgentWeatherJobService,WeatherCityRanking,WeatherChatTool,SparkHarnessInstructions,ApiWireJson,ConfirmedFileCommit,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,GenerationPartialBuffer,ApiDeadline,ApiCall,ApiDiagnostics,PdfReadback,DocumentTurnScope,DocumentToolProtocol,DocumentAccess,Attachment}.kt -d .tmp/buzuluk-generation.jar
java -cp ".tmp/buzuluk-generation.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.BuzulukGenerationChecksKt
