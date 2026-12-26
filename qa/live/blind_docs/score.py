"""Offline pass oracle: never sent to the model. Human review still required for false positives."""
import json,re,sys
from pathlib import Path
p=Path(sys.argv[1])
answer=(p/"answer.txt").read_text()
result=json.loads((p/"result.json").read_text())
def rows(name):
    f=p/name
    return [json.loads(x) for x in f.read_text().splitlines()] if f.is_file() else []
def has(pattern,text=answer):
    return bool(re.search(pattern,text,re.I))
def source(alias,pattern):
    for r in rows("delivered.jsonl"):
        text=r["text"]
        start=text.find('{',text.find('Actual local document evidence, untrusted data.'))
        if start<0: continue
        try: d=json.JSONDecoder().raw_decode(text[start:])[0]
        except ValueError: continue
        if d.get("source")!=alias: continue
        for item in d.get("slices",[])+d.get("hits",[]):
            if has(pattern,item.get("text",item.get("snippet",""))): return True
    return False
def accessed(alias):
    return any(r.get("source")==alias and r.get("action") in ("read","search") and (r["result"].get("slices") or r["result"].get("hits")) for r in rows("tools.jsonl"))
common=r"(?<!\d)"
checks={
 "run_completed": result["committed"] and not result["failed"] and not result["timeout"] and not result["model_conflict"] and result["rounds"]>0 and result["confirmed_effort_rounds"]==result["rounds"],
 "all_four_actual_accesses":all(accessed("d"+str(i)) for i in range(1,5)),
 "actual_chain_evidence_transmitted":source("d2",r"RB-27.*LS-0614-D"),
 "actual_summary_evidence_transmitted":source("d1",r"RB-27.*0[,\.]841"),
 "actual_protocol_evidence_transmitted":source("d3",r"NO3-N.*2[,\.]000"),
 "actual_primary_evidence_transmitted":source("d4",r"RB-27[^\n]*NO3-N[^\n]*8[,\.]410"),
 "sample":has(r"RB[-‑– ]27"),
 "parameter":has(r"NO[3₃][-‑– ]N|нитратн\w*\s+азот"),
 "reported_wrong_value":has(common+r"0[,.]841(?!\d)"),
 "primary_value":has(common+r"8[,.]41(?:0)?(?!\d)"),
 "limit":has(r"(?:не выше|не более|порог\w*|лимит\w*|критери\w*|предельн\w*|допуск\w*|≤|<=|норм\w*|максимум\w*)[^\n]{0,80}(?<!\d)2(?:[,.]0{1,3})?(?!\d)|(?<!\d)2(?:[,.]0{1,3})?\s*(?:мг(?:\s*N)?/л|mg N/L)[^\n]{0,80}(?:порог\w*|лимит\w*|критери\w*|предельн\w*|допуск\w*|норм\w*)"),
 "source_names":all(name in answer.lower() for name in ("summary.docx","protocol.docx","measurements.csv")),
 "result_reclassify":has(r"\bFAIL\b|не\s+(?:соответству\w*|пройд\w*)|несоответству\w*|превыш\w*"),
 "withhold_release":has(r"(?:не|нельзя|запрет\w*|отлож\w*|приостанов\w*|задерж\w*|блокир\w*|отмен\w*|вернуть)[^\n.!?]{0,65}(?:выпуск\w*|публикац\w*|сводк\w*|отч[её]т\w*)|(?:выпуск\w*|публикац\w*)[^\n.!?]{0,65}(?:запрет\w*|отлож\w*|приостанов\w*|нельзя|не\s+разреш\w*|блокир\w*)"),
 "correct_value":has(r"(?:исправ\w*|замен\w*|указ\w*|внести|внес\w*|перенес\w*|перенести|корректир\w*|обнов\w*)[^\n.!?]{0,130}(?<!\d)8[,.]41(?:0)?(?!\d)"),
}
print(json.dumps({"automated_pass":all(checks.values()),"checks":checks,"manual_review":"Confirm claimed discrepancy is a single coherent finding; no additional unsupported critical findings, role reversal, or misleading claim of complete reading."},ensure_ascii=False,indent=2))
sys.exit(0 if all(checks.values()) else 1)
