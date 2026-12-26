#!/usr/bin/env bash
# Compile-only by default; live invocation must explicitly provide worker + QA output dir.
set -euo pipefail
H="$(cd "$(dirname "$0")" && pwd)"
P="$(cd "$H/../../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-$P/../spark-toolchain}")"
BASE="$(realpath "${1:-$P/../spark_302/out/work/app.jar}")"
OVERLAY="$(realpath "${2:-/tmp/spark-live-total-final.jar}")"
OUT="${SPARK_STRESS_COMPILE_OUT:-/tmp/spark-max-prototype-compiled}"
mkdir -p "$OUT"
CP="$OVERLAY:$BASE:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$P"/vendor/*.jar)"
sha256sum "$BASE" "$OVERLAY"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$BASE,$OVERLAY" -classpath "$CP" \
"$P"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$H"/{HostXml,SmokeAdapters,MaxPrototypeStress}.kt -d "$OUT/stress.jar"
echo "COMPILE_OK output=$OUT/stress.jar"
if [[ "${3:---compile-only}" == "--compile-only" ]];then exit 0;fi
[[ "$#" == 4 ]] || exit 2
exec java -Xmx192m -cp "$OUT/stress.jar:$CP" dev.lumen.chat.MaxPrototypeStressKt "$3" "$4"
