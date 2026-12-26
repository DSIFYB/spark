#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-$PWD/../../spark-toolchain}"
BASE="$(realpath "$1")"
KXML="${LUMEN_KXML_JAR:-/tmp/spark-refactor-kxml2-2.3.0.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$KXML:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$T/sdk/android-35/android.jar"
python3 docs_access_fixtures.py "$TMP/fixtures"
APP="$BASE"; FRIEND="$BASE"
if [[ "${2:-exact}" == --source ]]; then
    java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$BASE:$CP" -Xfriend-paths="$BASE" "$SRC"/{Attachment,DocumentAccess,DocumentToolProtocol,WorkInputSources,WorkspaceRepository,WorkRunner,WorkService,WorkDocumentTools,WorkInternet,WorkFollowupContext}.kt -d "$TMP/overlay.jar"
    APP="$TMP/overlay.jar:$BASE"; FRIEND="$TMP/overlay.jar,$BASE"
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$FRIEND" jvm/android/{Context,Cursor,Uri,Xml,AtomicFile}.kt refactor-critic/{PdfGeometryCritic,PdfAssetLoaderCritic,PdfLogStub}.kt jvm/work_document_access_checks.kt -d "$TMP/checks.jar"
java -Dcritic.pdfassets="$T/pdf/extracted/assets" -cp "$TMP/checks.jar:$APP:$CP" dev.lumen.chat.Work_document_access_checksKt "$TMP/fixtures"
