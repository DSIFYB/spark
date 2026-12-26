"""Independent checks for the real persisted files. Only Writer counts physical pages."""
import sys, zipfile, re, json
from pathlib import Path
import xml.etree.ElementTree as ET
import fitz
from PIL import Image,ImageDraw
out=Path(sys.argv[1])
w='{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
def part(file,name):
    with zipfile.ZipFile(out/file) as z: return ET.fromstring(z.read('word/'+name+'.xml'))
def at(e,name):return e.attrib[w+name]
def st(e,name):return e.find(f".//{w}style[@{w}styleId='{name}']")
s=part('course.docx','styles')
d=part('course.docx','document')
normal=st(s,'Normal'); section=d.find('.//'+w+'sectPr')
assert [at(section.find(w+'pgMar'),a) for a in ('left','right','top','bottom')]==['1701','850','1134','1134']
assert [at(section.find(w+'pgSz'),a) for a in ('w','h')]==['11906','16838']
assert section.find(w+'titlePg') is not None
assert at(normal.find('.//'+w+'spacing'),'line')=='360'
assert at(normal.find('.//'+w+'spacing'),'lineRule')=='auto'
assert [at(s.find('.//'+w+'rPrDefault/'+w+'rPr/'+w+'rFonts'),k) for k in ('ascii','hAnsi','eastAsia','cs')]==['Times New Roman']*4
assert at(s.find('.//'+w+'rPrDefault/'+w+'rPr/'+w+'sz'),'val')=='28'
assert at(st(s,'Heading1').find('.//'+w+'sz'),'val')=='32'
assert at(st(s,'Footer').find('.//'+w+'jc'),'val')=='center'
assert sum(1 for br in d.iter(w+'br') if at(br,'type')=='page')==14
for tab in d.iter(w+'tbl'):
    assert at(tab.find('.//'+w+'tblW'),'w')=='9355'
    assert sum(int(at(c,'w')) for c in tab.findall(w+'tblGrid/'+w+'gridCol'))==9355
def text(file):return [el.text or '' for el in part(file,'document').iter(w+'t')]
assert text('edited.docx')==[line.replace('0.237','0.327') for line in text('input.docx')]
for partname in ('styles', 'footer1', 'numbering'):
    assert ET.tostring(part('edited.docx',partname))==ET.tostring(part('input.docx',partname))
pdf=fitz.open(out/'course.pdf')
assert len(pdf)==15, f'Writer physical pages = {len(pdf)}'
heads=[l.removeprefix('## ') for l in (out/'course.md').read_text().splitlines() if l.startswith('## ')]
fontnames=set()
im=Image.new('RGB',(5*225,3*328),'#ddd'); draw=ImageDraw.Draw(im)
for i,page in enumerate(pdf):
    W,H=page.rect.width,page.rect.height
    assert abs(W-595.28)<1 and abs(H-841.89)<1
    words=page.get_text('words')
    lines=page.get_text().splitlines()
    assert heads[i] in ' '.join(lines), (i, heads[i], lines[:2])
    foot=[word for word in words if word[1]>H-55]
    if i==0:assert not foot
    else:
        assert len(foot)==1 and foot[0][4]==str(i+1),(i,foot)
        assert abs((foot[0][0]+foot[0][2])/2-(85.05+W-42.52)/2)<2
    body=[x for x in words if x not in foot]
    assert body and min(x[0] for x in body)>=84 and max(x[2] for x in body)<W-40,(i,min(x[0] for x in body),max(x[2] for x in body))
    spans=[s for b in page.get_text('dict')['blocks'] for l in b.get('lines',[]) for s in l['spans']]
    assert any(abs(s['size']-14)<0.1 for s in spans)
    fontnames.update(s['font'] for s in spans)
    pix=page.get_pixmap(matrix=fitz.Matrix(.35,.35),alpha=False)
    img=Image.frombytes('RGB',(pix.width,pix.height),pix.samples)
    x,y=(i%5)*225,(i//5)*328;im.paste(img,(x+6,y+5));draw.text((x+12,y+302),str(i+1),fill='#111')
im.save(out/'pages.png')
letter=fitz.open(out/'letter.pdf')
assert len(letter)==1 and abs(letter[0].rect.width-612)<1 and abs(letter[0].rect.height-792)<1
assert any(word[4]=='1' and word[0]<32 and word[1]>740 for word in letter[0].get_text('words'))
flow=fitz.open(out/'flow.pdf')
assert len(flow)>2
assert not list(part('flow.docx','document').iter(w+'br'))
flowtext=' '.join(page.get_text() for page in flow)
assert re.findall(r'Маркер(\d{3})',flowtext)==[f'{i:03d}' for i in range(1,97)]
last=None; wrapped=False; h1=False
for page in flow:
    for block in page.get_text('dict')['blocks']:
        for line in block.get('lines',[]):
            t=''.join(sp['text'] for sp in line['spans']).strip()
            x,y=line['bbox'][:2]
            if t=='Проверка переноса':
                h1=True;assert abs(line['spans'][0]['size']-16)<.1
            if re.match(r'^Маркер\d{3}',t):
                assert abs(x-120.5)<2, (t,x);last=(page.number,y)
            elif last and page.number==last[0] and 15<y-last[1]<35:
                assert abs(x-85.05)<2;wrapped=True;last=None
assert wrapped and h1
print(json.dumps(dict(writer_pages=len(pdf),visible_page_numbers=list(range(2,16)),letter_pages=len(letter),natural_pages=len(flow),render_fonts=sorted(fontnames)),ensure_ascii=False))
