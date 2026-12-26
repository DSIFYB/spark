#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; J="$(realpath "${1:?exact production app.jar}")"
OUT="$(realpath -m "${2:?output directory}")"
mkdir -p "$OUT/cache"
CP="$J:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
sha256sum "$J"
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -cp "$CP" -Xfriend-paths="$J" qa/jvm/ScientificDocumentVisual282.kt -d "$OUT/scientific-fixture.jar"
java -cp "$OUT/scientific-fixture.jar:$CP" dev.lumen.chat.ScientificDocumentVisual282Kt "$OUT/Spark-scientific-sample.docx"
XDG_CACHE_HOME="$OUT/cache" soffice -env:UserInstallation="file://$OUT/lo" --headless --convert-to pdf --outdir "$OUT" "$OUT/Spark-scientific-sample.docx"
pdfinfo "$OUT/Spark-scientific-sample.pdf" | grep -E '^Pages:|^Page size:'
pdftotext -layout "$OUT/Spark-scientific-sample.pdf" "$OUT/scientific-sample.txt"
python3 - "$OUT" <<'PY'
from pathlib import Path
import sys, zipfile, xml.etree.ElementTree as ET
p=Path(sys.argv[1]); w='{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'; m='{http://schemas.openxmlformats.org/officeDocument/2006/math}'
with zipfile.ZipFile(p/'Spark-scientific-sample.docx') as z:
 root=ET.fromstring(z.read('word/document.xml'))
 tables=root.findall('.//'+w+'tbl'); assert len(tables)==2
 for t in tables:
  widths=[int(x.attrib[w+'w']) for x in t.findall(w+'tblGrid/'+w+'gridCol')]
  assert sum(widths)==9638 and max(widths)>min(widths)
  assert t.find(w+'tr/'+w+'trPr/'+w+'tblHeader') is not None
 assert root.find('.//'+m+'f') is not None
 text=' '.join((x.text or '') for x in root.iter(w+'t'))
 for fragment in ('0,731','0,419','0,538','Лабораторная работа № 3','Лабораторная работа № 6','синтетические данные'):
  assert fragment in text,fragment
 for v in ('0,731','0,419','0,538','Лабораторная работа № 3','Лабораторная работа № 6'):
  assert v in (p/'scientific-sample.txt').read_text(), v
 print('PASS actual DOCX + actual LibreOffice rendering: both sections, numeric cells, shared adaptive geometry, header repetition and native equation.')
PY
pdftoppm -r 100 -png "$OUT/Spark-scientific-sample.pdf" "$OUT/sample-page"
sha256sum "$J"
