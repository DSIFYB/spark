#!/usr/bin/env python3
"""Offline compare *matched*, fresh paired16 High runs. Emits metrics-only JSON.
Example: compare-model-high.py --dataset high100-tasks.jsonl \
    --run DeepSeek=/tmp/ds --run Kimi=/tmp/kimi --run Sol=/tmp/sol --run Astra=/tmp/astra
First --run is the ratio/delta reference; no credentials, provider calls, or raw text.
"""
import argparse
import collections
import hashlib
import json
import math
import re
import sys
from pathlib import Path

COMPLETE = {"ok", "answer_mismatch", "tool_failed", "effort_mismatch", "model_conflict", "model_mismatch"}
STATUS = COMPLETE | {"generation_failed", "runner_error", "budget_stop", "timeout", "no_model", "interrupted_previous_run"}
MODEL_IDS = {"deepseek-v4.1-flash-1214", "kimi-k3.2-flash", "gpt-6.2-sol", "gpt-6.3-astra"}
HASH = re.compile(r"[a-f0-9]{64}")
LABEL = re.compile(r"[A-Za-z0-9_.-]{1,60}")
ID = re.compile(r"H\d{3}")

def require(value):
    if not value:
        raise ValueError("invalid or unmatched benchmark inputs")

def read(path, lines=False, optional=False):
    if optional and not path.exists():
        return [] if lines else {}
    require(path.is_file() and path.stat().st_size <= 8_000_000)
    if not lines:
        doc = json.loads(path.read_text(encoding="utf-8"))
        require(isinstance(doc, dict))
        return doc
    result = []
    with path.open(encoding="utf-8") as f:
        for line in f:
            require(len(line) <= 64_000 and len(result) < 1500)
            if line.strip():
                row = json.loads(line)
                require(isinstance(row, dict))
                result.append(row)
    return result

def number(v):
    return float(v) if type(v) in (float, int) and math.isfinite(v) else None

def measure(r, k):
    n = number(r.get(k))
    return n if n is not None and n >= 0 else None

def dist(values):
    data = sorted(v for v in values if v is not None)
    if not data:
        return {"n": 0, "median": None, "p90": None}
    def pct(p):
        h = (len(data)-1)*p
        i = int(h)
        return round(data[i]+(data[min(i+1,len(data)-1)]-data[i])*(h-i),3)
    return {"n": len(data), "median": pct(.5), "p90": pct(.9)}

def rowdist(rows, key):
    return dist(measure(r,key) for r in rows)

def tokens(rows, key):
    known = [v for r in rows if (v := measure(r,key)) is not None]
    return {"known_sum": int(sum(known)), "rounds_reported":len(known),
            "rounds_unknown":len(rows)-len(known), "per_round":dist(known)}

def index(rows, *keys):
    result = {}
    for r in rows:
        k = tuple(r.get(key) for key in keys)
        require(k not in result and all(x is not None for x in k))
        result[k] = r
    return result

def groups(rows):
    result = collections.defaultdict(list)
    for r in rows:
        result[r["id"]].append(r)
    return result

def task_completed(row):
    return row.get("committed") is True and row.get("status") in COMPLETE

def task_strict(row):
    return task_completed(row) and row.get("status")=="ok" and row.get("answer_check") is not False and row.get("expected_tool_present") is True

def completed_round(r):
    code = measure(r,"http_status")
    return code is not None and 200<=code<300 and r.get("outcome")=="ok" and r.get("output_truncated") is not True

def shape(r):
    h = r.get("body_sha256_without_model")
    return h if isinstance(h,str) and HASH.fullmatch(h) else None

def subgroup(ds):
    # Not actual Work UI; this mixed slice merely exercises longer/tool-capable tasks.
    return "chat" if ds.get("mode")=="chat" and ds.get("tools")=="none" else "work_proxy"

