#!/usr/bin/env bash
set -euo pipefail
APP="$(realpath "$1")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
cd "$(dirname "$0")"
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d)"; trap 'rm -rf "$TEMP"' EXIT
sources=(jvm/CodingTerminalWc250Checks.kt)
if [[ "${WORK_UI_SOURCE_CHECK:-0}" == 1 ]]; then
    sources+=(../app/src/main/java/dev/lumen/chat/CodingTerminal.kt)
fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" "${sources[@]}" -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.CodingTerminalWc250ChecksKt
