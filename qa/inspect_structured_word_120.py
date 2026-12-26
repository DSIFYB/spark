#!/usr/bin/env python3
"""Verify actual production writer ZIP/OOXML bytes, not a recreated document."""
from pathlib import Path
import posixpath
import sys
import zipfile
import xml.etree.ElementTree as ET
W="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
M="http://schemas.openxmlformats.org/officeDocument/2006/math"
R="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
NS={"w":W,"m":M,"r":R}
def q(n): return "{"+W+"}"+n
def text(el):
    return "".join((n.text or "") for n in el.iter() if n.tag in (q("t"), "{"+M+"}t"))
def native_paragraphs(doc,style):
    return [p for p in doc.findall(".//w:p",NS)
            if p.find("w:pPr/w:pStyle",NS) is not None
            and p.find("w:pPr/w:pStyle",NS).get(q("val"))==style]
def inspect(path,paged=False,unsupported=False):
    with zipfile.ZipFile(path) as z:
        assert z.testzip() is None
        names=z.namelist()
        assert len(names)==len(set(names))
        assert {"[Content_Types].xml","_rels/.rels","word/document.xml","word/styles.xml",
                "word/numbering.xml","word/_rels/document.xml.rels"}<=set(names)
        assert not any(n.startswith("/") or ".." in n.split("/") or "vbaProject" in n for n in names)
        parsed={n:ET.fromstring(z.read(n)) for n in names if n.endswith((".xml",".rels"))}
        overrides={n.get("PartName","").lstrip("/"):n.get("ContentType","")
                   for n in parsed["[Content_Types].xml"] if n.get("PartName")}
        for n in ("word/document.xml","word/styles.xml","word/numbering.xml"):
            assert n in overrides and "wordprocessingml" in overrides[n],(path,n)
        for n,rs in parsed.items():
            if not n.endswith(".rels"): continue
            base=posixpath.dirname(posixpath.dirname(n))
            for rel in rs:
                target=rel.get("Target")
                assert target and rel.get("TargetMode")!="External"
                resolved=target.lstrip("/") if target.startswith("/") else posixpath.normpath(posixpath.join(base,target))
                assert resolved in names,(n,target,resolved)
        assert any(n.get("Type","").endswith("/officeDocument") and n.get("Target") in ("word/document.xml","/word/document.xml") for n in parsed["_rels/.rels"])
        rels=parsed["word/_rels/document.xml.rels"]
        rel_map={r.get("Id"):r for r in rels}
        assert len(rel_map)==len(list(rels))
        assert any(r.get("Type","").endswith("/styles") for r in rels)
        assert any(r.get("Type","").endswith("/numbering") for r in rels)
        doc=parsed["word/document.xml"];sect=doc.find(".//w:sectPr",NS)
        assert sect is not None
        refs=sect.findall("w:footerReference",NS)
        assert refs,"no actual page-number/footer relationship"
        for ref in refs:
            relation=rel_map[ref.get("{"+R+"}id")]
            assert relation.get("Type","").endswith("/footer")
            t=relation.get("Target")
            part=t.lstrip("/") if t.startswith("/") else posixpath.normpath(posixpath.join("word",t))
            assert part in overrides and "footer" in overrides[part]
            footer=parsed[part]
            assert any("PAGE" in n.get(q("instr"),"") for n in footer.iter(q("fldSimple"))) or any("PAGE" in (n.text or "") for n in footer.iter(q("instrText")))
        alltext=text(doc)
        breaks=[e for e in doc.iter(q("br")) if e.get(q("type"))=="page"]
        assert len(breaks)==int(paged),(path,len(breaks))
        assert "[PAGE_BREAK]" not in alltext
        if unsupported:
            assert r"$\unsupportedfixture{abc}$" in alltext and '中文 <тег> & Кириллица 🌙' in alltext
            print(f"PASS {path.name}: unsupported formula, exact Unicode/punctuation retained; package valid")
            return
        styles=parsed["word/styles.xml"]
        ids={s.get(q("styleId")):s for s in styles.findall("w:style",NS)}
        for key in ("Title","Heading1","Heading2","Normal"):
            assert key in ids,("missing native style",key)
        for key in ("Heading1","Heading2"):
            assert ids[key].find("w:pPr/w:keepNext",NS) is not None,("stranded-heading protection",key)
        titles=native_paragraphs(doc,"Title")
        h1=native_paragraphs(doc,"Heading1");h2=native_paragraphs(doc,"Heading2")
        assert len(titles)==1 and "Интегралы и матрицы" in text(titles[0])
        assert [text(v) for v in h1]==["1. Матрицы","2. Определённый интеграл"]
        assert [text(v) for v in h2]==["Пример вычисления","Решённая задача","Самопроверка"]
        bold=[text(n) for n in doc.findall(".//w:r",NS) if n.find("w:rPr/w:b",NS) is not None]
        assert any("Определитель" in v for v in bold) and any("Итог:" in v for v in bold)
        assert len(doc.findall(".//w:pPr/w:numPr",NS))>=5,"lists should be native, not typed prefix"
        numbering=parsed["word/numbering.xml"]
        nums={n.get(q("numId")) for n in numbering.findall("w:num",NS)}
        for p in doc.findall(".//w:pPr/w:numPr/w:numId",NS): assert p.get(q("val")) in nums
        t=doc.find(".//w:tbl",NS)
        assert t is not None
        rows=t.findall("w:tr",NS)
        assert len(rows)==4
        assert [text(tc) for tc in rows[0].findall("w:tc",NS)]==["Обозначение","Значение","Результат"]
        assert [text(tc) for tc in rows[-1].findall("w:tc",NS)]==["x","0 < x < 1","x² < x & x > 0"]
        assert rows[0].find("w:trPr/w:tblHeader",NS) is not None
        grid=t.findall("w:tblGrid/w:gridCol",NS)
        assert len(grid)==3 and all(int(c.get(q("w"),"0"))>0 for c in grid)
        size=sect.find("w:pgSz",NS);margins=sect.find("w:pgMar",NS)
        assert size is not None and margins is not None
        width=int(size.get(q("w")))-int(margins.get(q("left")))-int(margins.get(q("right")))
        assert 0<sum(int(c.get(q("w"))) for c in grid)<=width+1
        math=doc.findall(".//m:oMath",NS)
        assert len(math)>=4,(path,len(math))
        assert len(doc.findall(".//m:f",NS))>=2 and doc.find(".//m:rad",NS) is not None
        matrix=doc.find(".//m:m",NS)
        assert matrix is not None
        matrix_rows=matrix.findall("m:mr",NS)
        assert len(matrix_rows)==2
        assert [[text(c) for c in row.findall("m:e",NS)] for row in matrix_rows]==[["1","2"],["3","4"]]
        assert any("∫" in text(m) for m in math)
        assert "Проверка:" in alltext and "Итог:" in alltext
        assert r"\begin{pmatrix}" not in alltext and r"\frac{1}{3}" not in alltext and "**" not in alltext
        print(f"PASS {path.name}: native Title/H1/H2, bold/lists/table header and fit, ≥4 OMML maths, exact 2×2 matrix, linked styles/numbering/footer, no raw supported TeX or page markers")
folder=Path(sys.argv[1])
inspect(folder/"structured-math.docx",paged=True)
inspect(folder/"structured-chat.docx")
inspect(folder/"unsupported-math.docx",unsupported=True)
