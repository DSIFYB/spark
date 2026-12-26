#!/usr/bin/env bash
# Runs pure math parsing/page generation (using Android compile-time stub) and the bundled renderer.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
K="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk/android-35/android.jar"
mkdir -p .tmp/math
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 \
  -classpath "$K/stdlib.jar:$SDK" \
  jvm/MathChecks.kt ../app/src/main/java/dev/lumen/chat/MathRender.kt ../app/src/main/java/dev/lumen/chat/NativeMath.kt -d .tmp/math.jar
java -cp ".tmp/math.jar:$K/stdlib.jar:$SDK" dev.lumen.chat.MathChecksKt .tmp/math
node math_assets_test.cjs
