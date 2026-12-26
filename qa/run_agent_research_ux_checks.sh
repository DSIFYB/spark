#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"; SRC=../app/src/main/java/dev/lumen/chat; OUT=.tmp/agent-ux
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
mkdir -p "$OUT"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" jvm/{ResearchRunnerChecks,AgentResearchUxChecks}.kt "$SRC"/{GenerationState,ChatArtifact,ArtifactStore,DocumentStructure,DirectToolIntent,CalculatorSequence,WeatherIntent,CalculatorIntent,NativeCalculator,RouteIntent,WebSearch,DeepResearch,ChatCapabilities,WidgetProtocol,Data,Api,Reasoning,ModelCalculatorTool,SparkHarnessInstructions,ApiWireJson,ConfirmedFileCommit,NativeToolContract,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,GenerationPartialBuffer,ApiDeadline,ApiCall,ApiDiagnostics,PdfReadback,DocumentTurnScope,DocumentToolProtocol,DocumentAccess,Attachment}.kt -d "$OUT/research-final.jar"
for cls in ResearchRunnerChecks AgentResearchUxChecks; do java -cp "$OUT/research-final.jar:$TC/compiler/stdlib.jar:$JSON:$SPARK_QA_PDF_CP" dev.lumen.chat.${cls}Kt; done
