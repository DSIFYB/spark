#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-$PWD/../../spark-toolchain}"
BASE="${SPARK_DOCUMENT_BASELINE:-$PWD/../../spark_refactor_audit/out/work/app.jar}"
KXML="${LUMEN_KXML_JAR:-/tmp/spark-refactor-kxml2-2.3.0.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-arch-attachment.XXXXXX")";trap 'rm -rf -- "$TMP"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$KXML:$T/sdk/android-35/android.jar"
case "${1:-patched}" in
 baseline) SOURCES=();;
 exact) SOURCES=(jvm/{AttachmentChecks,refactor_documents_attachment_checks}.kt);;
 patched) SOURCES=("$SRC/Attachment.kt" jvm/{AttachmentChecks,refactor_documents_attachment_checks}.kt);;
 *) exit 2;;
esac
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$BASE:$CP" -Xfriend-paths="$BASE" jvm/android/{Context,Cursor,Uri,Xml,AtomicFile}.kt jvm/arch_documents_attachment.kt "${SOURCES[@]}" -d "$TMP/checks.jar"
java -cp "$TMP/checks.jar:$BASE:$CP" dev.lumen.chat.Arch_documents_attachmentKt "$TMP/fixtures"
if [[ "${1:-patched}" != baseline ]]; then
 python3 make_fixtures.py "$TMP/existing-fixtures"
 java -Djava.io.tmpdir="$TMP" -cp "$TMP/checks.jar:$BASE:$CP" dev.lumen.chat.AttachmentChecksKt "$TMP/existing-fixtures"
 java -cp "$TMP/checks.jar:$BASE:$CP" dev.lumen.chat.Refactor_documents_attachment_checksKt "$TMP/prior-fixtures"
fi
