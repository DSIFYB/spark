from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
from xml.sax.saxutils import escape
import sys
dir=Path(sys.argv[1]);dir.mkdir(parents=True,exist_ok=True)
W="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
CT="http://schemas.openxmlformats.org/package/2006/content-types"
REL="http://schemas.openxmlformats.org/package/2006/relationships"
Office="http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
texts=[f"Раздел {i}: "+("Учебный материал для ознакомления. "*25) for i in range(90)]
texts.extend(["Лабораторная работа 3. Образец кварца. LAB03_QUARTZ_731. Контрольное значение: 0.731.", "Лабораторная работа 4. Следующий раздел.", "Лабораторная работа 5. Следующий раздел.", "Лабораторная работа 6. Образец кобальта. LAB06_COBALT_419. Контрольное значение: 0.419."])
pars=''.join("<w:p><w:r><w:t>"+escape(x)+"</w:t></w:r></w:p>" for x in texts)
with ZipFile(dir/'microbiology.docx','w',ZIP_DEFLATED) as z:
 z.writestr("[Content_Types].xml",f'<Types xmlns="{CT}"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
 z.writestr("_rels/.rels",f'<Relationships xmlns="{REL}"><Relationship Id="rId1" Type="{Office}officeDocument" Target="word/document.xml"/></Relationships>')
 z.writestr("word/document.xml",f'<w:document xmlns:w="{W}"><w:body>{pars}</w:body></w:document>')
