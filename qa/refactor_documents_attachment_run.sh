#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-$PWD/../../spark-toolchain}"
BASELINE="${SPARK_DOCUMENT_BASELINE:-$PWD/../../spark_micro_ui/out/work/app.jar}"
KXML="${LUMEN_KXML_JAR:-/tmp/spark-refactor-kxml2-2.3.0.jar}"
test -s "$KXML" || { printf 'Set LUMEN_KXML_JAR to the existing KXml2 2.3.0 JVM test dependency.\n' >&2; exit 2; }
TMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-refactor-attachment.XXXXXX")"
trap 'rm -rf -- "$TMP"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$KXML:$T/sdk/android-35/android.jar"
case "${1:-patched}" in
  baseline) SOURCES=();;
  exact) SOURCES=(jvm/AttachmentChecks.kt jvm/android/AtomicFile.kt);;
  patched) SOURCES=(../app/src/main/java/dev/lumen/chat/Attachment.kt jvm/AttachmentChecks.kt jvm/android/AtomicFile.kt);;
  *) printf 'Use baseline, exact or patched\n' >&2; exit 2;;
esac
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$BASELINE:$CP" -Xfriend-paths="$BASELINE" \
 jvm/android/{Context,Cursor,Uri,Xml}.kt jvm/refactor_documents_attachment_checks.kt "${SOURCES[@]}" -d "$TMP/checks.jar"
java -cp "$TMP/checks.jar:$BASELINE:$CP" dev.lumen.chat.Refactor_documents_attachment_checksKt "$TMP/fixtures"
if [[ "${1:-patched}" != baseline ]]; then
  python3 make_fixtures.py "$TMP/existing-fixtures"
  java -Djava.io.tmpdir="$TMP" -cp "$TMP/checks.jar:$BASELINE:$CP" \
    dev.lumen.chat.AttachmentChecksKt "$TMP/existing-fixtures"
fi
