#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")";JSON="$TC/api-test-json.jar"; CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d)";trap 'rm -rf "$TEMP"' EXIT
SRC=../app/src/main/java/dev/lumen/chat
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 \
 -classpath "$APP:$CP" -Xfriend-paths="$APP" "$SRC"/{CodingWorkspace,CodingToolProtocol,WorkCodingPolicy,WorkCodingJournal}.kt jvm/CodingWorkspace140Checks.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.CodingWorkspace140ChecksKt
