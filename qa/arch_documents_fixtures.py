from pathlib import Path
import sys
from reportlab.pdfgen import canvas
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
p=Path(sys.argv[1]);p.mkdir(parents=True,exist_ok=True)
font=Path('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf')
if font.exists():pdfmetrics.registerFont(TTFont('FixtureSans',str(font)))
for name,count in [('small.pdf',2),('large.pdf',125)]:
 c=canvas.Canvas(str(p/name),pagesize=(595,842),pageCompression=1)
 for i in range(count):
  c.setFont('FixtureSans' if font.exists() else 'Helvetica',12)
  for y in range(50,760,25):c.drawString(40,y,f'Page {i+1} marker — Проверка PDF')
  c.showPage()
 c.save()
(p/'signature-only.pdf').write_bytes(b'%PDF-1.4\nno page tree\n%%EOF\n')
def tiny(name,stream):
 objs=[b'<< /Type /Catalog /Pages 2 0 R >>',b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>',b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << >> /Contents 4 0 R >>',b'<< /Length '+str(len(stream)).encode()+b' >>\nstream\n'+stream+b'\nendstream']
 data=bytearray(b'%PDF-1.4\n'); offsets=[0]
 for i,obj in enumerate(objs,1):offsets.append(len(data));data.extend(f'{i} 0 obj\n'.encode()+obj+b'\nendobj\n')
 xref=len(data);data.extend(f'xref\n0 {len(offsets)}\n0000000000 65535 f \n'.encode())
 for off in offsets[1:]:data.extend(f'{off:010d} 00000 n \n'.encode())
 data.extend(f'trailer\n<< /Size {len(offsets)} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n'.encode());(p/name).write_bytes(data)
tiny('blank.pdf',b'q Q')
tiny('empty-text.pdf',b'BT () Tj ET')
tiny('missing-xobject.pdf',b'/Missing Do')
tiny('path.pdf',b'10 10 20 20 re f')
