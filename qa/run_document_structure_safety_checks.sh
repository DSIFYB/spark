#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark120-documents.XXXXXX")"
trap 'rm -rf -- "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" \
 jvm/ArtifactChecks.kt jvm/DocumentStructureSafetyChecks.kt jvm/ChatArtifactChecks.kt \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
 "$SRC"/{ArtifactStore,DocumentStructure,Data,ChatArtifact,ConfirmedFileCommit,DocumentExportVerification,ChatStatePolicy,PartialGenerationJournal,PdfReadback}.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.ArtifactChecksKt "$OUT"
python3 check_docx.py "$OUT/qa-unicode.docx"
java -cp "$OUT/checks.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.DocumentStructureSafetyChecksKt
java -cp "$OUT/checks.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.ChatArtifactChecksKt
