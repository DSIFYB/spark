"""Schema checks only. These rows are never release evidence."""
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from metrics import summarize

with TemporaryDirectory() as d:
    p=Path(d)/"capture.json"
    records=[dict(request_id=i,operation="chat",duration_ms=80,http_status=s,
                  sent_reasoning_effort="high",model_alias="A",outcome="error")
             for i,s in enumerate((502,504))]
    records.extend([dict(request_id=2,operation="local_action"),
                    dict(request_id=3,operation="native",model_alias="B",http_status=200,
                         delivery=dict(first_text_ms=10,text_delivery_span_ms=4),
                         usage=dict(input_tokens=6,output_tokens=2))])
    p.write_text(json.dumps(dict(schema="spark-api-diagnostics-v2",omitted_records=7,records=records)))
    r=summarize(p)
    assert r["calls"]==3 and r["omitted_records"]==7 and r["observed_models"]==2
    assert r["http"]=={"502":1,"504":1,"200":1} and r["failed"]==2
    assert r["input_tokens"]["n"]==1 and r["delivery_ms"]["median"]==4 and r["ttft_ms"]["median"]==10
    assert r["wire_high_confirmed"]==0 and r["sent_effort"]["unknown"]==1
    p=Path(d)/"rounds.jsonl"
    row=dict(id="V02",round=1,sent_effort="high",phase="answer",total_ms=17,
             body_sha256_without_model="a"*64,output_tokens=5)
    p.write_text(json.dumps(row)+"\n"+json.dumps(dict(row,body_sha256_without_model=None,model_conflict=True)))
    r=summarize(p)
    assert r["calls"]==2 and r["repeated_ids"]==r["wire_high_confirmed"]==r["alias_conflicts"]==1
    assert r["ttft_ms"]["median"] is None and r["output_tokens"]["sum"]==10
print("PASS missing usage, duplicate attempts, wire coverage, 502/504 and model conflicts")
