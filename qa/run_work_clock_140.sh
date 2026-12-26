#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
OUT="$(mktemp -d)"
trap 'rm -rf -- "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
  ../app/src/main/java/dev/lumen/chat/WorkClockProjection.kt jvm/WorkClock140Checks.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.WorkClock140ChecksKt
