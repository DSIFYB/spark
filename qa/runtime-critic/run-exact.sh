#!/usr/bin/env bash
# Independent test probes against the *exact* production JAR, no source overlay.
set -euo pipefail
critic="$(cd "$(dirname "$0")" && pwd)"; lab="$(cd "$critic/../.." && pwd)"
app="$(realpath "${1:-$lab/out/work/app.jar}")"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$lab/../spark-toolchain}")"
native="$(realpath "${2:?pass a directory containing the host test libspark_quickjs_jni.so}")"
expected="${3:-$(sha256sum "$app" | cut -d' ' -f1)}"
export LUMEN_TOOLCHAIN="$toolchain"
cp="$app:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$toolchain/sdk/android-35/android.jar:$(printf '%s:' "$lab"/vendor/*.jar)"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
   -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" -d "$work/critics.jar" \
   "$lab"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$critic"/Runtime{Console,Browser,AgentBrowser,WorkBrowser}Critic.kt
run(){ java -Djava.library.path="$native" -cp "$work/critics.jar:$cp" "dev.lumen.chat.$1" "${@:2}"; }
fail=0
check(){ "$@" || { printf 'FAIL %s\n' "$*"; fail=$((fail+1)); }; }
check run RuntimeConsoleCriticKt
check run RuntimeBrowserCriticKt "${SPARK_CRITIC_WEB_CORPUS:--}" "${SPARK_CRITIC_LIVE:-}"
check run RuntimeAgentBrowserCriticKt
check run RuntimeWorkBrowserCriticKt
check bash "$lab/qa/run_coding_terminal_220.sh" "$app" --compiled
check bash "$lab/qa/run_search_evidence_221.sh" "$app"
check bash "$lab/qa/run_spark_api_polish.sh" "$app"
check bash "$lab/qa/run_work_turn_240.sh" "$app"
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
printf 'Exact runtime failures: %s\n' "$fail"
((fail==0))
