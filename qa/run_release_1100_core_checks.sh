#!/usr/bin/env bash
# Two isolated compiler passes avoid same-name fixture-private helper classes;
# no shared qa/.tmp, no credentials or real search endpoint. Root runs on frozen source.
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-1100-core.XXXXXX")"
trap 'rm -rf -- "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
testsA=(
 SearchPlannerWireChecks McpSearchChecks WebSearchProviderSettingsChecks
 SamsungLongWordChecks SamsungWorkLifecycleChecks WorkInternetChecks WorkDocumentChecks
 WorkRepositoryChecks WorkLifecycleChecks WorkRunnerChecks WorkAddendumChecks WorkFollowupChecks
 WorkHelperCardProjectionChecks WorkNaturalHelperStorageChecks
 WorkHelperStorageChecks WorkParallelHelperChecks WorkAutoOutputsChecks WorkReasoningProgressChecks
 WorkCalculatorChecks WorkLeaseChecks NavigationScopeChecks
 GenerationScopePassportChecks DirectToolGenerationChecks ModelCalculatorGenerationChecks
 CalculatorDirectGenerationChecks CalculatorChatValueChecks AgentMemoryChecks AgentStorageChecks
 SkillStoreChecks StudyPromptChecks ChatInteractionChecks AgentReceiptIsolation1100Checks WorkChainIsolation1100Checks
)
testsB=(ResearchRunnerChecks WorkNaturalHelperChecks ParallelGenerationChecks)
sources=(GenerationState ChatArtifact ArtifactStore DocumentStructure DirectToolIntent CalculatorSequence ModelCalculatorTool
 WeatherIntent CalculatorIntent NativeCalculator RouteIntent WebSearch DeepResearch ChatCapabilities WidgetProtocol
 Data Api Reasoning StudyPrompt WorkspaceRepository WorkRunner CodingWorkspace CodingToolProtocol CodingTerminal CodingJavaScript WorkHelperIntent WorkInternet WorkFollowupContext
 WorkHelperCardProjection WorkExecutionLease SkillStore ChatInteractionPolicy)
passed=0;failed=0
run_group(){
 local name="$1"; shift
 local files=() t s
 for t in "$@"; do files+=("jvm/$t.kt"); done
 for s in "${sources[@]}"; do files+=("$SRC/$s.kt"); done
 java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
  jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "${files[@]}" -d "$OUT/$name.jar"
 for t in "$@"; do
  printf '\n=== %s ===\n' "$t"
  if java -cp "$OUT/$name.jar:$CP" "dev.lumen.chat.${t}Kt"; then
    passed=$((passed+1)); echo "PASS suite: $t"
  else
    failed=$((failed+1)); echo "FAIL suite: $t"
  fi
 done
}
run_group A "${testsA[@]}"
run_group B "${testsB[@]}"
echo "CORE SUITES $passed passed / $failed failed (individual group counts above)"
(( failed == 0 ))
