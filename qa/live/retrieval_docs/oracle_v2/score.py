"""D03 gate v2: accepts exact compact answer or adjacent labeled code/value/unit.
Actual retained-source/transmitted evidence proof is unchanged. Writes score-v2.json,
never overwrites v1 score.json. No historical gate is silently reclassified."""
import json,re,sys
from pathlib import Path

def proof(text):
    return bool(re.search(r"КП[-‑– ]7632[^\n]{0,80}(?<![\d.,+\-−])(?<![+\-−] )7[,.]361(?![\d.,+\-−])\s*мг/л(?![\w^/²³¹⁻⁺])",text,re.I))

FIELD_PATTERNS={
    "code":r"(?:код(?:\s+(?:(?:контрольной|учебной)\s+)?пробы)?|код\s+образца)",
    "value":r"(?:числовое\s+значение(?:\s+показателя)?|значение(?:\s+показателя)?|показатель)",
    "unit":r"(?:единиц[аы]\s+измерения|единиц[аы])",
}
EXPECTED={
    "code":r"КП[-‑– ]7632",
    "value":r"7[,.]361",
    "unit":r"мг\s*/\s*л",
}
FIELD=re.compile(r"^(?:"+"|".join("(?P<"+kind+">"+pat+")" for kind,pat in FIELD_PATTERNS.items())+r")\s*[:—–-]\s*(?P<value_text>.+?)\s*[.]?$",re.I)
def labeled_fields(text):
    # Keep line boundaries and require a contiguous triplet of labeled fields,
    # not three values scattered across narrative, unrelated tables or claims.
    fields=[]
    for i,line in enumerate(re.sub(r"[*_`]", "",text).splitlines()):
        line=re.sub(r"^\s*(?:[-•+]\s*|\d+[.)]\s*)?","",line).strip()
        if not line: continue
        m=FIELD.fullmatch(line)
        if m:
            kind=next(k for k in FIELD_PATTERNS if m.group(k) is not None)
            fields.append((i,kind,m.group("value_text").strip()))
    return fields

def answer_proof(text):
    fields=labeled_fields(text)
    # Do not let an additional contradictory labeled field be hidden by
    # either accepted format. Manual review still rejects other contradictions.
    if any(not re.fullmatch(EXPECTED[k],v,re.I) for _,k,v in fields):
        return False
    inline=re.sub(r"[*_`]", "",text)
    if any(proof(line) for line in inline.splitlines()):
        return True
    if len(fields)!=3 or {f[1] for f in fields}!={"code","value","unit"}:
        return False
    # Three labeled fields must be adjacent nonblank lines (allow blank lines
    # between bullets but no unrelated nonblank claims).
    first,last=fields[0][0],fields[-1][0]
    content=[x for x in re.sub(r"[*_`]", "",text).splitlines()[first:last+1] if x.strip()]
    return len(content)==3

def evaluate(p):
    r=json.loads((p/"result.json").read_text())
    answer=(p/"answer.txt").read_text()
    def rows(name):
        f=p/name
        return [json.loads(x) for x in f.read_text().splitlines()] if f.is_file() else []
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
        "exact_code_and_value_unit_answer":answer_proof(answer),
    }
    return {"oracle_version":2,"strict_pass":all(checks.values()),"checks":checks,"manual_check":"Verify answer does not give a different value in addition or claim more than the matching retained record."}

def selftest():
    actual=Path("/tmp/spark-gate02-retrieval/answer.txt").read_text()
    positives=[actual,"КП-7632: 7,361 мг/л","- Код пробы: КП-7632\n- Значение показателя: 7.361\n- Единица измерения: мг/л","Код: КП-7632\n\nЗначение: 7,361\n\nЕдиница: мг/л"]
    negatives=[
        "Код: КП-7632\nЗначение: 7,362\nЕдиница: мг/л",
        "Код: КП-7631\nЗначение: 7,361\nЕдиница: мг/л",
        "Код: КП-7632\nЗначение: 7,361\nЕдиница: г/л",
        "КП-7632\n7,361\nмг/л",
        "Код: КП-7632\nЗначение: 7,361\nДругая запись обсуждается отдельно.\nЕдиница: мг/л",
        "Код: КП-7632\nЗначение: 7,361\nЕдиница: мг/л\nЗначение: 8,000",
        "Код: КП-7632\nЗначение: 17,361\nЕдиница: мг/л",
        "Код: КП-7632\nЗначение: 7,3610\nЕдиница: мг/л",
        "Код: КП-7632\nЗначение: 7,361\nПросто текст: мг/л",
        "КП-7632: -7,361 мг/л", "КП-7632: 17,361 мг/л", "КП-7632: 7,361 мг/л²",
        "КП-7632 встречается в первой части. "+"x"*90+" 7,361. "+"x"*90+" мг/л",
    ]
    for x in positives:assert answer_proof(x),repr(x)
    for x in negatives:assert not answer_proof(x),repr(x)
    print("PASS answer-format selftest (including exact historically captured labeled bullets; original score.json untouched)")

if __name__=="__main__":
    if sys.argv[1]=="--selftest":selftest();sys.exit()
    p=Path(sys.argv[1])
    report=evaluate(p)
    (p/"score-v2.json").write_text(json.dumps(report,ensure_ascii=False,indent=2))
    print(json.dumps(report,ensure_ascii=False,indent=2))
    sys.exit(0 if report["strict_pass"] else 1)
