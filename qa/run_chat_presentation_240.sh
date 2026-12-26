#!/usr/bin/env bash
# Focused exact-JAR acceptance and source wiring checks.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
C="$T/compiler"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
A="app/src/main/java/dev/lumen/chat"
CP="$C/stdlib.jar"
ARGS=("$A/ChatMessagePresentation.kt")
if [[ $# != 0 ]]; then
    JAR="$(realpath "$1")"
    CP="$CP:$JAR"
    ARGS=("-Xfriend-paths=$JAR")
fi
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
    "${ARGS[@]}" qa/jvm/ChatMessagePresentation240Checks.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.ChatMessagePresentation240ChecksKt
python3 qa/ui_chat_presentation_240_checks.py
