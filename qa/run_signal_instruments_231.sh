#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
C="$T/compiler"
A="$T/sdk/android-35/android.jar"
S=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar:$A" \
    "$S"/{SparkDesignTokens,SparkGlassMaterial,SparkVisualStyle,SparkLocale,SparkSignalMatrix,SparkSignalInstruments}.kt \
    qa/jvm/SparkSignalInstrumentChecks.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$C/stdlib.jar:$A" dev.lumen.chat.SparkSignalInstrumentChecksKt
