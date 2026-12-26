#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; K="$T/compiler"; SDK="$T/sdk/android-35/android.jar"
OUT=qa/.tmp/math-table; mkdir -p "$OUT"
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$K/stdlib.jar:$SDK" qa/jvm/MathTableChecks.kt app/src/main/java/dev/lumen/chat/MathRender.kt app/src/main/java/dev/lumen/chat/NativeMath.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$K/stdlib.jar:$SDK" dev.lumen.chat.MathTableChecksKt "$OUT"
node qa/math_table_browser.cjs
