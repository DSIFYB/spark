#!/usr/bin/env bash
set -u
cd "$(dirname "$0")/.."
P="$PWD"; JAR="$P/out/work/app.jar"; export LUMEN_TOOLCHAIN="$P/../spark-toolchain"
export LUMEN_KXML_JAR="/tmp/spark-refactor-kxml2-2.3.0.jar"
mkdir -p qa/301-exact
run() { name="$1"; shift; ( "$@" >"qa/301-exact/$name.log" 2>&1; echo "$?" >"qa/301-exact/$name.exit" ) & }
sha256sum "$JAR" >qa/301-exact/exact.sha256
run api bash qa/run_spark_api_polish.sh "$JAR"
run documents bash qa/refactor-critic/run-doc282-critic.sh "$JAR"
run web bash qa/run_runtime_public_page_checks.sh "$JAR"
wait
failed=0
for f in qa/301-exact/*.exit; do printf '%s: %s\n' "$(basename "$f" .exit)" "$(cat "$f")"; if [[ $(cat "$f") != 0 ]];then failed=1;fi; done
exit "$failed"
