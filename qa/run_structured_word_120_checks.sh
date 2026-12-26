#!/usr/bin/env bash
set -euo pipefail
FIXTURE_DIR="$(realpath -m "${1:?Pass an empty output directory for synthetic DOCX fixtures}")"
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
SPARK_QA_PDF_CP="${TC}/pdf/extracted/classes.jar:${TC}/pdf/bcprov.jar:${TC}/pdf/bcpkix.jar:${TC}/pdf/bcutil.jar"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-structured-word120.XXXXXX")"
trap 'rm -rf -- "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP:$SPARK_QA_PDF_CP" \
 "$SRC"/{ArtifactStore,DocumentStructure,DocumentExportVerification,PdfReadback}.kt jvm/StructuredWord120Checks.kt -d "$OUT/word.jar"
java -cp "$OUT/word.jar:$CP:$SPARK_QA_PDF_CP" dev.lumen.chat.StructuredWord120ChecksKt "$FIXTURE_DIR"
"${CODEX_PRIMARY_RUNTIME_PYTHON:-python3}" inspect_structured_word_120.py "$FIXTURE_DIR"
