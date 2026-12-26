#!/usr/bin/env bash
# Exact app JARs, unchanged synthetic fixtures; no real providers.
set -euo pipefail
A=$(realpath "${1:?pass exact 3.7.0 baseline app.jar}")
B=$(realpath "${2:?pass exact 3.7.1 candidate app.jar}")
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p out/qa
R=$(mktemp -d "$PWD/out/qa/native-envelope371.XXXXXXXX")
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
sha256sum "$A" "$B"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$A" -classpath "$A:$CP" qa/jvm/NativeToolEnvelope371Checks.kt -d "$R/tests.jar"
java -Xmx256m -cp "$R/tests.jar:$A:$CP" dev.lumen.chat.NativeToolEnvelope371ChecksKt --baseline
java -Xmx256m -cp "$R/tests.jar:$B:$CP" dev.lumen.chat.NativeToolEnvelope371ChecksKt
