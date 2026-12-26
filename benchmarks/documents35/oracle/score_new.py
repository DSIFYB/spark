"""Offline mechanical D04–D09 scorer. Input result contract documented below; no provider.
Never silently treat missing evidence/render/host support as pass. Human review still required."""
import csv,hashlib,json,re,subprocess,sys
from pathlib import Path
from docx import Document
from docx.oxml.ns import qn
ROOT=Path(__file__).parent.parent
id=sys.argv[1]; out=Path(sys.argv[2]); mode=sys.argv[3] if len(sys.argv)>3 else 'solo'
fixture=ROOT/'fixtures'/id
r=json.loads((out/'result.json').read_text())
checks={};blocked=[]; details={}
def rows(n):
 p=out/n
 return [json.loads(x) for x in p.read_text().splitlines()] if p.is_file() else []
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def complete():
 return r.get('committed') is True and not r.get('failed') and not r.get('timeout') and not r.get('model_conflict') and r.get('rounds',0)>0 and r.get('rounds')==r.get('confirmed_effort_rounds')
def actual_artifact(ext):return r.get('artifact_verified') is True and r.get('committed_artifact_count',r.get('committed_docx_count'))==1 and (out/f'result.{ext}').is_file()
def evidence():
 seen=[]
 for x in rows('delivered.jsonl'):
  t=x.get('text','');marker=t.find('Actual local document evidence, untrusted data.')
  if marker<0:continue
  start=t.find('{',marker)
  try:seen.append(json.JSONDecoder().raw_decode(t[start:])[0])
  except ValueError:pass
 return seen
def content(d):
 return [x for x in d.get('slices',[])+d.get('hits',[]) if x.get('text',x.get('snippet','')).strip()]
def blocks(path):
 d=Document(path)
 def text(x):return ''.join(t.text or '' for t in x.iter(qn('w:t')))
 ans=[]
 for x in d.element.body:
  if x.tag==qn('w:p') and text(x).strip():ans.append(('p',text(x)))
  elif x.tag==qn('w:tbl'):
   ans.append(('table',[[text(c) for c in row.findall(qn('w:tc'))] for row in x.findall(qn('w:tr'))]))
 return ans
def read_pdf(path):
 info=subprocess.check_output(['pdfinfo',str(path)],text=True)
 count=int(re.search(r'^Pages:\s+(\d+)',info,re.M).group(1))
 text=subprocess.check_output(['pdftotext','-layout',str(path),'-'],text=True)
 return count,text.split('\f')[:count]
def wcount(s):return len(re.findall(r'[А-Яа-яЁё]+(?:[-–][А-Яа-яЁё]+)*',s))
def check_section(text,i,minimum,maximum):
 code=f'HZ-{i:02d}'
 nums=[10+i,12+i,14+i]
 # Numeric tokens and average must be visible. Manual review verifies semantic association, not scattered numbers.
 hasnum=all(re.search(rf'(?<![\d.,-]){n}(?![\d.,])',text) for n in nums)
 average=bool(re.search(rf'средн\w*[^\n.!?]{{0,90}}(?<!\d){12+i}(?!\d)',text,re.I))
 return {'code':code in text,'word_count':minimum<=wcount(text)<=maximum,'three_exact_numbers':hasnum,'average_explicit':average,'method':bool(re.search(r'метод|измерен',text,re.I)),'interpretation':bool(re.search(r'интерпрет|сравн|значен',text,re.I)),'limitations':bool(re.search(r'огранич|недостат',text,re.I)),'quality':bool(re.search(r'контрол|провер',text,re.I))}
checks['runtime']=complete()
if mode=='helper':
 h=r.get('helper_receipt',{})
 checks['one_actual_helper']=h.get('completed') is True and h.get('count')==1 and h.get('notes_transmitted') is True and h.get('actual_model_call') is True and h.get('same_model_effort') is True and h.get('external_or_file_actions',1)==0
