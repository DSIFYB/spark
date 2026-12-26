#!/usr/bin/env bash
# Independent acceptance of a frozen production JAR, never source overlays.
set -euo pipefail
cd "$(dirname "$0")/.."
app="$(realpath "$1")"; expected="$2"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
export LUMEN_TOOLCHAIN="$tc"
unset SPARK_TEST_OVERLAY WORK_UI_SOURCE_CHECK
c="$tc/compiler"; cp="$app:$c/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar"
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
printf '%s  %s\n' "$expected" "$app" | sha256sum -c; unzip -tq "$app"
# Record all outcomes rather than stop after a known obsolete expectation.
# An actual failure, including compile failure, still yields nonzero final status.
fail=0; gate=""
start(){ gate="$1"; echo "====== $gate"; }
check(){ local result=0; "$@" || result=$?; if [[ $result != 0 ]]; then echo "FAIL [$gate, rc=$result]: $*"; fail=$((fail+1)); fi; }
compile(){ local name="$1"; shift; java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" "$@" -d "$out/$name.jar"; }
run(){ java -cp "$out/$1.jar:$cp" "dev.lumen.chat.${2}Kt"; }
stubs=(qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt)
start 'Gate 1 · exact artifact, durable legacy state and scoped projects'
check compile project "${stubs[@]}" qa/jvm/ProjectChecks.kt
check run project ProjectChecks
check qa/run_spark260_prefs_checks.sh "$app"
start 'Gate 2 · responsive chrome, typography, navigation, actual source pathways'
check compile chrome qa/jvm/{SparkPolishCriticGeometry,SparkNavigationChecks,ChatChromeSizingChecks,SettingsResponsiveAcceptance,ChatMessagePresentation240Checks,SettingsControlChecks,BehaviorPreferencesChecks}.kt
for cls in SparkPolishCriticGeometry SparkNavigationChecks ChatChromeSizingChecks SettingsResponsiveAcceptance ChatMessagePresentation240Checks SettingsControlChecks BehaviorPreferencesChecks; do check run chrome "$cls"; done
check python3 qa/ui_polish_critic.py
check compile perf qa/jvm/SparkPerfSmokeChecks.kt
run_perf(){ run perf SparkPerfSmokeChecks | tee "$out/perf.log"; }
check run_perf
check diff -u <(grep '^FINGERPRINT' qa/PERF_SMOKE_260_BASELINE.log) <(grep '^FINGERPRINT' "$out/perf.log")
start 'Gate 3 · citation range/URL, protected literals and exact public evidence history'
check compile citation "${stubs[@]}" qa/jvm/{SparkPolishCitationCriticChecks,CitationBinding222Checks}.kt
check run citation SparkPolishCitationCriticChecks
check run citation CitationBinding222Checks
start 'Gate 4 · controlled API and search routing/partial evidence, no replay'
check compile api "${stubs[@]}" qa/jvm/{SparkApiPolishChecks,McpSearchChecks,ResearchRunnerChecks}.kt
for cls in SparkApiPolishChecks McpSearchChecks ResearchRunnerChecks; do check run api "$cls"; done
start 'Gate 5 · real Work files/terminal/clock and team'
check compile work "${stubs[@]}" qa/jvm/{WorkTurn240Checks,WorkResult142Checks,CodingPreview140Checks,WorkTeam230Checks,WorkClock140Checks,SparkPolishWorkHistoryCriticChecks,SparkPolishCodingCriticChecks,CodingTerminalWc250Checks}.kt
for cls in WorkTurn240Checks WorkResult142Checks CodingPreview140Checks WorkTeam230Checks WorkClock140Checks SparkPolishWorkHistoryCriticChecks SparkPolishCodingCriticChecks CodingTerminalWc250Checks; do check run work "$cls"; done
check bash qa/run_work_polish_checks.sh "$app"
start 'Gate 6 · prompts with bounded context and actual local calculation/tools'
check qa/run_spark220_harness_checks.sh "$app"
check qa/run_spark220_math_checks.sh "$app"
start 'Gate 7 · actual 11-page DOCX/edit, batch documents/rollback, viewport, SAF, mixed replies'
check qa/run_spark230_document_selection.sh "$app"
check qa/run_batch_research_224.sh "$app"
check compile docs "${stubs[@]}" qa/jvm/{DocumentPreviewViewport261Checks,ExportStaging261Checks,MixedAnswer221Checks,ArtifactChecks}.kt
for cls in DocumentPreviewViewport261Checks ExportStaging261Checks MixedAnswer221Checks; do check run docs "$cls"; done
check python3 qa/ui_document_viewport_261_checks.py
check python3 qa/ui_export_staging_261_checks.py
check python3 qa/ui_workspace_polish_261_checks.py
mkdir "$out/artifacts"
check java -cp "$out/docs.jar:$cp" dev.lumen.chat.ArtifactChecksKt "$out/artifacts"
check bash qa/run_word_heading_flow_261.sh "$app" "$expected"
start 'Gate 8 · independent actual runner tasks and storage/cancellation'
check compile parallel "${stubs[@]}" qa/jvm/ParallelGenerationChecks.kt
check run parallel ParallelGenerationChecks
start 'Gate 9 · local schedules and exact instruments, contextual timer isolation, mascot lifecycle'
check compile local "${stubs[@]}" qa/jvm/{SparkSignalInstrumentChecks,TimerContextPolishCriticChecks,MascotMotion260CriticChecks,WeatherCards221Checks,WeatherCardChecks,LocalToolPolishChecks}.kt
for cls in SparkSignalInstrumentChecks TimerContextPolishCriticChecks MascotMotion260CriticChecks WeatherCards221Checks WeatherCardChecks LocalToolPolishChecks; do check run local "$cls"; done
start 'Gate 10 · physical Samsung, Android UI/alarms/SAF and live provider NOT TESTED'
echo 'See ACCEPTANCE_POLISH_CRITIC_RU.md manual protocol; exact JAR checks are host/source only.'
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
printf 'Exact acceptance failures: %d\n' "$fail"
((fail==0))
