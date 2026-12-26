#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"; CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" qa/jvm/WeatherRepeat201Checks.kt -d "$T/checks.jar"
java -cp "$T/checks.jar:$APP:$CP" dev.lumen.chat.WeatherRepeat201ChecksKt
