#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
TC="${LUMEN_TOOLCHAIN:-../spark-toolchain}"; T=$(realpath "$TC"); C="$T/compiler"
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
if [[ -n "${1:-}" ]]; then
    APP="$(realpath "$1")"; CP="$APP:$C/stdlib.jar"
    java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
    qa/jvm/StreamRefresh220Checks.kt -d "$OUT/check.jar"
else
    CP="$C/stdlib.jar"
    java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
    app/src/main/java/dev/lumen/chat/StreamRefreshPolicy.kt qa/jvm/StreamRefresh220Checks.kt -d "$OUT/check.jar"
fi
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.StreamRefresh220ChecksKt
python3 - <<'PY2'
from pathlib import Path
src=Path('app/src/main/java/dev/lumen/chat/MainActivity.kt').read_text()
transient=src.split('private fun renderTransient(',1)[1].split('private fun addMessage',1)[0]
assert transient.index('renderLiveProgress(snapshot,events,quiet)') < transient.index('StreamRefreshPolicy.shouldProject')
assert 'preview!=paintedStreamProjection' in transient and 'streamIntentMessages!==snapshot.thread.messages' in transient
assert 'if(!rawChanged&&!bodyContextChanged)oldProjection' in transient
assert 'snapshot.webCitations' in transient and 'MarkdownTables::preview' in transient and 'StreamPresentation.parse(' in transient
assert 'if(visibleChanged)refreshGenerationChat(stick,!stick)' in src
assert 'if(renderTransient(delta)&&stick)scrollEnd(automatic=true)' in src
assert '250L else 85L' in src
assert src.count('resetStreamPresentation()')==3
print('PASS source integration — unchanged poll, final reconciliation and scroll policy; cache reset per view')
PY2
