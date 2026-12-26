#!/usr/bin/env bash
# Actual local version storage and DOCX writer with independent mock model stream.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-doc-versions.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
sources=(DocumentVersions DocumentEditPolicy GenerationState ModelToolProtocol ChatArtifact ArtifactStore DirectToolIntent CalculatorSequence ModelCalculatorTool WeatherIntent CalculatorIntent NativeCalculator RouteIntent WebSearch DeepResearch ChatCapabilities WidgetProtocol Data Api Reasoning StudyPrompt WorkspaceRepository WorkRunner CodingWorkspace CodingToolProtocol CodingTerminal CodingJavaScript WorkHelperIntent WorkInternet WorkFollowupContext WorkHelperCardProjection WorkExecutionLease SkillStore ChatInteractionPolicy)
# Structured local writer is shared with both generated artifacts and versions.
for f in "$SRC"/DocumentStructure*.kt "$SRC"/StructuredDocument*.kt; do
  [[ -f "$f" ]] && sources+=("$(basename "$f" .kt)") || true
done
paths=()
for f in "${sources[@]}"; do paths+=("$SRC/$f.kt"); done
CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
 jvm/android/{Context,Cursor,Uri,AtomicFile}.kt jvm/DocumentVersionChecks.kt "${paths[@]}" -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$CP" dev.lumen.chat.DocumentVersionChecksKt
