#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:?exact production app JAR required}")"
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-worker301.XXXXXX")"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
sources=()
if [[ "${SPARK_WORKER_OVERLAY:-0}" == 1 ]]; then
    sources+=(app/src/main/java/dev/lumen/chat/{GenerationWorkerStorage,ApiDiagnostics}.kt)
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
 "${sources[@]}" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/GenerationWorker301Checks.kt -d "$OUT/checks.jar"
sha256sum "$APP"
java -Xmx160m -cp "$OUT/checks.jar:$CP" dev.lumen.chat.GenerationWorker301ChecksKt
