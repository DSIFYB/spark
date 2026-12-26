#!/usr/bin/env bash
# Production Work runner and repository; synthetic provider. Actual DOCX/MD encoder.
# Android PdfDocument is substituted only at the injected writer seam for one fixture.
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
 jvm/AgentStorageChecks.kt jvm/WorkRepositoryChecks.kt jvm/WorkRunnerChecks.kt jvm/WorkAddendumChecks.kt jvm/WorkCalculatorChecks.kt jvm/WorkLeaseChecks.kt jvm/WorkAutoOutputsChecks.kt jvm/WorkParallelHelperChecks.kt jvm/WorkReasoningProgressChecks.kt \
 "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" "$SRC/WorkspaceRepository.kt" "$SRC/WorkFollowupContext.kt" "$SRC/WorkInputSources.kt" "$SRC/WorkDocumentTools.kt" "$SRC/DocumentToolProtocol.kt" "$SRC/DocumentAccess.kt" "$SRC/Attachment.kt" "$SRC/WorkCodingJournal.kt" "$SRC/CodingWorkspace.kt" "$SRC/CodingToolProtocol.kt" "$SRC/WorkCodingPolicy.kt" "$SRC/CodingTerminal.kt" "$SRC/CodingJavaScript.kt" "$SRC/ArtifactStore.kt" "$SRC/PdfReadback.kt" "$SRC/DocumentExportVerification.kt" "$SRC/DocumentStructure.kt" "$SRC/ChatArtifact.kt" "$SRC/WorkRunner.kt" "$SRC/SparkHarnessInstructions.kt" "$SRC/WorkHelperIntent.kt" "$SRC/Api.kt" "$SRC/ApiCall.kt" "$SRC/ApiDeadline.kt" "$SRC/ApiDiagnostics.kt" "$SRC/ApiWireJson.kt" "$SRC/NativeToolContract.kt" "$SRC/Reasoning.kt" "$SRC/WorkExecutionLease.kt" -d .tmp/work-reasoning-progress.jar
for entry in AgentStorageChecks WorkRepositoryChecks WorkRunnerChecks WorkAddendumChecks WorkCalculatorChecks WorkLeaseChecks WorkAutoOutputsChecks WorkParallelHelperChecks WorkReasoningProgressChecks; do
 java -cp ".tmp/work-reasoning-progress.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" "dev.lumen.chat.${entry}Kt"
done
