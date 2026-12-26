#!/usr/bin/env bash
# Exact app base + prior benchmark overlay; source-only candidate ChatArtifact.
set -euo pipefail
cd "$(dirname "$0")/../.."
base="$(realpath "${1:?exact 3.0.2 base app.jar required}")"
prior="$(realpath "${2:?exact benchmark overlay.jar required}")"
t="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
qa=qa/micro-critic
src=app/src/main/java/dev/lumen/chat/ChatArtifact.kt
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
sha256sum "$base" "$prior" "$src"
cp="$prior:$base:$t/compiler/stdlib.jar:$t/api-test-json.jar:$t/sdk/android-35/android.jar:$t/pdf/extracted/classes.jar:$t/pdf/bcprov.jar:$t/pdf/bcpkix.jar:$t/pdf/bcutil.jar"
compile() {
    java -Xmx1g -cp "$t/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
      -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$base,$prior" -classpath "$cp" "$@"
}
compile "$qa/InlineArtifactIntentExact.kt" -d "$out/base.jar"
java -Xmx192m -cp "$out/base.jar:$cp" dev.lumen.chat.InlineArtifactIntentExactKt baseline
compile "$src" "$qa/InlineArtifactIntentExact.kt" qa/jvm/CompoundArtifactIntentChecks.kt qa/live/host/CountedArtifactIntentChecks.kt \
    qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/live/host/HostXml.kt qa/jvm/ChatArtifactChecks.kt -d "$out/check.jar"
for cls in InlineArtifactIntentExact CompoundArtifactIntentChecks CountedArtifactIntentChecks ChatArtifactChecks; do
    java -Xmx192m -cp "$out/check.jar:$cp" "dev.lumen.chat.${cls}Kt"
done
