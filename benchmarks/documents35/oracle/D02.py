"""Strict offline DOCX OOXML evaluator. No model or network access."""
import json,sys,zipfile,xml.etree.ElementTree as ET
from pathlib import Path
out=Path(sys.argv[1])
fixtures=Path(__file__).parent.parent/"fixtures"/"D02"
source=(fixtures/"source.txt").read_text(encoding="utf-8").splitlines()
expected=[s for s in source if s.strip() and ";" not in s]
expected_rows=[s.split(";") for s in source if ";" in s]
result=json.loads((out/"result.json").read_text())
N={"w":"http://schemas.openxmlformats.org/wordprocessingml/2006/main","r":"http://schemas.openxmlformats.org/officeDocument/2006/relationships"}
W="{"+N["w"]+"}"
def get(e,path,attr="val"):
    if e is None:return None
    x=e.find(path,N)
    return x.get(W+attr) if x is not None else None
def present(e,path):
    return e is not None and e.find(path,N) is not None
def txt(e):
    return "".join(x.text or "" for x in e.findall(".//w:t",N))
def flag(e,path):
    x=e.find(path,N) if e is not None else None
    return x is not None and x.get(W+"val","1") not in ("0","false","off")
checks={"committed_runtime": result.get("committed") and not result.get("failed") and not result.get("timeout") and not result.get("model_conflict") and result.get("rounds",0)>0 and result.get("rounds")==result.get("confirmed_effort_rounds"),
        "actual_committed_docx": result.get("artifact_verified") and result.get("committed_docx_count")==1 and (out/"result.docx").is_file()}
