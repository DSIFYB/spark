#!/usr/bin/env bash
# Exact shipped app + narrow ranking overlay; optionally consume local, captured public samples.
set -euo pipefail
cd "$(dirname "$0")/../.."
base="$(realpath "${1:?exact 3.0.2 base app.jar required}")"
shift
t="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
src=app/src/main/java/dev/lumen/chat/WeatherCityRanking.kt
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
sha256sum "$base" "$src"
cp="$base:$t/compiler/stdlib.jar:$t/api-test-json.jar:$t/sdk/android-35/android.jar"
java -Xmx1g -cp "$t/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$base" -classpath "$cp" "$src" \
  qa/micro-critic/RegionalCapitalExact.kt qa/jvm/WeatherIntentChecks.kt -d "$out/check.jar"
java -Xmx192m -cp "$out/check.jar:$cp" dev.lumen.chat.RegionalCapitalExactKt "$@"
java -Xmx192m -cp "$out/check.jar:$cp" dev.lumen.chat.WeatherIntentChecksKt
