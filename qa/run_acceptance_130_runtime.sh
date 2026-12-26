#!/usr/bin/env bash
# Use the actual Android app.jar from the final compile when available.
# No live network/credentials. Filesystem stubs are compiled separately so
# actual weather resolver source can link against the real SDK in the app jar.
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark130-acceptance-runtime.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
if [[ $# -ge 1 ]]; then
  APP="$(realpath "$1")"
  test -s "$APP"
else
  APP="$TEMP/app.jar"
  sources=(GenerationState ModelToolProtocol ChatArtifact ArtifactStore DocumentStructure DirectToolIntent CalculatorSequence ModelCalculatorTool
    WeatherIntent CalculatorIntent NativeCalculator RouteIntent WebSearch DeepResearch ChatCapabilities WidgetProtocol
    Data Api Reasoning StudyPrompt WorkspaceRepository WorkRunner CodingWorkspace CodingToolProtocol CodingTerminal CodingJavaScript WorkHelperIntent WorkInternet WorkFollowupContext
    WorkHelperCardProjection WorkExecutionLease AgentWeather AgentWeatherActivity AgentWeatherJobService WeatherChatTool WeatherCityRanking SparkLocale
    DocumentVersions DocumentEditPolicy InlineWidgetMarkup DrawerSwipe ChatChromeSizing NativeMath DocumentPreview
    SparkSettingsControls SparkAccent AnswerSizePreview)
  files=(); for s in "${sources[@]}"; do files+=("$SRC/$s.kt"); done
  java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" "${files[@]}" -d "$APP"
fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$APP:$CP" -Xfriend-paths="$APP" \
 jvm/Acceptance130ChatChecks.kt jvm/Acceptance130TeamChecks.kt jvm/Acceptance130StorageChecks.kt jvm/Acceptance130DocumentChecks.kt jvm/Acceptance130UiChecks.kt \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt -d "$TEMP/checks.jar"
for suite in Acceptance130ChatChecks Acceptance130TeamChecks Acceptance130StorageChecks Acceptance130UiChecks; do
  java -cp "$TEMP/checks.jar:$APP:$CP" "dev.lumen.chat.${suite}Kt"
done
java -cp "$TEMP/checks.jar:$APP:$CP" dev.lumen.chat.Acceptance130DocumentChecksKt "${2:-$TEMP/document-output}"
