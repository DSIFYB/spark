#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:?JAR required}")"; OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar"
SOURCES=()
if [[ "${2:-}" == --overlay ]];then SOURCES=(app/src/main/java/dev/lumen/chat/ChatArtifact.kt);fi
java -XX:ActiveProcessorCount=2 -XX:-UsePerfData -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" qa/jvm/CompoundArtifactIntentChecks.kt "${SOURCES[@]}" -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.CompoundArtifactIntentChecksKt
