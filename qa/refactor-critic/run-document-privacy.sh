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
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$cp" "$qa/DocumentPrivacyCritic.kt" -d "$work/checks.jar"
java -cp "$work/checks.jar:$cp" dev.lumen.chat.DocumentPrivacyCriticKt "$mode"
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
