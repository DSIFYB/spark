#!/usr/bin/env bash
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
jar="$(realpath "${1:?exact JAR required}")"
mode="${2:-candidate}"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
expected="$(sha256sum "$jar"|cut -d' ' -f1)"
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
cp="$jar:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$toolchain/sdk/android-35/android.jar"
candidate=()
if [[ "$mode" != baseline ]]; then candidate+=("$qa/ReasoningGeometryCritic.kt");fi
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$cp" \
 "$project"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
 "$qa"/{StorageFailureCritic,ReasoningSliderCritic}.kt "${candidate[@]}" -d "$work/checks.jar"
java -cp "$work/checks.jar:$cp" dev.lumen.chat.ReasoningSliderCriticKt
if [[ "$mode" != baseline ]]; then
    java -cp "$work/checks.jar:$cp" dev.lumen.chat.ReasoningGeometryCriticKt
fi
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
