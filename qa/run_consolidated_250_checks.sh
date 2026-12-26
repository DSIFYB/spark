#!/usr/bin/env bash
# Exact app JAR only; never compile production source into these fixtures.
set -euo pipefail
cd "$(dirname "$0")/.."
app="$(realpath "$1")"
expected="$2"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
c="$tc/compiler"
export LUMEN_TOOLCHAIN="$tc"
cp="$app:$c/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
unzip -tq "$app"
# Focused groups: actual message/layout policy, transcript, receipt-specific local timer,
# coding command compatibility, and persisted parallel chat state.
java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
  qa/jvm/{ChatMessagePresentation240Checks,ChatChromeSizingChecks,WorkTurn240Checks,CodingTerminalWc250Checks}.kt \
  -d "$out/ui.jar"
for fixture in ChatMessagePresentation240Checks ChatChromeSizingChecks WorkTurn240Checks CodingTerminalWc250Checks; do
  java -cp "$out/ui.jar:$cp" "dev.lumen.chat.${fixture}Kt"
done
for test in ui_composer_231_checks ui_chat_presentation_240_checks ui_work_transcript_240_checks ui_secondary_surfaces_250_checks; do python3 "qa/$test.py"; done
qa/run_timer_context_240.sh "$app"
qa/run_spark231_appearance.sh "$app"
java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/ParallelGenerationChecks.kt \
  -d "$out/parallel.jar"
java -cp "$out/parallel.jar:$cp" dev.lumen.chat.ParallelGenerationChecksKt
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
