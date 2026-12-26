#!/usr/bin/env bash
# Independent QA on the exact Samsung long equation; JVM parser + browser layout, not Android WebView.
set -euo pipefail
cd "$(dirname "$0")/.."
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; K="$T/compiler"; SDK="$T/sdk/android-35/android.jar"
OUT=qa/.tmp/long-equation; mkdir -p "$OUT"
python3 qa/long_math_regression_fixture.py "$OUT"
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$K/stdlib.jar:$SDK" qa/jvm/LongEquationChecks.kt app/src/main/java/dev/lumen/chat/MathRender.kt app/src/main/java/dev/lumen/chat/NativeMath.kt -d "$OUT/long-equation.jar"
java -cp "$OUT/long-equation.jar:$K/stdlib.jar:$SDK" dev.lumen.chat.LongEquationChecksKt "$OUT/long-equation.md" "$OUT"
node qa/long_equation_browser.cjs
