#!/usr/bin/env bash
set -euo pipefail
app="$(realpath "${1:?pass exact app.jar (optional --overlay against 2.8.2)}")"
cd "$(dirname "$0")"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../../spark-toolchain}")"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
cp="$app:$tc/compiler/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar"
src=()
if [[ "${2:-}" == --overlay ]]; then
    src+=(../app/src/main/java/dev/lumen/chat/{CodingTerminal,CodingToolProtocol}.kt)
fi
sha256sum "$app"
java -Xmx1g -cp "$tc/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
    "${src[@]}" jvm/CodingTerminalDiff30Checks.kt -d "$tmp/checks.jar"
java -Xmx96m -cp "$tmp/checks.jar:$cp" dev.lumen.chat.CodingTerminalDiff30ChecksKt
