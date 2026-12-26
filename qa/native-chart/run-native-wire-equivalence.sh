#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?pass exact style baseline app.jar}")
B=$(realpath "${2:?pass exact native candidate app.jar}")
O=$(realpath "${3:?pass live native overlay.jar}")
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:vendor/okhttp-4.12.0.jar:vendor/okio-jvm-3.6.0.jar:vendor/jsoup-1.24.1.jar"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$A" -classpath "$A:$LIB" qa/native-chart/NativeWireProbe.kt -d "$TMP/check.jar"
for phase in baseline overlay exact;do
  case $phase in baseline) jars=$A;; overlay) jars=$O:$A;; exact) jars=$B;; esac
  java -Xmx192m -cp "$TMP/check.jar:$jars:$LIB" dev.lumen.chat.NativeWireProbeKt >"$TMP/$phase.json"
done
cmp "$TMP/overlay.json" "$TMP/exact.json"
sha256sum "$TMP/exact.json"
python3 - "$TMP" "$O" "$B" <<'PY'
import sys,json,pathlib,zipfile
p=pathlib.Path(sys.argv[1]);before=json.loads((p/'baseline.json').read_text());after=json.loads((p/'exact.json').read_text())
assert len(before)==len(after)==8
assert before[2:]==after[2:], "Unexpected changes to old SVG/HTML, docs/source/ordinary wire"
for a,b in zip(before[:2],after[:2]):
    assert a!=b and '[Spark native chart:' in b[-1]['text'] and '[Lumen client capability:' not in b[-1]['text']
    print('native latest bytes',len(b[-1]['text'].encode()),'legacy',len(a[-1]['text'].encode()))
with zipfile.ZipFile(sys.argv[2]) as o,zipfile.ZipFile(sys.argv[3]) as f:
    files=[n for n in o.namelist() if n.endswith('.class')]
    diffs=[n for n in files if n not in f.namelist() or o.read(n)!=f.read(n)]
    print('Overlay class entries:',len(files),'byte-identical:',len(files)-len(diffs))
    if diffs: print('Compiler byte differences:', ', '.join(diffs))
PY
echo 'PASS: byte-identical actual candidate/overlay fixture wire; unchanged 6 legacy routes.'
