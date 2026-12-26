#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")"
CP="$TC/compiler/stdlib.jar:$TC/sdk/android-35/android.jar:$TC/api-test-json.jar"
TEMP="$(mktemp -d)";trap 'rm -rf "$TEMP"' EXIT
SRC=../app/src/main/java/dev/lumen/chat
FILES=()
if [[ "${2:-}" != --compiled ]]; then FILES=("$SRC"/{CodingWorkspace,CodingTerminal,CodingJavaScript,CodingToolProtocol,WorkCodingPolicy,WorkCodingJournal}.kt); fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" "${FILES[@]}" jvm/CodingTerminal220Checks.kt jvm/CodingTerminal140Checks.kt jvm/CodingTerminal142Checks.kt -d "$TEMP/checks.jar"
for test in CodingTerminal220ChecksKt CodingTerminal140ChecksKt CodingTerminal142ChecksKt; do java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.$test; done
