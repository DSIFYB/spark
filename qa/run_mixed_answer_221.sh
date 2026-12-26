#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
CP="$APP:$T/compiler/stdlib.jar:$T/sdk/android-35/android.jar"
TEMP="$(mktemp -d)";trap 'rm -rf "$TEMP"' EXIT
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
qa/jvm/MixedAnswer221Checks.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$CP" dev.lumen.chat.MixedAnswer221ChecksKt