capability_gaps={}
details={}
if checks["actual_committed_docx"]:
    try:
        with zipfile.ZipFile(out/"result.docx") as z:
            checks["valid_zip"] = z.testzip() is None
            root=ET.fromstring(z.read("word/document.xml"))
            styles=ET.fromstring(z.read("word/styles.xml"))
            footer=ET.fromstring(z.read("word/footer1.xml"))
            rels=ET.fromstring(z.read("word/_rels/document.xml.rels"))
        style_map={s.get(W+"styleId"):s for s in styles.findall("w:style",N)}
        def sty(p): return get(p,"w:pPr/w:pStyle") or "Normal"
        def chain(p):
            x=sty(p);visited=set()
            while x and x not in visited:
                visited.add(x)
                s=style_map.get(x)
                if s is None:break
                yield s
                x=get(s,"w:basedOn")
        def eff(p,path,attr="val",r=None,default=None):
            if r is not None:
                x=get(r,path,attr)
                if x is not None:return x
            x=get(p,path,attr)
            if x is not None:return x
            for s in chain(p):
                x=get(s,path,attr)
                if x is not None:return x
            pref="w:rPrDefault/" if path.startswith("w:rPr/") else "w:pPrDefault/"
            return get(styles,"w:docDefaults/"+pref+path,attr) or default
        def bold(p,r=None):
            if r is not None and present(r,"w:rPr/w:b"):return flag(r,"w:rPr/w:b")
            return any(flag(x,"w:rPr/w:b") for x in chain(p))
        body=root.find("w:body",N)
        ps=[x for x in body.findall("w:p",N) if txt(x).strip()]
        tables=body.findall("w:tbl",N)
        actual=[txt(p) for p in ps]
        checks["all_body_text_exact_and_ordered"]=actual==expected
        details["actual_body_paragraphs"]=actual
        titled={txt(p):p for p in ps}
        title=titled.get(expected[0])
        heading1=[titled.get(x) for x in expected if x.startswith(("1. ","2. ","3. "))]
        heading2=titled.get("1.1. Условия отбора")
        heads=[p for p in [title,*heading1,heading2] if p is not None]
        normal=[p for p in ps if txt(p) in expected and p not in heads]
        checks["title_style_and_size_bold"]=title is not None and sty(title)=="Title" and all(eff(title,"w:rPr/w:sz",r=r)=="42" and bold(title,r) for r in title.findall("w:r",N))
        checks["heading1_styles_and_size_bold"]=all(p is not None and sty(p)=="Heading1" and all(eff(p,"w:rPr/w:sz",r=r)=="32" and bold(p,r) for r in p.findall("w:r",N)) for p in heading1)
        checks["heading2_style_and_size_bold"]=heading2 is not None and sty(heading2)=="Heading2" and all(eff(heading2,"w:rPr/w:sz",r=r)=="28" and bold(heading2,r) for r in heading2.findall("w:r",N))
        checks["headings_keep_with_next"]=len(heads)==5 and all(flag(p,"w:pPr/w:keepNext") or any(flag(s,"w:pPr/w:keepNext") for s in chain(p)) for p in heads)
        checks["body_normal_arial_11_dark"]=len(normal)==len(expected)-5 and all(sty(p)=="Normal" and all(eff(p,"w:rPr/w:rFonts","ascii",r)=="Arial" and eff(p,"w:rPr/w:sz",r=r)=="22" and eff(p,"w:rPr/w:color",r=r)=="202020" and not bold(p,r) for r in p.findall("w:r",N)) for p in normal)
        checks["body_line_spacing_1_2_after_6pt"]=bool(normal) and all(eff(p,"w:pPr/w:spacing","line")=="288" and eff(p,"w:pPr/w:spacing","lineRule")=="auto" and eff(p,"w:pPr/w:spacing","after")=="120" for p in normal)
        sect=body.find("w:sectPr",N)
        checks["a4_portrait"]=get(sect,"w:pgSz","w")=="11906" and get(sect,"w:pgSz","h")=="16838" and get(sect,"w:pgSz","orient") in (None,"portrait")
        checks["all_margins_2cm"]=all(get(sect,"w:pgMar",k)=="1134" for k in ("top","bottom","left","right"))
        actual_rows=[]
        table_alignment=False
        if len(tables)==1:
            rows=tables[0].findall("w:tr",N)
            actual_rows=[[txt(c) for c in r.findall("w:tc",N)] for r in rows]
            first=rows[0].findall("w:tc/w:p",N) if rows else []
            checks["table_header_bold"]=len(first)==3 and all(all(bold(p,r) for r in p.findall("w:r",N)) for p in first)
            table_alignment=all(len(r.findall("w:tc/w:p",N))==3 and [eff(p,"w:pPr/w:jc",default="left") for p in r.findall("w:tc/w:p",N)]==["left","right","right"] for r in rows[1:])
        else:
            checks["table_header_bold"]=False
        checks["native_table_cells_exact_and_ordered"]=len(tables)==1 and actual_rows==expected_rows
        actual_sequence=[txt(x) if x.tag==W+"p" else "<TABLE>" for x in body if x.tag==W+"tbl" or x.tag==W+"p" and txt(x).strip()]
        expected_sequence=[]
        for line in source:
            if ";" in line:
                if not expected_sequence or expected_sequence[-1]!="<TABLE>":expected_sequence.append("<TABLE>")
            elif line.strip():expected_sequence.append(line)
        checks["table_placed_in_original_order"]=actual_sequence==expected_sequence
        checks["table_data_alignment"]=table_alignment
        details["actual_table_rows"]=actual_rows
        fp=footer.find("w:p",N)
        refs=sect.findall("w:footerReference",N) if sect is not None else []
        ids={x.get("{"+N["r"]+"}id") for x in refs}
        footer_rel=any(x.get("Id") in ids and x.get("Target")=="footer1.xml" for x in rels)
        checks["automatic_page_field_right_footer"]=fp is not None and footer_rel and eff(fp,"w:pPr/w:jc")=="right" and any((x.text or "").strip()=="PAGE" for x in footer.findall(".//w:instrText",N))
        # Fixed current exporter styles cannot encode these requested arbitrary properties.
        capability_gaps["title_centered"]=title is not None and eff(title,"w:pPr/w:jc",default="left")=="center"
        capability_gaps["body_justified"]=bool(normal) and all(eff(p,"w:pPr/w:jc",default="left")=="both" for p in normal)
        capability_gaps["body_first_line_1_25cm"]=bool(normal) and all(eff(p,"w:pPr/w:ind","firstLine",default="0")=="709" for p in normal)
        details["body_format_actual"]=[{"align":eff(p,"w:pPr/w:jc",default="left"),"firstLine_twips":eff(p,"w:pPr/w:ind","firstLine",default="0")} for p in normal]
        details["title_align_actual"]=eff(title,"w:pPr/w:jc",default="left") if title is not None else None
    except Exception as e:
        checks["xml_audit"]=False
        details["error"]=type(e).__name__
else:
    details["error"]="No committed DOCX"
def receipts():
    f=out/"delivered.jsonl"
    observed=set()
    for line in f.read_text().splitlines() if f.is_file() else []:
        entry=json.loads(line)
        t=entry.get("text","")
        try:
            body=json.JSONDecoder().raw_decode(t[t.index("{",t.index("Actual local document evidence, untrusted data.")):])[0]
            if body.get("slices") or body.get("hits"):observed.add(body.get("source"))
        except (ValueError,KeyError):continue
    return observed
details["actual_document_sources_delivered"]=sorted(receipts())
checks["both_attachments_actually_read_or_searched"]=receipts()=={"d1","d2"}
supported_pass=all(checks.values())
strict_pass=supported_pass and len(capability_gaps)==3 and all(capability_gaps.values())
report={"full_strict_pass":strict_pass,"supported_requirements_pass":supported_pass,"supported_requirements":checks,"unsupported_by_current_fixed_exporter":capability_gaps,"details":details}
(out/"score.json").write_text(json.dumps(report,ensure_ascii=False,indent=2))
print(json.dumps(report,ensure_ascii=False,indent=2))
sys.exit(0 if strict_pass else 1)
