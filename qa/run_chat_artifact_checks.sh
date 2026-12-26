#!/usr/bin/env bash
# Host JVM real file encoder/ChatStore test. Android PDF and native SAF UI are separate.
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; C="$T/compiler"; JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"; AJ="$T/sdk/android-35/android.jar"; SRC=../app/src/main/java/dev/lumen/chat
SPARK_QA_PDF_CP="${T}/pdf/extracted/classes.jar:${T}/pdf/bcprov.jar:${T}/pdf/bcpkix.jar:${T}/pdf/bcutil.jar"
mkdir -p .tmp
java -cp "$C/*:$SPARK_QA_PDF_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar:$JSON:$AJ:$SPARK_QA_PDF_CP" \
 jvm/android/Context.kt jvm/android/Cursor.kt jvm/android/Uri.kt jvm/android/AtomicFile.kt \
 jvm/ChatArtifactChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" "$SRC/ChatArtifact.kt" "$SRC/ArtifactStore.kt" "$SRC/PdfReadback.kt" "$SRC/DocumentExportVerification.kt" "$SRC/DocumentStructure.kt" -d .tmp/chat-artifact.jar
java -cp ".tmp/chat-artifact.jar:$C/stdlib.jar:$JSON:$AJ:$SPARK_QA_PDF_CP" dev.lumen.chat.ChatArtifactChecksKt
