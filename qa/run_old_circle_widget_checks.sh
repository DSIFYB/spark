#!/usr/bin/env bash
# Independent old-circle sandbox/intrinsic-size/touch test (browser, not Android).
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=qa/.tmp/long-equation; mkdir -p "$OUT"
python3 qa/long_math_regression_fixture.py "$OUT"
K="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}/compiler"
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$K/stdlib.jar" qa/jvm/OldCircleWidgetCheck.kt app/src/main/java/dev/lumen/chat/InlineWidgetMarkup.kt -d "$OUT/old-circle.jar"
java -cp "$OUT/old-circle.jar:$K/stdlib.jar" dev.lumen.chat.OldCircleWidgetCheckKt "$OUT/circle.html" "$OUT/old-circle-wrapper.html"
node qa/old_circle_widget_browser.cjs
