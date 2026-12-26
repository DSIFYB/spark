#!/usr/bin/env bash
# Compile-only default. Explicit --live reads authorized key from stdin.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
P="$(cd "$H/../../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$P/../spark-toolchain}")"
BASE="$(realpath "${1:-$P/../spark_302/out/work/app.jar}")"
OVERLAY="$(realpath "${2:-/tmp/spark-live-total-final.jar}")"
OUT="${SPARK_LATENCY_COMPILE_OUT:-/tmp/spark-max-latency-compiled}"
mkdir -p "$OUT"
CP="$OVERLAY:$BASE:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$P"/vendor/*.jar)"
sha256sum "$BASE" "$OVERLAY"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$BASE,$OVERLAY" -classpath "$CP" \
"$H/MaxLatencyPair.kt" -d "$OUT/pair.jar"
echo "COMPILE_OK output=$OUT/pair.jar"
[[ "${3:---compile-only}" == "--live" ]] || exit 0
exec java -Xmx128m -cp "$OUT/pair.jar:$CP" dev.lumen.chat.MaxLatencyPairKt
