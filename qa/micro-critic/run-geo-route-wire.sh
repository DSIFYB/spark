#!/usr/bin/env bash
# Exact app JAR with current source overlay; controlled backend only, no API or network.
set -euo pipefail
cd "$(dirname "$0")/../.."
base="$(realpath "${1:?exact 3.0.2 base app.jar required}")"
t="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
qa=qa/micro-critic
src=app/src/main/java/dev/lumen/chat
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
sha256sum "$base" "$src"/{ModelToolProtocol,RouteIntent,GenerationState,SparkHarnessInstructions}.kt
cp="$base:$t/compiler/stdlib.jar:$t/api-test-json.jar:$t/sdk/android-35/android.jar:$t/pdf/extracted/classes.jar:$t/pdf/bcprov.jar:$t/pdf/bcpkix.jar:$t/pdf/bcutil.jar"
java -Xmx1g -cp "$t/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$base" -classpath "$cp" \
    "$src"/{ModelToolProtocol,RouteIntent,GenerationState,SparkHarnessInstructions}.kt \
    "$qa"/{GeoIntentExact,GeoRouteWire}.kt -d "$out/check.jar"
java -Xmx192m -cp "$out/check.jar:$cp" dev.lumen.chat.GeoIntentExactKt
java -Xmx192m -cp "$out/check.jar:$cp" dev.lumen.chat.GeoRouteWireKt
