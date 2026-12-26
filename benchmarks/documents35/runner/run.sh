#!/usr/bin/env bash
# Explicit --live only; private key solely stdin; no network during --preflight.
set -euo pipefail
H="$(cd "$(dirname "$0")"&&pwd)"
B="$(cd "$H/.."&&pwd)"
S="$(realpath "$B/../..")"
APP="$(realpath "${SPARK35_APP:-$S/out/work/app.jar}")"
T="$(realpath "${LUMEN_TOOLCHAIN:-$S/../spark-toolchain}")"
OUT="${SPARK35_RUNNER_OUT:-/tmp/spark35-chat-runner}"
mkdir -p "$OUT"
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:$(printf '%s:' "$S"/vendor/*.jar)"
sha256sum "$APP"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$APP" -classpath "$CP" "$S"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$S"/qa/live/host/{HostXml,SmokeAdapters}.kt "$S"/qa/live/stress/HostSystemClock.kt "$H"/ChatDocs35.kt -d "$OUT/chat35.jar"
printf '%s' "$OUT/chat35.jar:$CP" > "$OUT/classpath"
if [[ "${1:---compile-only}" == "--compile-only" ]];then exit;fi
[[ "$#" -ge 3 && ("$1" == "--preflight" || "$1" == "--live") ]]
ID="$2";TARGET="$(realpath -m "$3")"
exec java -Xmx256m -Dspark.qa.root="$(dirname "$TARGET")" -cp "$OUT/chat35.jar:$CP" dev.lumen.chat.ChatDocs35Kt "$B" "$ID" "$TARGET" "$1" "${@:4}"
