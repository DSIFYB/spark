#!/usr/bin/env bash
# Production repository + file encoder; synthetic app-private root and JVM Android filesystem doubles.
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
 jvm/WorkRepositoryChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" "$SRC/WorkspaceRepository.kt" "$SRC/WorkFollowupContext.kt" "$SRC/WorkInputSources.kt" "$SRC/WorkDocumentTools.kt" "$SRC/DocumentToolProtocol.kt" "$SRC/DocumentAccess.kt" "$SRC/Attachment.kt" "$SRC/WorkCodingJournal.kt" "$SRC/CodingWorkspace.kt" "$SRC/ArtifactStore.kt" "$SRC/PdfReadback.kt" "$SRC/DocumentExportVerification.kt" "$SRC/DocumentStructure.kt" -d .tmp/work-repository.jar
java -cp ".tmp/work-repository.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar:$SPARK_QA_PDF_CP" dev.lumen.chat.WorkRepositoryChecksKt
