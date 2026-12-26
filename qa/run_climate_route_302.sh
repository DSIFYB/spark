#!/usr/bin/env bash
set -euo pipefail
APP="$(realpath "${1:?compiled release app.jar required}")"
cd "$(dirname "$0")"
T="$(realpath "${LUMEN_TOOLCHAIN:-../../spark-toolchain}")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
SOURCES=()
if [[ "${3:-}" == --overlay ]];then
  for name in GenerationState ModelCalculatorTool ModelToolProtocol ApiDiagnostics;do SOURCES+=("../app/src/main/java/dev/lumen/chat/$name.kt");done
fi
java -XX:ActiveProcessorCount=2 -XX:-UsePerfData -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" jvm/ClimateRoute302Checks.kt "${SOURCES[@]}" -d "$OUT/test.jar"
java -cp "$OUT/test.jar:$CP" dev.lumen.chat.ClimateRoute302ChecksKt "${2:-candidate}"
