#!/usr/bin/env bash
# Inspect every page of the real exported DOCX using a separate office engine.
set -euo pipefail
D=$(realpath "${1:?pass preflight run directory}/document")
mkdir -p "$D/cache"
XDG_CACHE_HOME="$D/cache" soffice -env:UserInstallation="file://$D/office" --headless --convert-to pdf --outdir "$D" "$D/long-science.docx"
pdfinfo "$D/long-science.pdf" | grep -E '^Pages:|^Page size:'
pdftotext -layout "$D/long-science.pdf" "$D/long-science.txt"
python3 - "$D" <<'PY'
from pathlib import Path
import sys,zipfile,xml.etree.ElementTree as ET
p=Path(sys.argv[1])
with zipfile.ZipFile(p/'long-science.docx') as z:
    assert z.testzip() is None
    content=ET.fromstring(z.read('word/document.xml'))
    assert len(content.findall('.//{*}tbl'))==120
    assert len(content.findall('.//{*}f'))==120
pages=(p/'long-science.txt').read_text().split('\f')
assert len(pages)==121 and not pages[-1].strip()
for i,page in enumerate(pages[:-1],1):
    assert f'LD{i:03}' in page and f'END{i:03}' in page,i
print('PASS 120 pages with matching start/end markers, 120 native tables and 120 fractions')
PY
