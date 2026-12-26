#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 \
 -classpath "$TC/compiler/stdlib.jar" \
 "$SRC/ChatChromeSizing.kt" jvm/ChatChromeSizingChecks.kt -d "$OUT/chrome.jar"
java -cp "$OUT/chrome.jar:$TC/compiler/stdlib.jar" dev.lumen.chat.ChatChromeSizingChecksKt
