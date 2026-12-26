#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-$PWD/../../spark-toolchain}"
SPARK_QA_PDF_CP="${T}/pdf/extracted/classes.jar:${T}/pdf/bcprov.jar:${T}/pdf/bcpkix.jar:${T}/pdf/bcutil.jar"
BASE="${SPARK_DOCUMENT_BASELINE:-$PWD/../../spark_refactor_audit/out/work/app.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-arch-documents.XXXXXX")";trap 'rm -rf -- "$TMP"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/pdf/extracted/classes.jar:$T/sdk/android-35/android.jar"
python3 arch_documents_fixtures.py "$TMP/fixtures"
case "${1:-patched}" in
 baseline) SOURCES=(jvm/arch_documents_baseline.kt); MAIN=Arch_documents_baselineKt;;
 exact) SOURCES=(jvm/arch_documents_checks.kt jvm/arch_documents_log.kt); MAIN=Arch_documents_checksKt;;
 patched) SOURCES=(jvm/arch_documents_checks.kt jvm/arch_documents_log.kt "$SRC"/{ArtifactStore,DocumentStructure,DocumentExportVerification,PdfReadback,ExportStaging}.kt); MAIN=Arch_documents_checksKt;;
 *) exit 2;;
esac
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$BASE:$CP:$SPARK_QA_PDF_CP" -Xfriend-paths="$BASE" jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "${SOURCES[@]}" -d "$TMP/checks.jar"
java -cp "$TMP/checks.jar:$BASE:$CP:$SPARK_QA_PDF_CP" "dev.lumen.chat.$MAIN" "$TMP/fixtures"
