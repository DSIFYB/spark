#!/usr/bin/env bash
set -euo pipefail
T=${LUMEN_TOOLCHAIN:?}
jar=$(realpath "${1:?app.jar}")
mode=${2:-new}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp="$jar:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
java -Xmx512m -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$jar" -classpath "$cp" qa/501/Stress.kt -d "$tmp/tests.jar"
run(){ java -Xmx"$1" -cp "$tmp/tests.jar:$cp" dev.lumen.chat.StressKt "$2"; }
sha256sum "$jar"
run 128m "$mode"
run 64m upload
