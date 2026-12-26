#!/usr/bin/env python3
"""Synthetic, independently generated practical manual; no real user material."""
from pathlib import Path
from xml.sax.saxutils import escape
from zipfile import ZipFile, ZIP_DEFLATED
import sys
from reportlab.pdfgen import canvas
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.lib.pagesizes import A4
from reportlab.lib.utils import ImageReader
from PIL import Image, ImageDraw

root = Path(sys.argv[1])
root.mkdir(parents=True, exist_ok=True)
font = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
pdfmetrics.registerFont(TTFont("FixtureSans", font))
def header(i):
    if i == 6:
        return "Лабораторная работа 70. DECOY_LAB70_NOT_TARGET"
    if i == 61:
        return "Лабораторная работа 7. Микроскопия. TARGET_LAB07_P061_QUARTZ"
    if i == 114:
        return "Контрольное задание. TARGET_LATE_P114_IRIDIUM"
    return f"Учебный раздел {i:03d}. Источник секции PAGE_FIXTURE_{i:03d}"
def lines(i):
    return [header(i)] + [
        f"Наблюдение {n:02d}: описание опыта и независимое измерение образца {i:03d}."
        for n in range(1, 26)
    ]

def pdf(name, other=False):
    p = canvas.Canvas(str(root / name), pagesize=A4, pageCompression=1)
    for i in range(1, 121):
        p.setFont("FixtureSans", 10)
        h=lines(i)[0]
        if other and i==61:
            h="Другая проба. NEIGHBOR_LAB07_P061_COBALT"
        p.drawString(32, 800, h)
        for n, line in enumerate(lines(i)[1:]):
            p.drawString(32, 774 - 17 * n, line)
        if i == 61:
            p.drawString(32, 295, "Значение контрольного измерения: 0.731, проба кварц.")
        if i == 114:
            p.drawString(32, 295, "Значение позднего измерения: 0.419, проба иридий.")
        p.showPage()
    p.save()
pdf("manual.pdf")
pdf("neighbor.pdf", True)

# Actual image-only document: no hidden text/alt text in PDF content stream.
img = Image.new("RGB", (580, 200), "white")
ImageDraw.Draw(img).text((25, 50), "LAB 7 image only (no OCR)", fill="black")
scan = canvas.Canvas(str(root / "scan.pdf"), pagesize=A4, pageCompression=1)
scan.drawImage(ImageReader(img), 25, 500, width=500, height=170)
scan.showPage(); scan.save()
mixed = canvas.Canvas(str(root / "mixed.pdf"), pagesize=A4, pageCompression=1)
mixed.setFont("FixtureSans", 10); mixed.drawString(35, 800, "FIRST_PAGE_TEXT_ONLY: brief note.")
mixed.showPage()
mixed.drawImage(ImageReader(img), 25, 500, width=500, height=170)
mixed.showPage(); mixed.save()

W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
CT = "http://schemas.openxmlformats.org/package/2006/content-types"
REL = "http://schemas.openxmlformats.org/package/2006/relationships"
OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
paragraphs=[]
for i in range(1,121):
    # Logical unit marker, not a physical Word page claim.
    h=header(i).replace("P061","SECTION061").replace("P114","SECTION114")
    paragraphs.append("<w:p><w:r><w:t>"+escape(h)+"</w:t></w:r></w:p>")
    paragraphs.append("<w:p><w:r><w:t>"+escape(" ".join(lines(i)[1:]))+"</w:t></w:r></w:p>")
    if i==61:
        paragraphs.append("<w:p><w:r><w:t>Значение контрольного измерения: 0.731, проба кварц.</w:t></w:r></w:p>")
    if i==114:
        paragraphs.append("<w:p><w:r><w:t>Значение позднего измерения: 0.419, проба иридий.</w:t></w:r></w:p>")
    if i<120:
        paragraphs.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
with ZipFile(root / "manual.docx","w",ZIP_DEFLATED) as z:
    z.writestr("[Content_Types].xml",f'<Types xmlns="{CT}"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
    z.writestr("_rels/.rels",f'<Relationships xmlns="{REL}"><Relationship Id="rId1" Type="{OFFICE_REL}officeDocument" Target="word/document.xml"/></Relationships>')
    z.writestr("word/document.xml",f'<w:document xmlns:w="{W}"><w:body>'+''.join(paragraphs)+'</w:body></w:document>')
print("Fixtures: 120 actual PDF pages, 120 DOCX source sections with explicit breaks, separate PDF, image-only scan")
