#!/usr/bin/env bash
# Real ChatStore/Work repository and GenerationRunner, synthetic private filesystem and mock search.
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
 jvm/android/Context.kt jvm/android/Cursor.kt jvm/android/Uri.kt jvm/android/AtomicFile.kt jvm/WebSearchProviderSettingsChecks.kt \
 "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" "$SRC/WorkspaceRepository.kt" "$SRC/WorkFollowupContext.kt" "$SRC/WorkInputSources.kt" "$SRC/WorkDocumentTools.kt" "$SRC/DocumentToolProtocol.kt" "$SRC/DocumentAccess.kt" "$SRC/Attachment.kt" "$SRC/WorkCodingJournal.kt" "$SRC/CodingWorkspace.kt" "$SRC/GenerationState.kt" "$SRC/DocumentTurnScope.kt" "$SRC/GenerationPartialBuffer.kt" "$SRC/SparkHarnessInstructions.kt" "$SRC/ChatArtifact.kt" "$SRC/ArtifactStore.kt" "$SRC/PdfReadback.kt" "$SRC/DocumentExportVerification.kt" "$SRC/DocumentStructure.kt" "$SRC/DirectToolIntent.kt" "$SRC/CalculatorSequence.kt" "$SRC/ModelCalculatorTool.kt" "$SRC/WeatherIntent.kt" "$SRC/CalculatorIntent.kt" "$SRC/NativeCalculator.kt" "$SRC/RouteIntent.kt" "$SRC/WebSearch.kt" "$SRC/ApiDeadline.kt" "$SRC/ApiCall.kt" "$SRC/ApiDiagnostics.kt" "$SRC/ApiWireJson.kt" "$SRC/DeepResearch.kt" "$SRC/ChatCapabilities.kt" "$SRC/WidgetProtocol.kt" "$SRC/Api.kt" "$SRC/NativeToolContract.kt" "$SRC/Reasoning.kt" -d .tmp/web-provider-settings.jar
java -cp ".tmp/web-provider-settings.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.WebSearchProviderSettingsChecksKt
python3 ui_web_provider_snapshot_checks.py
