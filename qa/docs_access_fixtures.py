from pathlib import Path
from xml.sax.saxutils import escape
import sys,zipfile
from reportlab.pdfgen import canvas
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
root=Path(sys.argv[1]);root.mkdir(parents=True,exist_ok=True)
font=Path('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf')
if not font.exists(): raise SystemExit('DejaVuSans fixture font missing')
pdfmetrics.registerFont(TTFont('FixtureSans',str(font)))
# 120 physical pages with about 1,500 visible characters per page.
c=canvas.Canvas(str(root/'long.pdf'),pagesize=(595,842),pageCompression=1)
for p in range(1,121):
 c.setFont('FixtureSans',9)
 c.drawString(40,800,f'Physical page {p:03d} — проверка')
 if p==61:c.drawString(40,780,'Лабораторная работа № 7. Поздний маркер LATE-LAB-SEVEN-061')
 if p==114:c.drawString(40,780,'Лабораторная работа № 70. LATE-LAST-114')
 for l in range(27):c.drawString(40,756-l*25,f'{p:03d}.{l:02d}: Контрольная строка документа — содержание для поиска.')
 c.showPage()
c.save()
c=canvas.Canvas(str(root/'blank-prefix.pdf'),pagesize=(595,842),pageCompression=1)
for p in range(1,72):
 if p==71:
  c.setFont('FixtureSans',12);c.drawString(40,800,'AFTER-SIXTY-BLANK-PAGES')
 c.showPage()
c.save()
# Deliberately dense but visible text: the single page exceeds output limits;
# read/search must report incomplete, not falsely claim full coverage.
c=canvas.Canvas(str(root/'dense.pdf'),pagesize=(595,842),pageCompression=1)
c.setFont('FixtureSans',1.2)
for i in range(420):c.drawString(40,800-i*1.6,f'{i:03d} '+('Dense text fixture. '*5))
c.drawString(40,120,'DENSE-END-MARKER');c.showPage();c.save()
ns='http://schemas.openxmlformats.org/wordprocessingml/2006/main'
paras=[]
for i in range(1,121):
 value=f'Абзац {i:03d} '+('Контрольный текст. '*84)
 if i==61:value+=' Лабораторная работа 7. DOCX-LATE-LAB-061'
 if i==114:value+=' DOCX-LATE-LAST-114'
 paras.append(f'<w:p><w:r><w:t>{escape(value)}</w:t></w:r></w:p>')
with zipfile.ZipFile(root/'long.docx','w',zipfile.ZIP_DEFLATED) as z:z.writestr('word/document.xml',f'<w:document xmlns:w="{ns}"><w:body>{"".join(paras)}</w:body></w:document>')
# 1,300 short paragraphs, realistic unit density for a many-page Word file.
with zipfile.ZipFile(root/'many.docx','w',zipfile.ZIP_DEFLATED) as z:
 paragraphs=[]
 for i in range(1,1301):
  value=f'Абзац {i}: '+('Короткий контрольный текст. '*6)+(' MANY-LOGICAL-LATE-1175' if i==1175 else '')
  paragraphs.append(f'<w:p><w:r><w:t>{escape(value)}</w:t></w:r></w:p>')
 z.writestr('word/document.xml',f'<w:document xmlns:w="{ns}"><w:body>{"".join(paragraphs)}</w:body></w:document>')
(root/'long.txt').write_text('x'*3994+' boundary phrase '+('контрольный текст. '*6000)+' TEXT-LATE-MARKER 🌙',encoding='utf-8')
with zipfile.ZipFile(root/'notes.odt','w',zipfile.ZIP_DEFLATED) as z:z.writestr('content.xml','<office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"><office:body><office:text><text:p>Первый абзац</text:p><text:h>Заголовок</text:h><text:p>ODT-MARKER</text:p></office:text></office:body></office:document-content>')
