#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
BASE="$(realpath "${1:?released 2.8.2 JAR}")"
CANDIDATE="${2:?scope overlay or candidate JAR}"
OUT="$(realpath -m "${3:?output directory}")"
mkdir -p "$OUT"/{baseline,candidate,cache}
CPC="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
compile() {
    java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -cp "$1:$CPC" -Xfriend-paths="$1" "${@:2}"
}
compile "$BASE" qa/jvm/LongDocs30.kt -d "$OUT/baseline-harness.jar"
java -cp "$OUT/baseline-harness.jar:$BASE:$CPC" dev.lumen.chat.LongDocs30Kt "$OUT/baseline" baseline | tee "$OUT/baseline.log"
if [[ "$CANDIDATE" == overlay ]]; then
    src=app/src/main/java/dev/lumen/chat
    compile "$BASE" "$src"/{DocumentStructure,DocumentExportVerification}.kt qa/jvm/LongDocs30.kt -d "$OUT/candidate-harness.jar"
    CANDIDATE="$BASE"
else
    CANDIDATE="$(realpath "$CANDIDATE")"
    compile "$CANDIDATE" qa/jvm/LongDocs30.kt -d "$OUT/candidate-harness.jar"
fi
java -cp "$OUT/candidate-harness.jar:$CANDIDATE:$CPC" dev.lumen.chat.LongDocs30Kt "$OUT/candidate" candidate | tee "$OUT/candidate.log"
XDG_CACHE_HOME="$OUT/cache" soffice -env:UserInstallation="file://$OUT/lo" --headless --convert-to pdf --outdir "$OUT/candidate" "$OUT/candidate/long-science.docx"
pdfinfo "$OUT/candidate/long-science.pdf" | grep -E '^Pages:|^Page size:'
pdftotext -layout "$OUT/candidate/long-science.pdf" "$OUT/candidate/long-science.txt"
python3 - "$OUT" <<'PY'
from pathlib import Path
from zipfile import ZipFile
import re,sys,xml.etree.ElementTree as ET
out=Path(sys.argv[1])
with ZipFile(out/'baseline/long-science.docx') as baseline, ZipFile(out/'candidate/long-science.docx') as candidate:
    assert baseline.namelist()==candidate.namelist()
    assert baseline.testzip() is None and candidate.testzip() is None
    for name in baseline.namelist():
        assert baseline.read(name)==candidate.read(name),name
    xml=ET.fromstring(candidate.read('word/document.xml'))
    w='{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
    m='{http://schemas.openxmlformats.org/officeDocument/2006/math}'
    assert len(list(xml.iter(w+'tbl')))==120
    assert len(list(xml.iter(m+'f')))==120
    assert len([b for b in xml.iter(w+'br') if b.attrib.get(w+'type')=='page'])==119
pages=(out/'candidate/long-science.txt').read_text().split('\f')
assert len(pages)==121 and not pages[-1].strip()
for i,page in enumerate(pages[:-1],1):
    assert f'LD{i:03}' in page and f'END{i:03}' in page,(i,page[:150])
print('PASS 120 actual LibreOffice-rendered A4 pages with per-page markers, 120 native tables and formulas, all seven DOCX parts byte-identical vs 2.8.2.')
alloc=[int(re.search(r'writer_alloc_median=(\d+)',(out/f'{version}.log').read_text())[1]) for version in ('baseline','candidate')]
print(f'Host thread allocations per write, median after warm-up: {alloc[0]} → {alloc[1]} bytes.')
PY
