#!/usr/bin/env bash
# Identical real DOCX bytes and synthetic inputs against exact product JARs.
set -euo pipefail
A=$(realpath "${1:?exact 3.7.1 JAR}")
B="${2:?exact 3.8.0 JAR or --baseline-only}"
R=$(realpath -m "${3:?output directory}")
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p "$R"
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
sha256sum "$A"
# Compile only test/host classes, never production sources.
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$A" -classpath "$A:$CP" \
 qa/jvm/DocumentBoundary380Checks.kt qa/jvm/DocumentVersionChecks.kt qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/live/host/{HostXml,SmokeAdapters}.kt qa/live/stress/HostSystemClock.kt qa/refactor-critic/{PdfGeometryCritic,PdfAssetLoaderCritic,PdfLogStub}.kt -d "$R/tests.jar"
run(){ java -Xmx384m -Dcritic.pdfassets="$T/pdf/extracted/assets" -cp "$R/tests.jar:$1:$CP" dev.lumen.chat.DocumentBoundary380ChecksKt "$2" "$R/long-boundary.docx"; }
run "$A" prepare
sha256sum "$R/long-boundary.docx" "$R/page-boundary.pdf" >"$R/input.sha256"
run "$A" baseline
sha256sum --quiet -c "$R/input.sha256"
if [[ "$B" != --baseline-only ]]; then
 B=$(realpath "$B");sha256sum "$B";run "$B" candidate
 sha256sum --quiet -c "$R/input.sha256"
 java -Xmx384m -cp "$R/tests.jar:$B:$CP" dev.lumen.chat.DocumentVersionChecksKt
fi
