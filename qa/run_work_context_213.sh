#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "$1")"
CP="$TC/compiler/stdlib.jar:$TC/sdk/android-35/android.jar:$TC/api-test-json.jar"
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark213-work-context.XXXXXX")";trap 'rm -rf "$TEMP"' EXIT
# Test production workspace and projection from the compiled release jar.
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
 jvm/WorkContext213Checks.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.WorkContext213ChecksKt
