#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")"
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d)"; trap 'rm -rf "$TEMP"' EXIT
SRC=../app/src/main/java/dev/lumen/chat
SOURCE=()
# Interim check can compile current production sources before the final Jar exists.
if [[ "${2:-}" == "--sources" ]]; then SOURCE=("$SRC"/{Api,Reasoning,ApiWireJson,NativeToolContract,ApiCall,ApiDeadline,ApiDiagnostics}.kt); fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
    "${SOURCE[@]}" jvm/WorkTransport140Critic.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.WorkTransport140CriticKt
