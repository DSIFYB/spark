#!/usr/bin/env bash
# Existing Spark host geometry/assets/log bridges only; actual PDFBox parser untouched.
set -euo pipefail
H="$(cd "$(dirname "$0")"&&pwd)"; B="$(cd "$H/.."&&pwd)"
S="$(realpath "$B/../..")"; T="$(realpath "${LUMEN_TOOLCHAIN:-$S/../spark-toolchain}")"; OUT="${SPARK35_RUNNER_OUT:-/tmp/spark35-chat-runner}"
APP="$(realpath "${SPARK35_APP:-$S/out/work/app.jar}")"
bash "$H/run.sh" --compile-only
CP="$(cat "$OUT/classpath")"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" "$H"/pdf-host/*.kt -d "$OUT/pdf-host.jar"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$APP,$OUT/chat35.jar" -classpath "$OUT/pdf-host.jar:$CP" "$H/PdfReadPreflight.kt" -d "$OUT/pdf-proof.jar"
java -Xmx256m -Dcritic.pdfassets="$T/pdf/extracted/assets" -cp "$OUT/pdf-proof.jar:$OUT/pdf-host.jar:$CP" dev.lumen.chat.PdfReadPreflightKt "$B/fixtures/D04/archive-register.pdf"