class Run:
    def __init__(self, path, dataset, sha):
        self.meta = read(path/"run-config.json")
        self.ids = self.meta.get("selected_ids")
        require(isinstance(self.ids,list) and len(self.ids)==16 and len(set(self.ids))==16
                and all(i in dataset for i in self.ids) and self.meta.get("planned_tasks")==16
                and self.meta.get("paired16") is True and self.meta.get("dataset_sha256")==sha
                and self.meta.get("effort")=="high" and self.meta.get("temperature") is None
                and measure(self.meta,"frozen_clock_ms") is not None)
        self.model = self.meta.get("model")
        require(self.model in MODEL_IDS)
        rows = read(path/"tasks.jsonl",True,True)
        rs = read(path/"rounds.jsonl",True,True)
        ts = read(path/"tools.jsonl",True,True)
        for r in rows+rs+ts:
            require(r.get("id") in self.ids and r.get("model")==self.model)
        for r in rows:
            d=dataset[r["id"]]
            require(all(r.get(k)==d.get(k) for k in ("category","mode","tools")))
        self.tasks={k[0]:r for k,r in index(rows,"id").items()}
        index(rs,"id","round")
        self.rounds=groups(rs)
        self.tools=groups(ts)
        self.dataset=dataset
        self.summary=read(path/"summary.json",optional=True)
        if self.summary:
            require(self.summary.get("model")==self.model and self.summary.get("effort")=="high")
    def row(self,i):
        return self.tasks.get(i,{})
    def unexpected_artifact(self,i):
        d=self.dataset[i]; expected=d.get("expected_tool")
        return any(isinstance(t.get("tool"),str) and t["tool"].startswith("artifact_")
                   and t["tool"]!=expected and t.get("ok") is True for t in self.tools[i])
    def policy_ok(self,i):
        return task_strict(self.row(i)) and not self.unexpected_artifact(i)
    def first_shape(self,i):
        return shape(next((r for r in self.rounds[i] if r.get("round")==1),{}))
    def stats(self, ids):
        rows=[self.row(i) for i in ids if i in self.tasks]
        rounds=[r for i in ids for r in self.rounds[i]]
        ok_rounds=[r for r in rounds if completed_round(r)]
        expected_ids=[i for i in ids if self.dataset[i].get("expected_tool") is not None]
        def expected_check(name):
            chosen=[i for i in expected_ids if name(self.dataset[i]["expected_tool"])]
            passed=[i for i in chosen if self.row(i).get("expected_tool_present") is True
                    and any(t.get("tool")==self.dataset[i]["expected_tool"] and t.get("ok") is True for t in self.tools[i])]
            return {"expected":len(chosen),"logged_success":len(passed),"missing_or_failed":len(chosen)-len(passed)}
        calc_ids=[i for i in ids if self.dataset[i].get("tools")=="calculator"]
        checkkind = lambda i:self.dataset[i].get("expected","").split(":",1)[0]
        exact=[i for i in ids if checkkind(i)=="exact"]
        contains=[i for i in ids if checkkind(i)=="contains"]
        nonempty=[i for i in ids if checkkind(i)=="nonempty"]
        return {
            "planned":len(ids),"recorded":len(rows),"not_recorded":len(ids)-len(rows),
            "completed":sum(task_completed(r) for r in rows),
            "strict_runner_ok":sum(task_strict(r) for r in rows),
            "policy_strict_ok":sum(self.policy_ok(i) for i in ids),
            "status":dict(collections.Counter(r.get("status") if r.get("status") in STATUS else "unknown" for r in rows)),
            "objective_checks":{"exact_n":len(exact),"exact_text_match":sum(self.row(i).get("answer_exact_format") is True for i in exact),
                "exact_runner_accept":sum(self.policy_ok(i) for i in exact),"contains_n":len(contains),
                "contains_marker_match":sum(self.row(i).get("answer_check") is True for i in contains),
                "nonempty_smoke_n":len(nonempty),"nonempty_smoke_ok":sum(self.policy_ok(i) for i in nonempty),
                "typed_calc_n":len(calc_ids),"typed_calc_correct":sum(self.row(i).get("calculator_value_correct") is True for i in calc_ids),
                "typed_calc_incorrect":sum(self.row(i).get("calculator_value_correct") is False for i in calc_ids),
                "typed_calc_unknown":sum(self.row(i).get("calculator_value_correct") is None for i in calc_ids)},
            "tools":{"all":expected_check(lambda t:True),"route":expected_check(lambda t:t=="route"),
                "weather":expected_check(lambda t:t=="weather"),"search":expected_check(lambda t:t=="search"),
                "calculator":expected_check(lambda t:t=="calculator"),"artifact":expected_check(lambda t:t.startswith("artifact_")),
                "widget_parser":expected_check(lambda t:t=="widget"),
                "unexpected_artifact_tasks":sum(self.unexpected_artifact(i) for i in ids),
                "failed_logged_calls":sum(t.get("ok") is False for i in ids for t in self.tools[i])},
            "task_total_ms_completed":rowdist([r for r in rows if task_completed(r)],"total_ms"),
            "task_total_ms_policy_strict":rowdist([self.row(i) for i in ids if self.policy_ok(i)],"total_ms"),
            "task_total_ms_all_recorded":rowdist(rows,"total_ms"),"task_round_count":rowdist(rows,"round_count"),
            "rounds":{"attempts":len(rounds),"complete":len(ok_rounds),
                "sent_high":sum(r.get("sent_effort")=="high" for r in rounds),
                "sent_other":sum(r.get("sent_effort") not in (None,"high") for r in rounds),
                "sent_effort_unknown":sum(r.get("sent_effort") is None for r in rounds),
                "reported_high":sum(r.get("reported_effort")=="high" for r in rounds),
                "reported_effort_unknown":sum(r.get("reported_effort") is None for r in rounds),
                "model_alias_conflicts":sum(r.get("model_alias_conflict") is True for r in rounds),
                "alias_exact":sum(r.get("reported_model_present") is True and r.get("alias_equals_requested") is True for r in rounds),
                "alias_known_expected":sum(r.get("known_expected_alias") is True for r in rounds),
                "alias_unknown":sum(r.get("known_expected_alias") is None for r in rounds),
                "alias_other":sum(r.get("known_expected_alias") is False for r in rounds),
                "truncated":sum(r.get("output_truncated") is True for r in rounds),
                "reasoning_field_observed":sum(r.get("reasoning_observed") is True for r in rounds),
                **{k:rowdist(ok_rounds,k) for k in ("total_ms","header_ms","first_text_ms")},
                **{k:tokens(rounds,k) for k in ("input_tokens","output_tokens","cached_tokens")},
                "cache_positive_rounds":sum((measure(r,"cached_tokens") or 0)>0 for r in rounds)},
        }

