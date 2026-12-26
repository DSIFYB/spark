#!/usr/bin/env bash
# The exact Kotlin-generated iframe document is exercised in a local mobile Chromium viewport.
# This checks HTML behavior and sandboxing, not the Android WebView/native ScrollView runtime.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
K="$TOOLCHAIN/compiler"
mkdir -p .tmp/inline
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$K/stdlib.jar" \
  jvm/InlineWidgetChecks.kt ../app/src/main/java/dev/lumen/chat/InlineWidgetMarkup.kt \
  -d .tmp/inline.jar
java -cp ".tmp/inline.jar:$K/stdlib.jar" dev.lumen.chat.InlineWidgetChecksKt .tmp/inline
node inline_widget_browser.cjs
