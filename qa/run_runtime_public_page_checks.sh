#!/usr/bin/env bash
# Exact app JAR. Controlled network/model seams; optional captured public corpus.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "$LUMEN_TOOLCHAIN")"; C="$T/compiler"
APP="$(realpath "$1")"; OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
shift
if [[ $# != 0 && $# != 2 && ${1:-} != --oversized-article && ${1:-} != --sibling-articles ]]; then
    echo "Usage: $0 app.jar [example.html mdn-json.html | --oversized-article | --sibling-articles]" >&2; exit 2
fi
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
    qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/PublicPageReaderChecks.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.PublicPageReaderChecksKt "$@"
