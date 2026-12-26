#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
base="$(realpath "${1:?exact base app.jar required}")"
t="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
qa=qa/micro-critic
src=app/src/main/java/dev/lumen/chat
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
cp="$base:$t/compiler/stdlib.jar:$t/api-test-json.jar:$t/sdk/android-35/android.jar"
compile() {
    java -Xmx1g -cp "$t/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$base" -classpath "$cp" "$@"
}
sha256sum "$base" "$src"/{StreamPresentation,WidgetProtocol}.kt
compile "$qa/StreamProjectionDiff.kt" -d "$out/check-base.jar"
java -Xmx192m -cp "$out/check-base.jar:$cp" dev.lumen.chat.StreamProjectionDiffKt | tee "$out/base.log"
compile "$qa/StreamProjectionDiff.kt" "$src"/{StreamPresentation,WidgetProtocol}.kt -d "$out/check-overlay.jar"
java -Xmx192m -cp "$out/check-overlay.jar:$cp" dev.lumen.chat.StreamProjectionDiffKt | tee "$out/candidate.log"
cmp "$out/base.log" "$out/candidate.log"
echo "PASS: exact projection text and style spans unchanged."