def comparison(ref, run, ids):
    shapes={"equal":0,"different":0,"unknown":0}
    paired=[]
    for i in ids:
        a,b=ref.row(i),run.row(i)
        x,y=ref.first_shape(i),run.first_shape(i)
        same=x==y if x is not None and y is not None else None
        shapes["unknown" if same is None else "equal" if same else "different"]+=1
        if not (task_completed(a) and task_completed(b)):continue
        x,y=measure(a,"total_ms"),measure(b,"total_ms")
        if x is None or y is None:continue
        paired.append({"id":i,"category":ref.dataset[i]["category"],"same_first_body_without_model":same,
                       "reference_ms":round(x,3),"candidate_ms":round(y,3),"delta_ms":round(y-x,3),
                       "candidate_over_reference":round(y/x,5) if x>0 else None,
                       "both_policy_strict":ref.policy_ok(i) and run.policy_ok(i)})
    def pairdist(rows):
        return {"pairs":len(rows),
                "delta_ms":dist(r["delta_ms"] for r in rows),
                "candidate_over_reference":dist(r["candidate_over_reference"] for r in rows),
                "candidate_faster":sum(r["delta_ms"]<0 for r in rows)}
    return {"initial_body_hashes":shapes,"both_completed_timing":pairdist(paired),
            "both_policy_strict_timing":pairdist([r for r in paired if r["both_policy_strict"]]),
            "matched_per_task":paired}

