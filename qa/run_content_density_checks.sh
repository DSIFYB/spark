#!/usr/bin/env bash
# Actual production Android SDK compile + offline renderer/data policy fixtures.
set -euo pipefail
cd "$(dirname "$0")"
T="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
K="$T/compiler"; SDK="$T/sdk/android-35/android.jar"; CP="$K/stdlib.jar:$T/api-test-json.jar:$SDK"
S=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-content-ux.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -cp "$CP" -d "$OUT/checks.jar" \
  "$S"/{Data,Api,Reasoning,AgentWeather,AgentWeatherActivity,AgentWeatherJobService,WeatherIntent,WeatherCityRanking,WeatherChatTool,AgentRoute,RouteActivity,RouteIntent,RouteChatTool,RouteChatCardView,GeometryActivity,SkillActivity,SkillStore,SparkLocale,InlineWidgets,InlineWidgetMarkup,StreamPresentation,WidgetProtocol,MarkdownTables,MarkdownTableView,SparkDateSeries,MathRender,NativeMath,ConfirmedFileCommit,ApiWireJson,NativeToolContract,ChatStatePolicy,PartialGenerationJournal,ApiCall,ApiDeadline,ApiDiagnostics}.kt \
  jvm/{ContentDensityChecks,GeometryChecks,MarkdownTableChecks,MathChecks,MathTableChecks,InlineWidgetChecks,OldCircleWidgetCheck,StreamPresentationChecks,WeatherIntentChecks,RouteIntentChecks}.kt
echo 'PASS actual SDK 35 compilation of compact secondary views, data cards, skill editor, native table/geometry and widget host'
python3 inline_regression_fixture.py "$OUT"
run(){ local class="$1";shift;java -cp "$OUT/checks.jar:$CP" "dev.lumen.chat.${class}Kt" "$@"; }
run ContentDensityChecks
run GeometryChecks
run MarkdownTableChecks
run MathChecks "$OUT"
(cd ..; run MathTableChecks "$OUT")
run InlineWidgetChecks "$OUT"
run OldCircleWidgetCheck "$OUT/circle.html" "$OUT/old-circle-wrapper.html"
run StreamPresentationChecks "$OUT/circle.html"
run WeatherIntentChecks
run RouteIntentChecks
LUMEN_MATH_FIXTURES="$OUT" node math_assets_test.cjs
node inline_widget_vm_checks.cjs "$OUT/overlap.html" "$OUT/quotes.html" "$S/InlineWidgets.kt"
