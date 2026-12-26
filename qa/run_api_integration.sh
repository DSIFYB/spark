#!/usr/bin/env bash
# JVM integration of production Api.kt against a loopback-only fake provider.
set -euo pipefail
APP=""
if [[ -n "${1:-}" ]]; then APP="$(realpath "$1")"; fi
cd "$(dirname "$0")"
TOOLCHAIN="$(realpath "${LUMEN_TOOLCHAIN:-../../spark-toolchain}")"
KOTLIN="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk"
JSON="${LUMEN_ORG_JSON_JAR:-$TOOLCHAIN/api-test-json.jar}"
mkdir -p .tmp
[[ -s "$JSON" ]] || { echo "Run bootstrap-cli.sh first" >&2; exit 1; }
SRC=../app/src/main/java/dev/lumen/chat
CP="$KOTLIN/stdlib.jar:$JSON"
if [[ -n "$APP" ]]; then
  CP="$APP:$CP:$SDK/android-35/android.jar"
  java -cp "$KOTLIN/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
    jvm/ApiLoopback.kt jvm/ReasoningLoopback.kt -d .tmp/api.jar
else
  java -cp "$KOTLIN/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$CP" \
    jvm/ApiLoopback.kt jvm/ReasoningLoopback.kt "$SRC/Api.kt" "$SRC/ApiCall.kt" "$SRC/ApiDeadline.kt" "$SRC/ApiDiagnostics.kt" "$SRC/ApiWireJson.kt" "$SRC/NativeToolContract.kt" "$SRC/Reasoning.kt" -d .tmp/api.jar
fi
log="$(mktemp "$PWD/.tmp/mock.XXXXXX")"
PYTHONDONTWRITEBYTECODE=1 python3 mock_provider.py --port 0 >"$log" &
server=$!
trap 'kill "$server" 2>/dev/null || true; rm -f "$log"' EXIT
for i in {1..100}; do
  [[ -s "$log" ]] && break
  kill -0 "$server" || exit 1
  sleep .05
done
export LUMEN_FIXTURE_PORT="$(sed -n 's|^Fixture: http://127\.0\.0\.1:\([0-9]*\)/v1$|\1|p' "$log")"
[[ "$LUMEN_FIXTURE_PORT" =~ ^[0-9]+$ ]]
java -cp ".tmp/api.jar:$CP" dev.lumen.chat.ApiLoopbackKt
java -cp ".tmp/api.jar:$CP" dev.lumen.chat.ReasoningLoopbackKt