def rankings(runs,ids):
    # Use common completed rows only for a speed tie-break; quality counts use
    # every planned task. Incomplete runs remain listed but unranked.
    eligible=[name for name,r in runs.items() if set(ids)<=set(r.tasks)]
    common=[i for i in ids if eligible and all(task_completed(runs[n].row(i)) and measure(runs[n].row(i),"total_ms") is not None for n in eligible)]
    out=[]
    for name in eligible:
        r=runs[name]
        out.append({"name":name,"policy_strict_ok":sum(r.policy_ok(i) for i in ids),
                    "completed":sum(task_completed(r.row(i)) for i in ids),
                    "common_completed_median_ms":rowdist([r.row(i) for i in common],"total_ms")["median"]})
    out.sort(key=lambda x:(-x["policy_strict_ok"],-x["completed"],x["common_completed_median_ms"] if x["common_completed_median_ms"] is not None else math.inf))
    return {"tasks":len(ids),"common_completed_for_latency":len(common),"provisional_order":out,
            "unranked_incomplete_runs":[n for n in runs if n not in eligible]}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset",type=Path,required=True)
    parser.add_argument("--run",action="append",required=True,metavar="LABEL=DIR")
    args=parser.parse_args()
    require(len(args.run)>=2)
    dsrows=read(args.dataset,True)
    require(all(isinstance(r.get("id"),str) and ID.fullmatch(r["id"]) and isinstance(r.get("category"),str) and LABEL.fullmatch(r["category"]) for r in dsrows))
    dataset={k[0]:r for k,r in index(dsrows,"id").items()}
    sha=hashlib.sha256(args.dataset.read_bytes()).hexdigest()
    runs={}
    for spec in args.run:
        name,separator,path=spec.partition("=")
        require(separator and LABEL.fullmatch(name) and name not in runs)
        runs[name]=Run(Path(path),dataset,sha)
    require(len({r.model for r in runs.values()})==len(runs))
    reference,ref=next(iter(runs.items()))
    ids=ref.ids
    require(all(r.ids==ids and r.meta["frozen_clock_ms"]==ref.meta["frozen_clock_ms"] for r in runs.values()))
    cats={c:[i for i in ids if dataset[i]["category"]==c] for c in sorted({dataset[i]["category"] for i in ids})}
    slices={s:[i for i in ids if subgroup(dataset[i])==s] for s in ("chat","work_proxy")}
    result={"method":{"baseline_label":reference,"matched_planned_n":len(ids),"selected_ids":ids,
                      "category_counts":{k:len(v) for k,v in cats.items()},
                      "latency_unit":"ms wall-clock; provider/network/host combined",
                      "requested_effort":"high","temperature":None,"native_tools":False,
                      "paired_ratio_direction":"candidate / reference; below 1 is faster",
                      "ranking_rule":"policy-strict success, completion, then median on common completed rows; ties not definitive",
                      "caveats":["16 mixed tasks, 2 per category: not a representative accuracy benchmark",
                                 "Chat proxy = ordinary chat with no tools; Work proxy = agent or tool-capable rows, not actual Work UI",
                                 "Strict runner acceptance, exact formatting, marker checks, typed calculator receipts and nonempty smoke are different checks",
                                 "Tool artifacts tested at host encoder/parser boundary; no physical Android, interactive browser or executable-code proof",
                                 "Gateway reported model aliases/effort are unverified upstream identity; High is only a request field",
                                 "Sequential run time, provider load, cache, generated output length and intrinsically different tasks confound timings; descriptive not causal",
                                 "Token usage only when provider reported; unknown must not be interpreted as zero; output may include reasoning"]},
            "models":{name:{"requested_model":r.model,"workers":r.summary.get("workers"),"all":r.stats(ids),
                            "by_category":{c:r.stats(v) for c,v in cats.items()},
                            "by_practical_slice":{s:r.stats(v) for s,v in slices.items()}} for name,r in runs.items()},
            "paired_vs_baseline":{name:comparison(ref,r,ids) for name,r in runs.items() if name!=reference},
            "practical_default_ranking":{s:rankings(runs,v) for s,v in slices.items()}}
    print(json.dumps(result,ensure_ascii=False,indent=2,allow_nan=False))

if __name__=="__main__":
    try: main()
    except Exception as e:
        print(json.dumps({"comparison_success":False,"error_type":type(e).__name__}))
        sys.exit(1)
