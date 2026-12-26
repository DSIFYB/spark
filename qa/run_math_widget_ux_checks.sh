#!/usr/bin/env bash
# Production Kotlin + real SDK signatures + synthetic fixtures in a private temp dir.
# No Android runtime, Chromium layout, native JNI execution or network required.
set -euo pipefail
cd "$(dirname "$0")"
T="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
K="$T/compiler"; SDK="$T/sdk/android-35/android.jar"; JSON="$T/api-test-json.jar"
S=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-math-widget-ux.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$K/stdlib.jar:$SDK:$JSON"
java -Xmx1g -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -cp "$CP" -d "$OUT/checks.jar" \
  "$S"/{SparkLocale,InlineWidgets,InlineWidgetMarkup,StreamPresentation,WidgetProtocol,MarkdownTables,MarkdownTableView,SparkDateSeries,MathRender,NativeMath,CalculatorSequence,CalculatorIntent,NativeCalculator,Data,ConfirmedFileCommit,ChatStatePolicy,PartialGenerationJournal}.kt \
  jvm/{InlineWidgetChecks,OldCircleWidgetCheck,StreamPresentationChecks,MarkdownTableChecks,MathChecks,MathTableChecks,CalculatorSequenceChecks}.kt
echo 'PASS Android SDK 35 compilation of widget host, native tables, fallback math and calculator'
python3 inline_regression_fixture.py "$OUT"
run(){ local class="$1";shift;java -cp "$OUT/checks.jar:$CP" "dev.lumen.chat.${class}Kt" "$@"; }
run InlineWidgetChecks "$OUT"
run OldCircleWidgetCheck "$OUT/circle.html" "$OUT/old-circle-wrapper.html"
run StreamPresentationChecks "$OUT/circle.html"
run MarkdownTableChecks
run MathChecks "$OUT"
(cd ..; run MathTableChecks "$OUT")
run CalculatorSequenceChecks
LUMEN_MATH_FIXTURES="$OUT" node math_assets_test.cjs
node inline_widget_vm_checks.cjs "$OUT/overlap.html" "$OUT/quotes.html" "$S/InlineWidgets.kt"
