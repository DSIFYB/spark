#!/usr/bin/env python3
"""Independent host layout from exact retained model draft's production export
plan. NOT the Android renderer. Never edits the draft or adds model content.
Preserve partial output and record actual page/word counts even if too short."""
import hashlib
import html
import json
import re
import subprocess
import sys
from pathlib import Path

root = Path(sys.argv[1])
metrics_path = root / "pdf-metrics.json"
m = json.loads(metrics_path.read_text(encoding="utf-8"))
source = (root / "fieldlab-pdf-draft.md").read_bytes()
plan = json.loads((root / "fieldlab-pdf-plan.json").read_text(encoding="utf-8"))
sha = lambda blob: hashlib.sha256(blob).hexdigest()
assert sha(source) == plan["source_sha256"] == m["draft_sha256"]

if m.get("android_pdf_verified"):
    pdf = root / "fieldlab-android.pdf"
    renderer = "original Android export via production ArtifactStore"
else:
    assert m.get("host_pdf_failure") == "android_pdf_unavailable" and m.get("descriptors") == 0
    renderer = "independent ReportLab host layout; Android PDF renderer unavailable; no app receipt"
    pdf = root / "fieldlab-host.pdf"
    assert not pdf.exists()
    from reportlab.lib import colors
    from reportlab.lib.pagesizes import A4
    from reportlab.lib.styles import ParagraphStyle
    from reportlab.pdfbase import pdfmetrics
    from reportlab.pdfbase.ttfonts import TTFont
    from reportlab.platypus import SimpleDocTemplate, Paragraph, LongTable, TableStyle, PageBreak

    fonts = Path("/usr/share/fonts/truetype/dejavu")
    pdfmetrics.registerFont(TTFont("FieldLabBody", str(fonts / "DejaVuSans.ttf")))
    pdfmetrics.registerFont(TTFont("FieldLabBold", str(fonts / "DejaVuSans-Bold.ttf")))
    body = ParagraphStyle("body", fontName="FieldLabBody", fontSize=11, leading=15,
                          spaceAfter=6, textColor=colors.HexColor("#171B1C"))
    title = ParagraphStyle("title", parent=body, fontName="FieldLabBold", fontSize=22,
                           leading=27, spaceAfter=14, keepWithNext=True)
    h1 = ParagraphStyle("h1", parent=body, fontName="FieldLabBold", fontSize=16, leading=21,
                        spaceBefore=12, spaceAfter=6, keepWithNext=True)
    h2 = ParagraphStyle("h2", parent=body, fontName="FieldLabBold", fontSize=13, leading=17,
                        spaceBefore=9, spaceAfter=4, keepWithNext=True)
    cell = ParagraphStyle("cell", parent=body, fontSize=9, leading=12, spaceAfter=0)
    headcell = ParagraphStyle("headcell", parent=cell, fontName="FieldLabBold")
    story = []
    def escaped(value):
        return html.escape(value).replace("\n", "<br/>")
    for block in plan["blocks"]:
        k = block["kind"]
        if k == "page_break":
            # Honour the actual plan, never insert a synthetic break.
            story.append(PageBreak())
        elif k == "paragraph":
            value = block["text"]
            style_name = block.get("style", "")
            if style_name == "Title":
                style = title
            elif style_name == "Heading1":
                style = h1
            elif style_name.startswith("Heading"):
                style = h2
            else:
                style = body
            if block.get("ordinal") is not None:
                value = str(block["ordinal"]) + ". " + value
            # Preserve text, no supplementary model content or synthetic pages.
            story.append(Paragraph(escaped(value), style))
        elif k == "table":
            rows = block["rows"]
            assert rows and len(rows[0]) > 0
            width = A4[0] - 98
            nested = [[Paragraph(escaped(x), headcell if n == 0 else cell) for x in row]
                      for n, row in enumerate(rows)]
            story.append(LongTable(nested, colWidths=[width / len(rows[0])] * len(rows[0]),
                                   repeatRows=1, splitByRow=True, spaceBefore=6, spaceAfter=8,
                                   style=TableStyle([
                                       ("VALIGN", (0,0), (-1,-1), "TOP"),
                                       ("BACKGROUND", (0,0), (-1,0), colors.HexColor("#E4EBE8")),
                                       ("LINEBELOW", (0,0), (-1,0), 0.6, colors.HexColor("#657C72")),
                                       ("LINEBELOW", (0,1), (-1,-1), 0.3, colors.HexColor("#D4DAD7")),
                                       ("LEFTPADDING", (0,0), (-1,-1), 5),
                                       ("RIGHTPADDING", (0,0), (-1,-1), 5),
                                   ])))
        else:
            raise ValueError(f"Unknown production export block: {k}")
    SimpleDocTemplate(str(pdf), pagesize=A4, leftMargin=49, rightMargin=49,
                      topMargin=49, bottomMargin=49, title="FieldLab", author="").build(story)

# Independent read-back of actual written bytes via Poppler and PDF parser.
from pypdf import PdfReader
n = len(PdfReader(pdf).pages)
text = subprocess.check_output(["pdftotext", "-layout", str(pdf), "-"], text=True)
pages = text.split("\f")
if pages and not pages[-1].strip():
    pages.pop()
def words(t):
    return len(re.findall(r"[^\W_]+(?:[-–][^\W_]+)*", t, re.UNICODE))
counts = [words(p) for p in pages]
pdf_words = sum(counts)
plaintext = text.lower()
keywords = ["fieldlab", "методик", "синтет", "архитектур", "интерфейс", "тест", "ограничен"]
topics = all(w in plaintext for w in keywords)
measures = all(re.search(rf"(?<!\d){x}[,.]{y}(?!\d)", plaintext) is not None
               for x, y in ((6,8), (7,2), (7,4), (6,6), (7,0)))
verified = (n == len(counts) and 8 <= n <= 12 and pdf_words >= 3000
            and min(counts, default=0) >= 70 and topics and measures)
readback = {
    "renderer": renderer,
    "actual_pdf_sha256": sha(pdf.read_bytes()),
    "bytes": pdf.stat().st_size,
    "actual_pages": n,
    "page_words": counts,
    "actual_extracted_words": pdf_words,
    "source_words": words(source.decode("utf-8")),
    "topics_covered": topics,
    "synthetic_values_and_mean_present": measures,
    "content_length_pass": verified,
    "partial_if_short": not verified,
    "android_pdf_verified": bool(m.get("android_pdf_verified")),
}
verification = root / "pdf-readback.json"
assert not verification.exists()
verification.write_text(json.dumps(readback, ensure_ascii=False, indent=2), encoding="utf-8")
print("PDF_READBACK", json.dumps(readback, ensure_ascii=False))
if not verified:
    sys.exit(1)
