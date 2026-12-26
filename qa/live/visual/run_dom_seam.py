import json,pathlib,subprocess,sys,re
from lxml import html,etree
root=pathlib.Path(__file__).parent
def tree(e):
 return {'tag':e.tag if isinstance(e.tag,str) else 'comment','attrs':dict(e.attrib),'text':e.text or '', 'children':[tree(c) for c in e if isinstance(c.tag,str) and c.tag not in ('script','style')]}
for d in map(pathlib.Path,sys.argv[1:]):
 for p in sorted(d.glob('V*.widget.txt')):
  id=p.name[:3]
  doc=html.fromstring(p.read_bytes())
  if id in ('V03','V04'):
   obj={'id':id,'tree':tree(doc),'scripts':[s.text or '' for s in doc.xpath('//script')]}
   inp=d/(id+'.seam-input.json');inp.write_text(json.dumps(obj,ensure_ascii=False))
   subprocess.run(['node',str(root/'dom_seam.cjs'),str(inp),str(d/(id+'.seam-result.json'))],check=False)
  elif id=='V02':
   # Extract actual SVG when wrapped in HTML; Inkscape renders the SVG only, not web CSS.
   match=re.search(r'<svg\b[\s\S]*?</svg>',p.read_text(),re.I)
   if match:(d/(id+'.svg')).write_text(match.group(0))
