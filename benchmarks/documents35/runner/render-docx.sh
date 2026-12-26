#!/usr/bin/env bash
# Genuine LibreOffice rendering of exact committed DOCX; does not mark visual review done.
set -euo pipefail
D="$(realpath "$1")"
[[ -s "$D/result.docx" && -s "$D/result.json" && ! -e "$D/rendered.pdf" && ! -e "$D/result.pdf" ]]
P="$(mktemp -d /tmp/spark35-lo.XXXXXX)";trap 'rm -rf "$P"' EXIT
soffice -env:UserInstallation="file://$P/profile" --headless --convert-to pdf --outdir "$D" "$D/result.docx" > "$D/render.log" 2>&1
mv "$D/result.pdf" "$D/rendered.pdf"
pdfinfo "$D/rendered.pdf" > "$D/render-info.txt"
python - "$D" <<'PY'
import json,sys,hashlib
from pathlib import Path
p=Path(sys.argv[1]);f=p/'result.json';r=json.loads(f.read_text());assert r.get('artifact_verified')
def sha(x):return hashlib.sha256(x.read_bytes()).hexdigest()
r['render_receipt']={'kind':'LibreOffice','source_sha256':sha(p/'result.docx'),'pdf_sha256':sha(p/'rendered.pdf')}
r['visual_review_pass']=False
f.write_text(json.dumps(r,ensure_ascii=False,indent=2))
PY
