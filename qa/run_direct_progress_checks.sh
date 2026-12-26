#!/usr/bin/env bash
# Production direct-tool intent + GenerationRunner/ChatStore; no network or private data.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 \
 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" \
 jvm/android/Context.kt jvm/android/Cursor.kt jvm/android/Uri.kt jvm/android/AtomicFile.kt \
 jvm/WeatherCardChecks.kt jvm/DirectToolGenerationChecks.kt jvm/ProgressTruthChecks.kt jvm/ArtifactGenerationChecks.kt jvm/CalculatorDirectGenerationChecks.kt "$SRC/GenerationState.kt" "$SRC/DocumentTurnScope.kt" "$SRC/DocumentToolProtocol.kt" "$SRC/DocumentAccess.kt" "$SRC/Attachment.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/GenerationPartialBuffer.kt" "$SRC/SparkHarnessInstructions.kt" "$SRC/ChatArtifact.kt" "$SRC/ArtifactStore.kt" "$SRC/PdfReadback.kt" "$SRC/DocumentExportVerification.kt" "$SRC/DocumentStructure.kt" "$SRC/DirectToolIntent.kt" "$SRC/CalculatorSequence.kt" "$SRC/ModelCalculatorTool.kt" "$SRC/WeatherIntent.kt" "$SRC/CalculatorIntent.kt" "$SRC/NativeCalculator.kt" "$SRC/RouteIntent.kt" \
 "$SRC/WebSearch.kt" "$SRC/ApiDeadline.kt" "$SRC/ApiCall.kt" "$SRC/ApiDiagnostics.kt" "$SRC/ApiWireJson.kt" "$SRC/DeepResearch.kt" "$SRC/ChatCapabilities.kt" "$SRC/WidgetProtocol.kt" "$SRC/Data.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" "$SRC/Api.kt" "$SRC/NativeToolContract.kt" "$SRC/Reasoning.kt" -d .tmp/direct-tool-generation.jar
java -cp ".tmp/direct-tool-generation.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.DirectToolGenerationChecksKt
java -cp ".tmp/direct-tool-generation.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.WeatherCardChecksKt
java -cp ".tmp/direct-tool-generation.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.ProgressTruthChecksKt
java -cp ".tmp/direct-tool-generation.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.ArtifactGenerationChecksKt

java -cp ".tmp/direct-tool-generation.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.CalculatorDirectGenerationChecksKt
