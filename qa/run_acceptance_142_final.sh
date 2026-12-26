#!/usr/bin/env bash
# All focused release gates compile against the exact frozen production app.jar.
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")";JSON="$TC/api-test-json.jar"; CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark142-final.XXXXXX")";trap 'rm -rf "$TEMP"' EXIT
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
 jvm/{CodingTerminal142Checks,WorkCoding142WebChecks,WorkResult142Checks,WorkFileDelivery142Checks,WorkCoding140Checks}.kt \
 -d "$TEMP/checks.jar"
for suite in CodingTerminal142Checks WorkCoding142WebChecks WorkResult142Checks WorkCoding140Checks; do
  java -cp "$TEMP/checks.jar:$APP:$CP" "dev.lumen.chat.${suite}Kt"
done
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.WorkFileDelivery142ChecksKt "$2"
