#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
base="$(realpath "${1:?exact base app.jar required}")"
t="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
qa=qa/micro-critic
src=app/src/main/java/dev/lumen/chat
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
cp="$base:$t/compiler/stdlib.jar:$t/api-test-json.jar:$t/sdk/android-35/android.jar:$t/pdf/extracted/classes.jar:$t/pdf/bcprov.jar:$t/pdf/bcpkix.jar:$t/pdf/bcutil.jar"
changed=("$src"/{GenerationState,ModelToolProtocol,SparkHarnessInstructions,RouteIntent}.kt)
sha256sum "$base" "${changed[@]}"
java -Xmx1g -cp "$t/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$base" -classpath "$cp" \
    "$qa/ToolRoundsWire.kt" "$qa/SparkRoundBudget.kt" "${changed[@]}" -d "$out/check.jar"
for test in ToolRoundsWire SparkRoundBudget; do
    java -Xmx192m -cp "$out/check.jar:$cp" "dev.lumen.chat.${test}Kt"
done
