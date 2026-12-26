#!/usr/bin/env bash
# Runner and real JVM document bytes with controlled search/model transport.
set -euo pipefail
cd "$(dirname "$0")/.."
APP=$(realpath "${1:-out/work/app.jar}")
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
C="$T/compiler"
OVERLAY=${SPARK_TEST_OVERLAY:-}
CP="${OVERLAY:+$OVERLAY:}$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
sha256sum "$APP"
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP${OVERLAY:+,$OVERLAY}" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/BatchResearchChecks.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.BatchResearchChecksKt
