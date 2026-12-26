#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?pass first style app.jar}")
B=$(realpath "${2:?pass exact strong app.jar}")
O=$(realpath "${3:?pass exact-source strong-prompt overlay.jar}")
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
LIB="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:vendor/okhttp-4.12.0.jar:vendor/okio-jvm-3.6.0.jar:vendor/jsoup-1.24.1.jar"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$B" -classpath "$B:$LIB" qa/visual-style/WireProbe.kt -d "$TMP/check.jar"
java -Xmx192m -cp "$TMP/check.jar:$O:$A:$LIB" dev.lumen.chat.WireProbeKt >"$TMP/overlay.json"
java -Xmx192m -cp "$TMP/check.jar:$B:$LIB" dev.lumen.chat.WireProbeKt >"$TMP/exact.json"
cmp "$TMP/overlay.json" "$TMP/exact.json"
sha256sum "$TMP/exact.json"
python3 - "$O" "$B" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as overlay, zipfile.ZipFile(sys.argv[2]) as final:
    entries=[name for name in overlay.namelist() if name.endswith('.class')]
    assert entries
    differences=[n for n in entries if n not in final.namelist() or overlay.read(n)!=final.read(n)]
    print('Overlay class entries:',len(entries),'byte-identical:',len(entries)-len(differences))
    if differences: print('Compiler class serialization differs, but the executed fixture wire comparison above passed:',', '.join(differences))
PY
echo 'PASS exact outgoing request bytes: representative interactive, static SVG, source-only and DOCX.'
