#!/usr/bin/env bash
# Real GenerationRunner + ChatStore with controlled API chunk callbacks, no credentials/network.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"
APP="$(realpath "${1:-out/work/app.jar}")"; OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
EXTRA=()
if [[ "${2:-}" == --overlay ]]; then EXTRA=(app/src/main/java/dev/lumen/chat/SmoothReplyReveal.kt); fi
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
    "${EXTRA[@]}" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/SmoothReplyGenerationChecks.kt -d "$OUT/reveal.jar"
java -cp "$OUT/reveal.jar:$CP" dev.lumen.chat.SmoothReplyGenerationChecksKt
