#!/usr/bin/env bash
# Compile-only unless --live is explicit; user credential via stdin.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
P="$(cd "$H/../../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$P/../spark-toolchain}")"
BASE="$(realpath "${1:-$P/../spark_302/out/work/app.jar}")"
OVERLAY="$(realpath "${2:-/tmp/spark-live-total-final.jar}")"
OUT="${SPARK_MULTIHIGH_COMPILE_OUT:-/tmp/spark-multihigh-compiled}"
mkdir -p "$OUT"
CP="$OVERLAY:$BASE:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$P"/vendor/*.jar)"
sha256sum "$BASE" "$OVERLAY"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$BASE,$OVERLAY" -classpath "$CP" \
"$P"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$P"/qa/live/host/{HostXml,SmokeAdapters}.kt "$H"/{HostSystemClock,MultiHighRunner}.kt -d "$OUT/multihigh.jar"
echo "COMPILE_OK output=$OUT/multihigh.jar"
[[ "${3:---compile-only}" == "--live" ]] || exit 0
exec java -Xmx256m -cp "$OUT/multihigh.jar:$CP" dev.lumen.chat.MultiHighRunnerKt "${@:4}"
