#!/usr/bin/env bash
# Exact app artifact only: production code must already be in the given app.jar.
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
qa/run_spark231_appearance.sh "$app"
java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$crit/SignalActualAcceptance.kt" \
  qa/jvm/{SparkSignalInstrumentChecks,ChatChromeSizingChecks,WeatherCards221Checks,TimerRunner211Checks,ParallelGenerationChecks}.kt \
  -d "$out/check.jar"
jcp="$out/check.jar:$cp"
java -cp "$jcp" dev.lumen.chat.SignalActualAcceptanceKt
java -cp "$jcp" dev.lumen.chat.SparkSignalInstrumentChecksKt
java -cp "$jcp" dev.lumen.chat.ChatChromeSizingChecksKt
java -cp "$jcp" dev.lumen.chat.WeatherCards221ChecksKt
java -cp "$jcp" dev.lumen.chat.TimerRunner211ChecksKt
java -cp "$jcp" dev.lumen.chat.ParallelGenerationChecksKt
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
