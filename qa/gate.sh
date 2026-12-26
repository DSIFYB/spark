#!/usr/bin/env bash
# One app.jar. No product code is compiled into the harness.
set -euo pipefail
set +x
export PYTHONDONTWRITEBYTECODE=1
umask 077
cd "$(dirname "$0")/.."
mode=${1:---preflight}
case "$mode" in --live|--preflight|--compile-only) ;; *) echo 'Usage: qa/gate.sh [--preflight|--live]' >&2; exit 2;; esac
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
BASE=$(realpath "${SPARK_GATE_BASE:-out/work/app.jar}")
OUT=${SPARK_GATE_OUT:-out/qa}
mkdir -p "$OUT"
R=$(mktemp -d "$(realpath "$OUT")/spark.XXXXXXXX")
echo "Run: $R"
L=qa/live
G=$L/acceptance
M=qa/micro-critic
(cd "$T" && sha256sum --quiet -c "$OLDPWD/toolchain-sha256.txt")
sha256sum --quiet -c "$G/inputs.sha256"
cp "$BASE" "$R/app.jar"
BASE="$R/app.jar"
CP="$BASE:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
QJS="${SPARK_QJS_HOST:-$R/qjs}"
[[ -x "$QJS" ]] || bash "$L/host/build-quickjs-host.sh" "$QJS"
sources=(qa/jvm/{ApiPhase302Checks,ApiDiagnostics210Checks,ChatQuotaChecks,ErrorBodyDeadlineChecks,AlarmRecovery300Checks,AgentAlarmChecks,WeatherCivilTime300Checks,ChatChromeSizingChecks,FilePresentationChecks,ToolSkillRepairChecks,ModelToolProtocol130Checks,ProviderSwitchChecks,ImageGeneration360Checks,ImagePresentation361Checks,VisualRouting362Checks,ClimateRoute302Checks,LongDocs30}.kt
 "$L/visual/VisualWrap.kt" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$L"/host/{HostXml,SmokeAdapters,HostSmokeSelfTest,LongReadback}.kt "$L/stress/HostSystemClock.kt"
 "$G/gate_code/diagnostic/CodingGateDiagnostic.kt" "$G/gate_tools/page_v3/GateToolsRunner.kt" "$G/gate_tools/page_v5/GateOracle.kt"
 "$G/gate_tools/page_v5/Replay.kt" "$G/gate_tools/page_v4/Replay.kt" "$G/gate_visual/GateVisualRunner.kt"
 "$L"/{blind_docs/BlindDocsRunner,format_docs/FormatDocsRunner,retrieval_docs/RetrievalDocsRunner}.kt
 "$M"/{WrapperProgressChecks,DocumentSchemaChecks,DsmlBarsChecks,DsmlRepromptChecks}.kt)
java -Xmx1500m -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$BASE" -classpath "$CP" "${sources[@]}" -d "$R/tests.jar"
CP="$R/tests.jar:$CP"
echo "$CP" > "$R/classpath"
java -version 2>"$R/versions"
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -version 2>>"$R/versions"
sha256sum "$BASE" "$R/tests.jar" "$QJS" "${sources[@]}" "$G"/gate_visual/*.py "$G"/*.py "$G"/inputs.sha256 "$L"/{blind_docs,format_docs,retrieval_docs/oracle_v4b}/score.py qa/gate.sh > "$R/frozen.sha256"
head -1 "$R/frozen.sha256"
run(){ local cls=$1; shift; java -Xmx384m -Dspark.qa.root="$R" -cp "$CP" "dev.lumen.chat.${cls}Kt" "$@"; }
[[ "$mode" != --compile-only ]] || exit 0
for test in ApiPhase302Checks ApiDiagnostics210Checks ChatQuotaChecks ErrorBodyDeadlineChecks AlarmRecovery300Checks AgentAlarmChecks WeatherCivilTime300Checks ChatChromeSizingChecks FilePresentationChecks ToolSkillRepairChecks ModelToolProtocol130Checks ProviderSwitchChecks ImageGeneration360Checks ImagePresentation361Checks VisualRouting362Checks ClimateRoute302Checks; do run "$test"; done
run HostSmokeSelfTest "$QJS"
run LongDocs30 "$R/document" candidate
run LongReadback "$R/document/long-science.docx"
mkdir "$R/replay"
cp "$G/replay/"*.widget.txt "$R/replay/"
run VisualWrap "$R/replay"
python3 "$G/gate_visual/browser_score.py" "$R/replay" --replay
run nasa.Replay
run nist.Replay
run wrapper.WrapperProgressChecks "$L/format_docs/fixtures" --final
run schema.DocumentSchemaChecks "$L/retrieval_docs/fixtures"
run bars.DsmlBarsChecks "$L/blind_docs/fixtures"
run reprompt.DsmlRepromptChecks "$L/format_docs/fixtures" "$G/replay/gate02-format.jsonl"
python3 "$L/retrieval_docs/oracle_v4b/score.py" --selftest
suite(){
 local prefix=$1
 shift
 run CodingGateDiagnostic "$G/gate_code/scenarios.json" "$QJS" "$R/$prefix-code" "$@" > "$R/$prefix-code.log"
 echo "Code completed ($prefix)"
 run BlindDocsRunner "$L/blind_docs/fixtures" "$R/$prefix-blind" "$@"
 run FormatDocsRunner "$L/format_docs/fixtures" "$R/$prefix-format" "$@"
 run RetrievalDocsRunner "$L/retrieval_docs/fixtures" "$R/$prefix-retrieval" "$@"
 run GateToolsRunner "$G/gate_tools/tasks.jsonl" "$R/$prefix-tools" 1 "$QJS" "$@"
 run visual.GateVisualRunner "$L/visual/visual-tasks.jsonl" "$R/$prefix-visual" high 1 "$QJS" "$@"
}
suite offline --preflight </dev/null
echo 'PASS offline preflight (no live score)'
[[ "$mode" == --live ]] || exit 0
# No automatic retries. Never store the key in argv, the environment or files.
IFS= read -rs key
[[ ${#key} -ge 8 ]]
run(){ local cls=$1; shift; sha256sum --quiet -c "$R/frozen.sha256"; sha256sum --quiet -c "$G/inputs.sha256"
 printf '%s\n' "$key" | java -Xmx384m -Dspark.qa.root="$R" -cp "$CP" "dev.lumen.chat.${cls}Kt" "$@"; }
printf '{"candidate_sha256":"%s","model":"deepseek-v4.1-flash-1214","effort":"high","prefix":"live"}\n' "$(sha256sum "$BASE" | cut -d" " -f1)" > "$R/live-run.json"
suite live --model=deepseek-v4.1-flash-1214
unset key
python3 "$L/blind_docs/score.py" "$R/live-blind" > "$R/live-blind/score.json"
python3 "$L/format_docs/score.py" "$R/live-format"
python3 "$L/retrieval_docs/oracle_v4b/score.py" "$R/live-retrieval"
python3 "$G/gate_visual/browser_score.py" "$R/live-visual"
sha256sum --quiet -c "$R/frozen.sha256"
printf '%s\n' '{"D01":false,"D03":false,"T01":false,"T02":false}' > "$R/manual.json"
python3 "$G/aggregate_gate.py" "$R/live" "$(sha256sum "$BASE" | cut -d' ' -f1)" "$R/manual.json" "$R/result.json"
