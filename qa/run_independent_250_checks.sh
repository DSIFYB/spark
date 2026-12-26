#!/usr/bin/env bash
# Exact app JAR only; never compile modified production files into fixture jars.
set -euo pipefail
crit="$(realpath "$(dirname "$0")")/jvm"
cd "$crit/../.."
app="$(realpath "$1")"
expected="$2"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
c="$tc/compiler"
cp="$app:$c/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
unzip -tq "$app"
java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$crit/ScreenshotGeometryAcceptance.kt" \
  qa/jvm/{ChatChromeSizingChecks,ChatMessagePresentation240Checks,SparkNavigationChecks,WorkTurn240Checks,WorkResult142Checks,CodingPreview140Checks,CodingTerminalWc250Checks,TimerContext240Checks,ParallelGenerationChecks,WorkTeam230Checks}.kt \
  -d "$out/check.jar"
jcp="$out/check.jar:$cp"
echo '=== 1. Screenshot-derived presentation and scoped navigation ==='
for name in ScreenshotGeometryAcceptance ChatChromeSizingChecks ChatMessagePresentation240Checks SparkNavigationChecks WorkTurn240Checks; do
    java -cp "$jcp" "dev.lumen.chat.${name}Kt"
done
python qa/ui_chat_presentation_240_checks.py
python qa/ui_work_transcript_240_checks.py
python qa/ui_secondary_surfaces_250_checks.py
echo '=== 2. Real file/terminal result, exact receipt cancellation and parallel task ownership ==='
for name in WorkResult142Checks CodingPreview140Checks CodingTerminalWc250Checks TimerContext240Checks ParallelGenerationChecks WorkTeam230Checks; do
    java -cp "$jcp" "dev.lumen.chat.${name}Kt"
done
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
