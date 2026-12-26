#!/usr/bin/env bash
# No credentials/network. Input must be a synthetic model-answer text fixture;
# it is not printed. --browser exercises the isolated HTML without network.
set -euo pipefail
umask 077
if [[ $# -lt 1 || $# -gt 3 ]]; then echo "RESULT argument_error=true"; exit 2; fi
ANSWER="$(realpath "$1")"
APP="$(realpath "${2:-$(dirname "$0")/../../out/work/app.jar}")"
BROWSER="${3:-}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$(realpath "${LUMEN_TOOLCHAIN:-"$ROOT/../spark-toolchain"}")"
S="$ROOT/app/src/main/java/dev/lumen/chat"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
# Compile exact candidate projection sources over the existing runtime JAR.
# Math/table parsing and widget shell also come from the candidate sources where
# they are pure; MathMarkup uses the supplied companion app JAR.
if ! java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
 "$ROOT/qa/live/RenderResponseProbe.kt" "$S"/{StreamPresentation,WidgetProtocol,MarkdownTables,InlineWidgetMarkup}.kt \
 -d "$OUT/probe.jar" >/dev/null 2>&1; then echo "RESULT compile_success=false";exit 1;fi
timeout 90s java -Xmx512m -cp "$OUT/probe.jar:$CP" dev.lumen.chat.RenderResponseProbeKt "$ANSWER" "$OUT/wrapper.html"
if [[ "$BROWSER" == "--browser" ]]; then
 NODE_PATH="${NODE_PATH:-/opt/codex/runtimes/codex-primary-runtime/dependencies/node/node_modules}" \
 timeout 35s node "$ROOT/qa/live/render_response_browser.cjs" "$OUT/wrapper.html"
elif [[ -n "$BROWSER" ]]; then echo "RESULT argument_error=true";exit 2;fi
