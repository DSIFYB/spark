"""One independent summary per local diagnostic export or rounds.jsonl.
No prompts, model IDs or raw errors are printed. Never deduplicate attempts.
"""
import json
import re
import sys
from collections import Counter
from pathlib import Path
from statistics import median


def summarize(path):
    data = path.read_text()
    omitted = None
    if path.suffix == ".jsonl":
        rows = [json.loads(line) for line in data.splitlines() if line.strip()]
    else:
        snapshot = json.loads(data)
        if snapshot.get("schema") != "spark-api-diagnostics-v2":
            raise ValueError("Expected Spark diagnostics v2 or rounds.jsonl")
        omitted = snapshot["omitted_records"]
        rows = [r for r in snapshot["records"] if r["operation"] in ("chat","native","work")]
    if not rows or any("round" not in r and "request_id" not in r for r in rows):
        raise ValueError("No compatible API attempts")
    codes, efforts = Counter(), Counter()
    seen, models = set(), set()
    duplicates = conflicts = wire_high = failed = 0
    values = {k: [] for k in ("ttft_ms","request_ms","delivery_ms","input_tokens","output_tokens")}
    for r in rows:
        key = (r.get("id",r.get("scenario")),r.get("round",r.get("request_id")))
        duplicates += key in seen
        seen.add(key)
        model = r.get("model",r.get("model_alias"))
        if model:
            models.add(model)
        conflicts += bool(r.get("model_alias_conflict") or r.get("model_conflict")
                          or r.get("known_expected_alias") is False)
        status = r.get("http_status",(r.get("transport") or {}).get("http_status"))
        codes[str(status) if isinstance(status,int) else "unknown"] += 1
        failed += bool((status is not None and not 200 <= status < 300) or
                       r.get("success") is False or r.get("outcome","ok") != "ok" or r.get("error_type"))
        effort = r.get("sent_reasoning_effort",r.get("sent_effort"))
        efforts[effort if effort in ("high","low","medium","xhigh","max","ultra","none","minimal") else "unknown"] += 1
        # GateToolsRunner and GateVisualRunner only hash a complete request
        # after comparing the serialized model and reasoning_effort to High.
        wire_high += bool(effort == "high" and r.get("phase") and
                          re.fullmatch("[a-f0-9]{64}",r.get("body_sha256_without_model") or ""))
        delivery = r.get("delivery",r)
        usage = r.get("usage") or r
        for k,v in zip(values, (delivery.get("first_text_ms",r.get("first_content_ms")),
                               r.get("duration_ms",r.get("total_ms",r.get("ms"))),
                               delivery.get("text_delivery_span_ms"),
                               usage.get("input_tokens"),usage.get("output_tokens"))):
            if isinstance(v,(int,float)) and v >= 0:
                values[k].append(v)
    stats = {k:{"n":len(v),"median":median(v) if v else None,"sum":sum(v) if v else None}
             for k,v in values.items()}
    return dict(calls=len(rows),omitted_records=omitted,repeated_ids=duplicates,
                observed_models=len(models),alias_conflicts=conflicts,failed=failed,
                http=codes,sent_effort=efforts,wire_high_confirmed=wire_high,**stats)


if __name__=="__main__":
    if len(sys.argv)<2:
        sys.exit("Pass one or more diagnostic JSON files or rounds.jsonl in comparison order")
    print(json.dumps([summarize(Path(p)) for p in sys.argv[1:]],indent=2))
