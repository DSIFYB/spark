#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
BASE="$(realpath "${1:?exact 3.0.2 JAR required}")"
C="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
P=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$BASE" -classpath "$BASE:$C" \
 "$P"/{GenerationState,ModelToolProtocol,SparkHarnessInstructions}.kt qa/micro-critic/SparkMicroScopeChecks.kt -d "$OUT/check.jar"
java -Xmx128m -cp "$OUT/check.jar:$BASE:$C" dev.lumen.chat.SparkMicroScopeChecksKt
