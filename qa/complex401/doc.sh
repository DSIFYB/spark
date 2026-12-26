#!/usr/bin/env bash
set -euo pipefail
out=$(realpath "$1")
XDG_CACHE_HOME="$out/cache" soffice -env:UserInstallation="file://$out/office" --headless --convert-to pdf --outdir "$out" "$out/Pendulum.docx"
pdfinfo "$out/Pendulum.pdf" | grep '^Pages: *15$'
pdftotext -layout "$out/Pendulum.pdf" "$out/readback.txt"
python3 - "$out" <<'PY'
from pathlib import Path
import sys,zipfile,xml.etree.ElementTree as ET
out=Path(sys.argv[1])
with zipfile.ZipFile(out/"Pendulum.docx") as z:
    assert z.testzip() is None
    root=ET.fromstring(z.read("word/document.xml"))
    assert len(root.findall('.//{*}tbl'))==2
pages=(out/"readback.txt").read_text().rstrip().split("\f")
assert len(pages)==15
for i,page in enumerate(pages,1):
    assert f"{i}." in page and len(page)>110,(i,len(page))
for s in ('1,794','4,024','0,805'):
    assert s in pages[7] and s in ''.join(root.itertext())
assert "График" in pages[8] and "OpenStax" in pages[-1]
print("PASS DOCX XML, tables, PDF page count, headings and numbers")
PY
