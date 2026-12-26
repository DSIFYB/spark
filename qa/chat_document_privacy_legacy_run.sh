#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"; APP="$(realpath "${1:?Usage: qa/chat_document_privacy_legacy_run.sh app.jar [--overlay] [--assert-current]}")"
shift
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
sources=(); flags=(); overlay=false
for arg in "$@";do case "$arg" in --overlay) sources+=(app/src/main/java/dev/lumen/chat/GenerationState.kt);overlay=true;; --assert-current)flags+=("$arg");; *)exit 2;; esac;done
sha256sum "$APP"
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/chat_document_privacy_legacy.kt qa/jvm/SparkApiPolishChecks.kt "${sources[@]}" -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.Chat_document_privacy_legacyKt "${flags[@]}"
if [[ "${#flags[@]}" -gt 0 ]];then java -cp "$OUT/check.jar:$CP" dev.lumen.chat.SparkApiPolishChecksKt;fi
