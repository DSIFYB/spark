import sys,re,os
from pathlib import Path
from zipfile import ZipFile
from xml.etree import ElementTree as ET
import fitz
p=Path(sys.argv[1]);ns={"w":"http://schemas.openxmlformats.org/wordprocessingml/2006/main"}
w="{"+ns["w"]+"}"
with ZipFile(p/'scientific-table.docx') as z:
 d=ET.fromstring(z.read("word/document.xml"))
 rows=d.findall(".//w:tr",ns)
 assert len(rows)==81
 assert rows[0].find("w:trPr/w:tblHeader",ns) is not None
 assert all(len(r.findall("w:tc",ns))==3 for r in rows)
 print("PASS native DOCX table structure: 80 body rows, 3 cells each, repeat header")
 if os.getenv("CRITIC_BASELINE")!="1":
  grid=[int(c.get(w+"w")) for c in d.findall(".//w:tblGrid/w:gridCol",ns)]
  tablewidth=int(d.find(".//w:tblPr/w:tblW",ns).get(w+"w"))
  assert len(grid)==3 and sum(grid)==tablewidth and grid[2]>max(grid[:2]), grid
  for row in rows[1:]:
   cells=row.findall("w:tc",ns)
   assert cells[0].find("w:p/w:pPr/w:jc",ns).get(w+"val")=="center"
   assert cells[1].find("w:p/w:pPr/w:jc",ns).get(w+"val")=="right"
  print(f"PASS width sum matches table width; description has most room; explicit center and numeric right alignment (twips {grid})")
pdf=fitz.open(p/"scientific-table.pdf")
all_text='\n'.join(page.get_text() for page in pdf)
assert len(pdf)>=2 and "ENDMARK282" in all_text
for i in range(1,81):
 marker=f"ROWMARK{i:03d}"
 assert all_text.count(marker)==1, marker
 assert re.search(rf"\b{i}\.731\b",all_text), i
pages_with_rows=0
numeric_xmax=[]
marker_centres=[]
for page in pdf:
 text=page.get_text()
 if "ROWMARK" in text:
  pages_with_rows+=1
  assert "ОБРАЗЕЦ" in text and "ИЗМЕРЕНИЕ" in text, page.number
 for block in page.get_text("dict")["blocks"]:
  if block["type"]!=0:continue
  for line in block["lines"]:
   for span in line["spans"]:
    if not span["text"].strip():continue
    x0,y0,x1,y1=span["bbox"]
    if re.fullmatch(r"\d+\.731",span["text"].strip()): numeric_xmax.append(x1)
    if re.fullmatch(r"ROWMARK\d{3}",span["text"].strip()): marker_centres.append((x0+x1)/2)
    assert x0>=20 and x1<=page.rect.width-20 and y0>=20 and y1<=page.rect.height-20,(page.number,span)
print(f"PASS independent LibreOffice render: {len(pdf)} pages; {pages_with_rows} table pages repeated heads, all 80 rows/values present and bounded text")

if os.getenv("CRITIC_BASELINE")!="1":
 assert len(numeric_xmax)==80 and max(numeric_xmax)-min(numeric_xmax)<1.5,(len(numeric_xmax),min(numeric_xmax),max(numeric_xmax))
 assert len(marker_centres)==80 and max(marker_centres)-min(marker_centres)<1.5
 print("PASS actual rendered numeric right edges and centred identifiers aligned consistently to within 1.5pt")
