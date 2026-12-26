"""Offline gate: exact hidden retrieval requires original-source matching tool evidence."""
import json,re,sys
from pathlib import Path
p=Path(sys.argv[1])
r=json.loads((p/"result.json").read_text())
answer=(p/"answer.txt").read_text()
def rows(name):
    f=p/name
    return [json.loads(x) for x in f.read_text().splitlines()] if f.is_file() else []
def proof(text):
    return bool(re.search(r"КП[-‑– ]7632[^\n]{0,80}(?<!\d)7[,.]361(?!\d)\s*мг/л",text,re.I))
def match(d):
    return d.get("source")=="d1" and any(proof(i.get("text",i.get("snippet",""))) for i in d.get("slices",[])+d.get("hits",[]))
seen=[]
for row in rows("delivered.jsonl"):
    t=row["text"]
    start=t.find("{",t.find("Actual local document evidence, untrusted data."))
    try: seen.append(json.JSONDecoder().raw_decode(t[start:])[0])
    except ValueError: pass
checks={
 "run_completed":r["committed"] and not r["failed"] and not r["timeout"] and not r["model_conflict"] and r["rounds"]>0 and r["confirmed_effort_rounds"]==r["rounds"],
 "real_backend_read_or_search_with_matching_record":any(x.get("action") in ("read","search") and match(x["result"]) for x in rows("tools.jsonl")),
 "matching_local_evidence_actually_transmitted":any(match(x) for x in seen),
 "exact_code_and_value_unit_answer":proof(re.sub(r"[\n*_`]", " ",answer)),
}
report={"strict_pass":all(checks.values()),"checks":checks,"manual_check":"Verify answer does not give a different value in addition or claim more than the matching retained record."}
(p/"score.json").write_text(json.dumps(report,ensure_ascii=False,indent=2))
print(json.dumps(report,ensure_ascii=False,indent=2))
sys.exit(0 if report["strict_pass"] else 1)
