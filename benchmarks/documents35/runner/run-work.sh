#!/usr/bin/env bash
# Explicit --live only; private key solely stdin; no provider call during preflight.
set -euo pipefail
H="$(cd "$(dirname "$0")"&&pwd)"
B="$(cd "$H/.."&&pwd)"; S="$(realpath "$B/../..")"
APP="$(realpath "${SPARK35_APP:-$S/out/work/app.jar}")"
T="$(realpath "${LUMEN_TOOLCHAIN:-$S/../spark-toolchain}")"; OUT="${SPARK35_RUNNER_OUT:-/tmp/spark35-chat-runner}"
bash "$H/run.sh" --compile-only
CP="$(cat "$OUT/classpath")"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$APP,$OUT/chat35.jar" -classpath "$CP" "$H/WorkDocs35.kt" -d "$OUT/work35.jar"
printf '%s' "$OUT/work35.jar:$CP" > "$OUT/work-classpath"
if [[ "${1:---compile-only}" == "--compile-only" ]];then exit;fi
[[ "$#" -ge 4 && ("$1" == "--preflight" || "$1" == "--live") ]]
ID="$2";MODE="$3";TARGET="$(realpath -m "$4")"
exec java -Xmx256m -Dspark.qa.root="$(dirname "$TARGET")" -cp "$OUT/work35.jar:$CP" dev.lumen.chat.WorkDocs35Kt "$B" "$ID" "$MODE" "$TARGET" "$1" "${@:5}"
