#!/usr/bin/env bash
# Same inputs, runner, fake transport and bounded estimate. Never sends a request.
set -euo pipefail
A=$(realpath "${1:?pass exact 3.6.0 baseline app.jar}")
B=$(realpath "${2:?pass exact candidate app.jar}")
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:vendor/okhttp-4.12.0.jar:vendor/okio-jvm-3.6.0.jar:vendor/jsoup-1.24.1.jar"
sha256sum "$A" "$B"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$A" -classpath "$A:$LIB" qa/jvm/VisualRoute362Probe.kt -d "$TMP/check.jar"
java -Xmx192m -cp "$TMP/check.jar:$A:$LIB" dev.lumen.chat.VisualRoute362ProbeKt >"$TMP/before.json"
java -Xmx192m -cp "$TMP/check.jar:$B:$LIB" dev.lumen.chat.VisualRoute362ProbeKt >"$TMP/after.json"
python3 - "$TMP" <<'PY'
import json,pathlib,sys
p=pathlib.Path(sys.argv[1])
before=json.loads((p/'before.json').read_text())
after=json.loads((p/'after.json').read_text())
assert len(before)==len(after)==5
assert before[1:]==after[1:], "Changed legacy SVG/HTML or ordinary chat request"
a,b=before[0],after[0]
assert (a['chat_calls'],a['image_calls'])==(1,0) and (b['chat_calls'],b['image_calls'])==(0,0)
assert a['text_bytes']>0 and b['text_bytes']==b['context_estimate']==0 and b['wire']==[]
assert '[Lumen client capability:' in a['wire'][-1]['text']
for k in ('chat_calls','image_calls','text_bytes','context_estimate'):
    print(f'{k}: {a[k]} -> {b[k]}')
print('PASS: exact chart requires no remote round. Pelican, authored SVG/HTML and ordinary chat call/bytes stay identical.')
PY
