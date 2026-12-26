#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")";JSON="$TC/api-test-json.jar"; CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark142-result.XXXXXX")";trap 'rm -rf "$TEMP"' EXIT
# Compile the production projection against the exact APK jar to test integration with real workspace/terminal/receipt types.
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
 ../app/src/main/java/dev/lumen/chat/WorkResultProjection.kt jvm/WorkResult142Checks.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.WorkResult142ChecksKt
