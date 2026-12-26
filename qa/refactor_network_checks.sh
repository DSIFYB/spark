#!/usr/bin/env bash
# JVM harness for the exact APK input JAR, or current network-source overlay.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"
APP="$(realpath "${1:?Usage: qa/refactor_network_checks.sh app.jar [--overlay]}")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"
CP="$APP:$C/stdlib.jar:$JSON:$T/sdk/android-35/android.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
sources=()
if [[ "${2:-}" == "--overlay" ]]; then
  sources+=(app/src/main/java/dev/lumen/chat/{Api,ApiWireJson,NativeToolContract,WebSearch,ModelToolProtocol}.kt)
elif [[ -n "${2:-}" ]]; then
  exit 2
fi
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/refactor_network_checks.kt "${sources[@]}" -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.Refactor_network_checksKt
