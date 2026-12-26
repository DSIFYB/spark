#!/usr/bin/env bash
# Exact app jar; individual group exit status is kept, independent of other groups.
set -u
cd "$(dirname "$0")/.."
P="$PWD"
BASE="$P/../spark_docs_polish/out/work/app.jar"
JAR="$P/out/work/app.jar"
export LUMEN_TOOLCHAIN="$P/../spark-toolchain"
export LUMEN_KXML_JAR="/tmp/spark-refactor-kxml2-2.3.0.jar"
mkdir -p "$P/qa/300-exact"
log="$P/qa/300-exact"
run() { name="$1"; shift; ( "$@" >"$log/$name.log" 2>&1; echo "$?" >"$log/$name.exit" ) & }
sha256sum "$JAR" >"$log/exact.sha256"
run alarm env SPARK_ALARM_PRODUCTION_JAR="$JAR" bash qa/run_alarm_recovery_300.sh
run web bash qa/run_runtime_public_page_checks.sh "$JAR"
run stream bash qa/runtime-critic/run-api-wire300.sh "$JAR" --measure
run coding bash qa/run_coding_terminal_diff_30.sh "$JAR"
run weather bash qa/run_weather_civil_300.sh "$JAR"
wait
run long-docs bash qa/run_long_docs30.sh "$BASE" "$JAR" /tmp/spark300-long-docs
run docs-regression bash qa/refactor-critic/run-doc282-critic.sh "$JAR"
run api-regression bash qa/run_spark_api_polish.sh "$JAR"
wait
failed=0
for f in "$log"/*.exit; do printf '%s: %s\n' "$(basename "$f" .exit)" "$(cat "$f")"; if [[ $(cat "$f") != 0 ]];then failed=1;fi; done
exit "$failed"
