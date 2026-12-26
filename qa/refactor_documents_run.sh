#!/usr/bin/env bash
# JVM, with real DOCX writer/inspection and Android Context filesystem shim only.
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-$PWD/../../spark-toolchain}"
BASELINE="${SPARK_DOCUMENT_BASELINE:-$PWD/../../spark_micro_ui/out/work/app.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-refactor-documents.XXXXXX")"
trap 'rm -rf -- "$TMP"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
MODE="${1:-patched}"
case "$MODE" in
  baseline) SOURCES=();;
  exact) SOURCES=(jvm/{ArtifactChecks,DocumentStructureSafetyChecks,ChatArtifactChecks,StructuredWord120Checks}.kt);;
  patched) SOURCES=("$SRC/ArtifactStore.kt" "$SRC/DocumentStructure.kt" "$SRC/DocumentExportVerification.kt"
    jvm/{ArtifactChecks,DocumentStructureSafetyChecks,ChatArtifactChecks,StructuredWord120Checks}.kt);;
  *) printf 'Use baseline, exact or patched\n' >&2; exit 2;;
esac
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$BASELINE:$CP" -Xfriend-paths="$BASELINE" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/refactor_documents_checks.kt \
 "${SOURCES[@]}" -d "$TMP/checks.jar"
java -cp "$TMP/checks.jar:$BASELINE:$CP" dev.lumen.chat.Refactor_documents_checksKt "$TMP/fixtures"
# Independent reader, if present; opens the actual production-generated OOXML.
if command -v pandoc >/dev/null; then
  pandoc --from=docx --to=plain "$TMP/fixtures/generated.docx" > "$TMP/readback.txt"
  grep -q 'Последняя страница' "$TMP/readback.txt"
  printf 'Independent Pandoc read reached the final page.\n'
fi
if [[ "$MODE" != baseline ]]; then
  for check in ArtifactChecks DocumentStructureSafetyChecks ChatArtifactChecks StructuredWord120Checks; do
    java -cp "$TMP/checks.jar:$BASELINE:$CP" "dev.lumen.chat.${check}Kt" "$TMP/fixtures"
  done
fi
if [[ "${SPARK_DOCUMENT_RENDER:-0}" == 1 ]]; then
  mkdir -p "$TMP/cache"
  XDG_CACHE_HOME="$TMP/cache" soffice -env:UserInstallation="file://$TMP/office-profile" --headless --convert-to pdf:writer_pdf_Export \
      --outdir "$TMP" "$TMP/fixtures/generated.docx"
  pages="$(LC_ALL=C pdfinfo "$TMP/generated.pdf" | awk '$1 == "Pages:" {print $2}')"
  test "$pages" = 2
  pdftotext -layout -f "$pages" "$TMP/generated.pdf" "$TMP/final-page.txt"
  grep -q 'Последняя страница' "$TMP/final-page.txt"
  printf 'Independent LibreOffice render: %s pages, final-page marker intact.\n' "$pages"
fi
