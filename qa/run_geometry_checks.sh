#!/usr/bin/env bash
# Pure local figure geometry. Rendering and gestures require an actual Android run.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
K="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk/android-35/android.jar"
mkdir -p .tmp
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 \
  -classpath "$K/stdlib.jar:$SDK" \
  jvm/GeometryChecks.kt ../app/src/main/java/dev/lumen/chat/GeometryActivity.kt -d .tmp/geometry.jar
java -cp ".tmp/geometry.jar:$K/stdlib.jar:$SDK" dev.lumen.chat.GeometryChecksKt
