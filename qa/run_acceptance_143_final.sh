#!/usr/bin/env bash
# Focused new visual projection + real result regression against exact app.jar.
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")";JSON="$TC/api-test-json.jar"; CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark143-final.XXXXXX")";trap 'rm -rf "$TEMP"' EXIT
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
 jvm/{WorkAnswer143Checks,WorkResult142Checks,WorkFlat143Checks}.kt -d "$TEMP/checks.jar"
for suite in WorkAnswer143Checks WorkResult142Checks; do
  java -cp "$TEMP/checks.jar:$APP:$CP" "dev.lumen.chat.${suite}Kt"
done
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.WorkFlat143ChecksKt ../app/src/main/java/dev/lumen/chat/WorkActivity.kt
python3 ui_work_shared_143_checks.py
