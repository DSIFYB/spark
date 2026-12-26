#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$TC/compiler/stdlib.jar" \
 jvm/ChatInteractionChecks.kt jvm/StudyPromptChecks.kt \
 "$SRC/ChatInteractionPolicy.kt" "$SRC/StudyPrompt.kt" -d "$OUT/interaction.jar"
for entry in ChatInteractionChecks StudyPromptChecks; do
 java -cp "$OUT/interaction.jar:$TC/compiler/stdlib.jar" "dev.lumen.chat.${entry}Kt"
done
python3 ui_chat_interaction_checks.py
