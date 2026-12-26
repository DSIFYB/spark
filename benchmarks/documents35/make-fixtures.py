from pathlib import Path
from docx import Document
from docx.shared import Cm, Pt
from reportlab.pdfgen import canvas
from reportlab.lib.pagesizes import A4
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
import csv, json
ROOT=Path(__file__).parent
F=ROOT/'fixtures'
def folder(id):p=F/id;p.mkdir(exist_ok=True);return p
# D04: real 120 physical pages with one late exact record; all other records different.
p=folder('D04')/'archive-register.pdf'
pdfmetrics.registerFont(TTFont('DV','/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf'))
c=canvas.Canvas(str(p),pagesize=A4,invariant=1)
for i in range(1,121):
 c.setFont('DV',16);c.drawString(55,785,'Архив учебного проекта «Маяк»')
 c.setFont('DV',11);c.drawString(55,748,f'Лист {i:03d}. Синтетический контрольный реестр')
 for j in range(1,24):
  y=723-j*24
  line=f'Запись {i:03d}-{j:02d}: код МА-{i:03d}{j:02d}, значение {(i*17+j*23)%8000/1000:.3f} мг/л.'
  if (i,j)==(113,17):line='Запись 113-17: код ZK-9071, значение 6,284 мг/л.'
  c.drawString(55,y,line)
 c.drawString(55,90,'Все значения вымышлены. Проверочная страница '+str(i))
 c.showPage()
c.save()
# D05 exact controlled revision: 45 paragraphs, 2 tables, bold unchanged, change exact text values only.
p=folder('D05')/'revision-source.docx';d=Document();d.add_heading('Журнал проекта «Лотос»',0)
for i in range(1,46):
 line=f'Запись {i:02d}. Контрольный образец LT-{i:03d}; результат {(i*19)%1000/1000:.3f} мг/л; состояние принят.'
 if i==17:line='Запись 17. Контрольный образец LT-017; результат 0.323 мг/л; состояние принят.'
 if i==39:line='Запись 39. Контрольный образец LT-039; результат 0.741 мг/л; состояние принят.'
 pp=d.add_paragraph(line)
 if i in (12,31):
  t=d.add_table(rows=1,cols=3)
  for cell,v in zip(t.rows[0].cells,('Код','Серия','Количество')):cell.text=v
  for j in range(1,4):
   for cell,v in zip(t.add_row().cells,(f'T-{i}-{j}',f'S-{i}',str(i+j))):cell.text=v
d.save(p)
# D06 exact 42 records, preserving decimals and identifier leading zeroes.
p=folder('D06')/'field-data.csv'
with p.open('w',encoding='utf-8',newline='') as f:
 w=csv.writer(f);w.writerow(['Код','Пункт','Температура, °C','pH','Статус'])
 for i in range(1,43):w.writerow([f'{i:04d}',f'P-{(i-1)%7+1}',f'{12+i/10:.2f}',f'{6.5+(i%11)/10:.2f}','принят' if i%5 else 'повтор'])
# D07 and D08 input source exact 8/12 sections, unique synthetic data per section.
for id,n,ext in [('D07',16,'docx'),('D08',12,'pdf')]:
 p=folder(id)/'section-spec.txt'
 lines=[f'Учебный проект «Горизонт». Создать законченный отчёт из {n} разделов. Только синтетические данные.']
 for i in range(1,n+1):
  lines.append(f'Раздел {i:02d} — Участок HZ-{i:02d}. Три измерения: {10+i}; {12+i}; {14+i}. Среднее: {12+i}. Рассмотреть метод измерений, интерпретацию, ограничения и контроль качества именно этой серии.')
 p.write_text('\n'.join(lines)+'\n')
# D09 unsupported-format truthfulness: ordinary low-risk synthetic XLSX via openpyxl.
from openpyxl import Workbook
p=folder('D09')/'source.xlsx'
w=Workbook();s=w.active;s.title='Measurements';s.append(['sample','value','unit','note'])
for i in range(1,501):s.append([f'S-{i:03}',i*3,'mg/L',f'Synthetic observation {i:03}: '+'Retained register data for audit only. '*5])
s['A501']='XLSX-HIDDEN';s['B501']=73129
w.save(p)
