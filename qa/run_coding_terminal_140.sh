#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")"; CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d)"; trap 'rm -rf "$TEMP"' EXIT
SRC=../app/src/main/java/dev/lumen/chat
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" "$SRC"/{CodingWorkspace,CodingTerminal,CodingJavaScript}.kt jvm/CodingTerminal140Checks.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.CodingTerminal140ChecksKt
