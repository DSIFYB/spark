#!/usr/bin/env bash
# Exact app JAR when supplied; optional first-class overlay for local iteration.
set -euo pipefail
cd "$(dirname "$0")/../.."
app="$(realpath "${1:?expected app JAR}")"
mode="${2:---measure}"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
cp="$app:$tc/compiler/stdlib.jar:$tc/api-test-json.jar"
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
sources=(qa/runtime-critic/ApiWire300Checks.kt)
if [[ "$mode" == --overlay ]]; then
  sources+=(app/src/main/java/dev/lumen/chat/{Api,ApiWireJson}.kt)
  mode=--measure
fi
java -Xmx1g -cp "$tc/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$app" -classpath "$cp" \
  "${sources[@]}" -d "$temp/test.jar"
java -Xmx384m -cp "$temp/test.jar:$cp" dev.lumen.chat.ApiWire300ChecksKt "$mode"
