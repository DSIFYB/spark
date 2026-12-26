#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "${1:?pass full compiled application jar}")"
NATIVE="$(realpath "${2:?pass directory of host library}")"
TEMP="$(mktemp -d)"
trap 'rm -rf "$TEMP"' EXIT
CP="$TC/compiler/stdlib.jar:$TC/sdk/android-35/android.jar:$TC/api-test-json.jar"
SRC=../app/src/main/java/dev/lumen/chat
FILES=()
if [[ "${3:-}" != --compiled ]]; then FILES=("$SRC"/{CodingTerminal,NativeQuickJs,QuickJsSandbox}.kt); fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
  "${FILES[@]}" jvm/QuickJsConsoleChecks.kt -d "$TEMP/checks.jar"
java -Djava.library.path="$NATIVE" -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.QuickJsConsoleChecksKt