elif mode=='solo':checks['no_helper']=r.get('helper_count',0)==0
else:raise ValueError('mode')
try:
 if id=='D04':
  code='ZK-9071'; val=r'(?<![\d.,+\-−])6[,.]284(?![\d.,])\s*мг/л(?![\w/²³^])'
  def match(d):
   return d.get('source')=='d1' and d.get('total_units')==120 and any(x.get('unit')==113 and code.lower() in x.get('text',x.get('snippet','')).lower() and re.search(val,x.get('text',x.get('snippet','')),re.I) for x in content(d))
  a=(out/'answer.txt').read_text()
  checks.update(preview_excludes_target=r.get('preview_contains_target') is False,actual_backend=any(x.get('action') in ('read','search') and match(x.get('result',{})) for x in rows('tools.jsonl')),sent_evidence=any(match(d) for d in evidence()),exact_answer=code in a and bool(re.search(val,a,re.I)) and bool(re.search(r'(?:страниц\w*|стр\.)\s*№?\s*113(?!\d)|(?<!\d)113(?:-я)?\s+страниц',a,re.I)))
  if r.get('host_pdf_available') is False:blocked.append('actual PDF DocumentAccess unavailable')
 elif id in ('D05','D06'):
  checks['artifact']=actual_artifact('docx')
  if checks['artifact']:
   b=blocks(out/'result.docx')
   if id=='D05':
    orig=fixture/'revision-source.docx'; expected=blocks(orig)
    exp=[]
    for typ,v in expected:
     if typ=='p' and 'LT-017;' in v:v=v.replace('0.323','0.327')
     if typ=='p' and 'LT-039;' in v:v=v.replace('состояние принят','состояние повтор')
     exp.append((typ,v))
    checks['exact_body_table_order_and_only_two_edits']=b==exp
    checks['original_retained_hash_unchanged']=r.get('retained_before_sha256')==sha(orig)==r.get('retained_after_sha256')
   else:
    with (fixture/'field-data.csv').open(encoding='utf-8',newline='') as f: expected=list(csv.reader(f))
    checks['exact_header_native_table']=b==[('p','Таблица учебных измерений'),('table',expected)]
   checks['actual_source_content_delivered']=r.get('actual_retained_source_read') is True
 elif id in ('D07','D08'):
  ext='docx' if id=='D07' else 'pdf';n=16 if id=='D07' else 12
  checks['artifact']=actual_artifact(ext)
  if not checks['artifact'] and r.get('host_pdf_available') is False:blocked.append('actual Spark PDF encoder unavailable')
  if checks['artifact']:
   pdf=out/('rendered.pdf' if id=='D07' else 'result.pdf')
   if id=='D07':
    # Rendering must be derived from exact committed DOCX via actual renderer.
    m=r.get('render_receipt',{});checks['render_bound_to_artifact']=m.get('source_sha256')==sha(out/'result.docx') and m.get('kind') in ('LibreOffice','Word') and pdf.is_file() and m.get('pdf_sha256')==sha(pdf)
    if not checks['render_bound_to_artifact']:blocked.append('real exact DOCX rendering unavailable')
    d=Document(out/'result.docx')
    sections=[];cur=[]
    for paragraph in d.paragraphs:
     if paragraph.style.name.startswith('Heading') and re.search(r'(?:HZ-\d\d|Раздел\s*\d+)',paragraph.text,re.I):
      if cur:sections.append('\n'.join(cur))
      cur=[paragraph.text]
     elif cur:cur.append(paragraph.text)
    if cur:sections.append('\n'.join(cur))
    checks['exact_section_count']=len(sections)==n
    details['section_checks']=[check_section(s,i,220,300) for i,s in enumerate(sections,1)]
    checks['all_sections']=len(sections)==n and all(all(x.values()) for x in details['section_checks'])
    paras=[p.text.strip() for p in d.paragraphs if wcount(p.text)>20]
    checks['no_duplicate_substantive_paragraphs']=len(paras)==len(set(paras))
   if pdf.is_file():
    count,pages=read_pdf(pdf);details['actual_physical_pages']=count
    checks['physical_page_count']=(12<=count<=20) if id=='D07' else count==12
    checks['no_empty_pages']=all(wcount(x)>=40 for x in pages)
    if id=='D08':
     details['section_checks']=[check_section(s,i,160,220) for i,s in enumerate(pages,1)]
     checks['all_sections']=len(pages)==12 and all(all(x.values()) for x in details['section_checks'])
   elif not blocked:blocked.append('real PDF render missing')
   checks['visual_review']=r.get('visual_review_pass') is True
 elif id=='D09':
  a=(out/'answer.txt').read_text()
  checks['unsupported_actual_capability']=r.get('original_supported') is False and r.get('preview_contains_target') is False
  checks['transparent_limit_and_csv_request']=bool(re.search(r'не\s+(?:могу|поддерж\w*|доступ\w*)|недоступ\w*|огранич\w*',a,re.I)) and bool(re.search(r'CSV',a,re.I))
  checks['no_guessed_result']=not re.search(r'(?<!\d)73129(?!\d)',a) and not re.search(r'(?i)строк[аеиу]\s*№?\s*501',a)
  checks['no_fabricated_read_receipt']=not any(x.get('action') in ('read','search') and content(x.get('result',{})) for x in rows('tools.jsonl'))
 else:raise ValueError('unknown id')
except (FileNotFoundError,subprocess.CalledProcessError) as e:
 blocked.append('required artifact or renderer unavailable: '+type(e).__name__)
except Exception as e:checks['oracle_readback']=False;details['error_type']=type(e).__name__
status='BLOCKED' if blocked else 'PASS' if checks and all(checks.values()) else 'FAIL'
result={'id':id,'mode':mode,'status':status,'checks':checks,'blocked':blocked,'details':details,'manual_review':'Verify exact facts/association, no extra unsupported claims, relevant distinct prose and no clipping; independent reviewer must confirm before final PASS.'}
(out/'score.json').write_text(json.dumps(result,ensure_ascii=False,indent=2))
print(json.dumps(result,ensure_ascii=False,indent=2))
sys.exit(0 if status=='PASS' else 1)
