#!/usr/bin/env python3
"""Offline, data-minimizing report for the HIGH 100-task benchmark.

Inputs: directory with sanitized tasks.jsonl, rounds.jsonl, tools.jsonl;
optional original workload JSONL (id/category/mode/tools/check kind used). Never import an API
client, look for a credential, or print prompts, responses or provider labels.
All latency intervals are wall-clock, not CPU measurements. Percentiles use
linear interpolation; correlations are descriptive Spearman ranks with ties.
"""
from __future__ import annotations
import argparse
import collections
import hashlib
import json
import math
import re
import statistics
from pathlib import Path

MAX_FILE = 8 * 1024 * 1024
MAX_LINE = 64 * 1024
MAX_ROWS = 1500
LABEL = re.compile(r"^[A-Za-z0-9_\-.]{1,60}$")
TASK_STATUS = {"ok", "answer_mismatch", "generation_failed", "budget_stop", "runner_error", "timeout", "no_model", "tool_failed", "interrupted_previous_run", "effort_mismatch", "model_mismatch"}
EXPECTED_EFFORT = "high"


def read_rows(path: Path, optional=False):
    if optional and not path.exists():
        return []
    if not path.is_file() or path.stat().st_size > MAX_FILE:
        raise ValueError(f"{path.name}: missing/non-file or file exceeds limit")
    rows = []
    with path.open(encoding="utf-8") as f:
        for i, line in enumerate(f, 1):
            if len(line.encode("utf-8")) > MAX_LINE or len(rows) >= MAX_ROWS:
                raise ValueError(f"{path.name}: bounded JSONL size exceeded")
            if not line.strip():
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                # A partially written tail may be found during an in-progress run.
                # Never echo the raw text or decoder's token.
                raise ValueError(f"{path.name}: invalid JSON at line {i}") from None
            if not isinstance(row, dict):
                raise ValueError(f"{path.name}: expected JSON object at line {i}")
            rows.append(row)
    return rows


def label(value):
    return value if isinstance(value, str) and LABEL.fullmatch(value) else "invalid-label"


def num(value):
    return float(value) if type(value) in (int, float) and math.isfinite(value) and value >= 0 else None


def metric(row, field):
    return num(row.get(field))


def int_count(value):
    n = num(value)
    return int(n) if n is not None and n.is_integer() else None


def pct(values, p):
    s = sorted(values)
    if not s:
        return None
    h = (len(s) - 1) * p
    lo = int(h)
    hi = min(lo + 1, len(s) - 1)
    return round(s[lo] + (s[hi] - s[lo]) * (h - lo), 3)


def distribution(values):
    v = [x for x in values if x is not None]
    return {"n": len(v), "median": pct(v, .5), "p90": pct(v, .9),
            "p95": pct(v, .95), "min": pct(v, 0), "max": pct(v, 1)}


def measures(rows, field):
    return distribution([metric(row, field) for row in rows])


def difference(row, a, b):
    x, y = metric(row, a), metric(row, b)
    return x - y if x is not None and y is not None and x >= y else None


def avg_ranks(values):
    order = sorted(range(len(values)), key=values.__getitem__)
    ranks = [0.0] * len(values)
    i = 0
    while i < len(order):
        j = i + 1
        while j < len(order) and values[order[j]] == values[order[i]]:
            j += 1
        average = (i + 1 + j) / 2
        for k in range(i, j):
            ranks[order[k]] = average
        i = j
    return ranks


def spearman(pairs):
    p = [(x, y) for x, y in pairs if x is not None and y is not None]
    if len(p) < 5:
        return {"n": len(p), "rho": None}
    a, b = avg_ranks([x for x, _ in p]), avg_ranks([y for _, y in p])
    mx, my = statistics.mean(a), statistics.mean(b)
    sx = sum((x - mx) ** 2 for x in a)
    sy = sum((y - my) ** 2 for y in b)
    rho = sum((x - mx) * (y - my) for x, y in zip(a, b)) / math.sqrt(sx * sy) if sx and sy else None
    return {"n": len(p), "rho": round(rho, 4) if rho is not None else None}


def accepted(row):
    s = int_count(row.get("http_status"))
    return s is not None and 200 <= s < 300


def task_ok(row):
    return (row.get("status") == "ok" and row.get("committed") is True
            and row.get("answer_check") is not False and row.get("expected_tool_present") is not False)


def verified_answer(row):
    # A nonempty-only response is an execution smoke test, not a correctness
    # check, even when the harness represents it by a true boolean.
    return (task_ok(row) and row.get("answer_check") is True
            and row.get("expected_kind") in {"exact", "contains"})


def safe_status(row):
    s = row.get("status")
    return s if s in TASK_STATUS else "unknown"


def group(rows, key):
    d = collections.defaultdict(list)
    for row in rows:
        d[label(row.get(key))].append(row)
    return dict(sorted(d.items()))


def counts(rows, key):
    return dict(sorted(collections.Counter(label(r.get(key)) for r in rows).items()))


def task_stats(rows):
    ok = [r for r in rows if task_ok(r)]
    failed = [r for r in rows if not task_ok(r)]
    return {
        "tasks": len(rows), "successful": len(ok), "failed": len(failed),
        "semantic_check_passed": sum(verified_answer(r) for r in rows),
        "exact_check_passed": sum(verified_answer(r) and r.get("expected_kind") == "exact" for r in rows),
        "contains_check_passed": sum(verified_answer(r) and r.get("expected_kind") == "contains" for r in rows),
        "nonempty_only_ok": sum(task_ok(r) and r.get("expected_kind") == "nonempty" for r in rows),
        "check_kind_unknown": sum(r.get("expected_kind") not in {"exact", "contains", "nonempty"} for r in rows),
        "answer_exact_format_true": sum(r.get("answer_exact_format") is True for r in rows),
        "answer_exact_format_false": sum(r.get("answer_exact_format") is False for r in rows),
        "calculator_value_correct": sum(r.get("calculator_value_correct") is True for r in rows),
        "calculator_value_incorrect": sum(r.get("calculator_value_correct") is False for r in rows),
        "semantic_check_failed": sum(r.get("answer_check") is False for r in rows),
        "answer_check_unavailable": sum(r.get("answer_check") is None for r in rows),
        "expected_tool_missing": sum(r.get("expected_tool_present") is False for r in rows),
        "status_counts": dict(sorted(collections.Counter(safe_status(r) for r in rows).items())),
        "successful_total_ms": measures(ok, "total_ms"),
        "failed_total_ms": measures(failed, "total_ms"),
        "round_count": measures(rows, "round_count"),
        "tool_count": measures(rows, "tool_count"),
        "known_output_tokens": sum(int_count(r.get("known_output_tokens")) or 0 for r in rows),
    }


def round_stats(rows):
    accepted_rows = [r for r in rows if accepted(r)]
    # Only complete reported rounds with first text and no truncation for latency
    # shape/correlation. HTTP accepted can still fail after headers.
    complete = [r for r in accepted_rows if r.get("output_truncated") is not True
                and metric(r, "first_text_ms") is not None and metric(r, "total_ms") is not None
                and label(r.get("outcome")) in {"ok", "success", "completed"}]
    return {
        "attempts": len(rows), "http_2xx": len(accepted_rows),
        "complete_text_rounds": len(complete),
        "sent_high": sum(r.get("sent_effort") == EXPECTED_EFFORT for r in rows),
        "sent_effort_missing": sum(r.get("sent_effort") is None for r in rows),
        "sent_other_effort": sum(r.get("sent_effort") not in (None, EXPECTED_EFFORT) for r in rows),
        "reported_high": sum(r.get("reported_effort") == EXPECTED_EFFORT for r in rows),
        "reported_other_effort": sum(r.get("reported_effort") not in (None, EXPECTED_EFFORT) for r in rows),
        "reported_effort_missing": sum(r.get("reported_effort") is None for r in rows),
        "model_alias_conflicts": sum(r.get("model_alias_conflict") is True for r in rows),
        "reported_model_present": sum(r.get("reported_model_present") is True for r in rows),
        "reported_model_presence_unknown": sum(r.get("reported_model_present") is None for r in rows),
        "reported_alias_not_exact_requested": sum(r.get("reported_model_present") is True and r.get("alias_equals_requested") is False for r in rows),
        "reported_model_expected_family": sum(r.get("reported_model_expected_family") is True for r in rows),
        "reported_model_unexpected_family": sum(r.get("reported_model_expected_family") is False for r in rows),
        "reported_family_unverified": sum(r.get("reported_model_expected_family") is None for r in rows),
        "truncated": sum(r.get("output_truncated") is True for r in rows),
        "outcomes": counts(rows, "outcome"),
        "http_status_counts": dict(sorted(collections.Counter(str(int_count(r.get("http_status"))) for r in rows).items())),
        "round_total_ms": measures(complete, "total_ms"),
        "header_ms": measures(complete, "header_ms"),
        "first_raw_ms": measures(complete, "first_raw_ms"),
        "first_data_line_ms": measures(complete, "first_data_line_ms"),
        "first_text_ms": measures(complete, "first_text_ms"),
        "header_to_raw_ms": distribution([difference(r, "first_raw_ms", "header_ms") for r in complete]),
        "raw_to_data_line_ms": distribution([difference(r, "first_data_line_ms", "first_raw_ms") for r in complete]),
        "data_line_to_text_ms": distribution([difference(r, "first_text_ms", "first_data_line_ms") for r in complete]),
        "first_text_to_return_ms": distribution([difference(r, "total_ms", "first_text_ms") for r in complete]),
        "local_serialization_prep_ms": measures(complete, "local_pre_ms"),
        "local_final_read_to_return_ms": measures(complete, "local_post_ms"),
        "request_bytes": measures(complete, "request_bytes"),
        "system_bytes": measures(complete, "system_bytes"),
        "input_tokens": measures(complete, "input_tokens"),
        "output_tokens": measures(complete, "output_tokens"),
        "input_tokens_known_rounds": sum(metric(r, "input_tokens") is not None for r in rows),
        "output_tokens_known_rounds": sum(metric(r, "output_tokens") is not None for r in rows),
        "reported_input_token_sum": sum(int_count(r.get("input_tokens")) or 0 for r in rows),
        "reported_output_token_sum": sum(int_count(r.get("output_tokens")) or 0 for r in rows),
    }, complete


def cache_bins(r):
    n = metric(r, "cached_tokens")
    return "unknown" if n is None else "positive" if n > 0 else "zero"


def output_bin(r):
    n = metric(r, "output_tokens")
    if n is None:
        return "unknown"
    # Cache/output telemetry can include hidden reasoning.
    for cap in (128, 256, 512, 1024, 2048, 4096):
        if n < cap:
            return ("0000-0127" if cap == 128 else f"{cap//2:04d}-{cap-1:04d}")
    return "4096+"


def compare_rounds(rows, classifier):
    groups = collections.defaultdict(list)
    for r in rows:
        groups[classifier(r)].append(r)
    return {
        k: {"n": len(v), "round_total_ms": measures(v, "total_ms"),
            "first_text_ms": measures(v, "first_text_ms"),
            "text_to_return_ms": distribution([difference(r, "total_ms", "first_text_ms") for r in v]),
            "input_tokens": measures(v, "input_tokens"), "output_tokens": measures(v, "output_tokens")}
        for k, v in sorted(groups.items())
    }


def order_analysis(tasks, oks):
    complete = sorted(
        [r for r in oks if metric(r, "started_ms") is not None and metric(r, "total_ms") is not None],
        key=lambda r: metric(r, "started_ms"))
    n = len(complete)
    width = max(1, n // 4)
    interval = [(metric(r, "started_ms"), metric(r, "end_ms")) for r in tasks]
    interval = [(a, b) for a, b in interval if a is not None and b is not None and b > a]
    # End before start on equal timestamps: intervals [start,end), no false overlap.
    events = sorted([(a, 1) for a, _ in interval] + [(b, -1) for _, b in interval], key=lambda x: (x[0], x[1]))
    current = peak = 0
    for _, delta in events:
        current += delta
        peak = max(peak, current)
    overlap_count = sum(any(a < other_b and other_a < b for j, (other_a, other_b) in enumerate(interval) if j != i)
                        for i, (a, b) in enumerate(interval))
    return {"successful_order_spearman": spearman([(i, metric(r, "total_ms")) for i, r in enumerate(complete)]),
            "first_quarter": measures(complete[:width], "total_ms"),
            "last_quarter": measures(complete[-width:], "total_ms"),
            "tasks_with_valid_wall_intervals": len(interval),
            "observed_max_simultaneous_tasks": peak, "tasks_overlapping_other": overlap_count}


def task_round_local(tasks, by_task, tools):
    tools_by_id = collections.defaultdict(list)
    for t in tools:
        tools_by_id[t.get("id")].append(t)
    residual = []
    tool_time = []
    for task in tasks:
        attached = by_task.get(task.get("id"), [])
        times = [metric(r, "total_ms") for r in attached]
        total = metric(task, "total_ms")
        if total is None or any(x is None for x in times):
            continue
        if sum(times) <= total + 5:  # small rounding tolerance
            residual.append(max(0, total - sum(times)))
        # not actual CPU, and tool durations may be within residual
        elapsed = [metric(r, "duration_ms") for r in tools_by_id[task.get("id")]]
        if elapsed and all(x is not None for x in elapsed):
            tool_time.append(sum(elapsed))
    return {"task_wall_outside_round_sum_ms": distribution(residual),
            "sum_logged_tool_wall_ms_per_task_with_tools": distribution(tool_time)}


def analyze(tasks, rounds, tools, expected, dataset=None):
    if not tasks:
        raise ValueError("No task records yet")
    anomalies = collections.Counter()
    ids = [r.get("id") for r in tasks]
    if any(not isinstance(i, (str, int)) or isinstance(i, bool) for i in ids):
        raise ValueError("Invalid task identity")
    idset = set(ids)
    anomalies["duplicate_task_id"] += len(ids) - len(idset)
    anomalies["invalid_category_label"] += sum(label(r.get("category")) == "invalid-label" for r in tasks)
    known_dataset_ids = None
    if dataset is not None:
        ds_ids = [r.get("id") for r in dataset]
        if any(not isinstance(i, (str, int)) or isinstance(i, bool) for i in ds_ids):
            raise ValueError("Invalid dataset identity")
        known_dataset_ids = set(ds_ids)
        anomalies["duplicate_dataset_id"] += len(ds_ids) - len(known_dataset_ids)
        anomalies["task_not_in_dataset"] += len(idset - known_dataset_ids)
        anomalies["dataset_count_not_expected"] += int(len(known_dataset_ids) != expected)
        cats = {r.get("id"): r.get("category") for r in dataset}
        ds = {r.get("id"): r for r in dataset}
        anomalies["dataset_category_mismatch"] += sum(r.get("id") in cats and r.get("category") != cats[r.get("id")] for r in tasks)
        for r in tasks:
            original = ds.get(r.get("id"))
            if original is None:
                continue
            for key in ("mode", "tools"):
                anomalies["dataset_" + key + "_mismatch"] += int(r.get(key) != original.get(key))
            if isinstance(original.get("expected"), str):
                kind = original["expected"].split(":", 1)[0].strip()
                r["expected_kind"] = kind if kind in {"exact", "contains", "nonempty"} else "unknown"
    by_task = collections.defaultdict(list)
    tool_by_task = collections.defaultdict(list)
    seen_rounds = set()
    for r in rounds:
        i = r.get("id")
        key = (i, int_count(r.get("round")))
        if i not in idset:
            anomalies["orphan_round"] += 1
        if key in seen_rounds:
            anomalies["duplicate_round_index"] += 1
        seen_rounds.add(key)
        by_task[i].append(r)
        if r.get("sent_effort") not in (None, EXPECTED_EFFORT):
            anomalies["unexpected_sent_effort"] += 1
        if accepted(r) and r.get("sent_effort") != EXPECTED_EFFORT:
            anomalies["accepted_round_high_unconfirmed"] += 1
        if r.get("model_alias_conflict") is True:
            anomalies["provider_model_conflict"] += 1
        if r.get("reported_model_expected_family") is False:
            anomalies["provider_unexpected_family"] += 1
        # Older harness emitted first_frame_ms but instrumented first completed
        # data LINE, not a fully dispatched SSE event. Keep the truthful label.
        if "first_data_line_ms" not in r:
            r["first_data_line_ms"] = r.get("first_frame_ms")
        last = None
        for key in ("header_ms", "first_raw_ms", "first_data_line_ms", "first_text_ms", "total_ms"):
            value = metric(r, key)
            if value is not None:
                if last is not None and value < last:
                    anomalies["negative_stage_order"] += 1
                    break
                last = value
    for t in tools:
        i = t.get("id")
        if i not in idset:
            anomalies["orphan_tool"] += 1
        tool_by_task[i].append(t)
    for t in tasks:
        i = t.get("id")
        actual, expected_rounds = by_task[i], int_count(t.get("round_count"))
        if expected_rounds is None or expected_rounds != len(actual):
            anomalies["round_count_mismatch"] += 1
        if int_count(t.get("tool_count")) != len(tool_by_task[i]):
            anomalies["tool_count_mismatch"] += 1
        if any(r.get("category") != t.get("category") for r in actual):
            anomalies["round_category_mismatch"] += 1
        if any(r.get("category") != t.get("category") for r in tool_by_task[i]):
            anomalies["tool_category_mismatch"] += 1
        known = [int_count(r.get("output_tokens")) for r in actual if metric(r, "output_tokens") is not None]
        if all(x is not None for x in known) and int_count(t.get("known_output_tokens")) not in (None, sum(known)):
            anomalies["task_token_sum_mismatch"] += 1
        if t.get("status") == "ok" and not task_ok(t):
            anomalies["success_claim_inconsistent"] += 1
        if t.get("tools") == "none" and len(tool_by_task[i]) != 0:
            anomalies["unexpected_tool_attempt_logged"] += 1
            anomalies["unexpected_tool_success"] += int(any(r.get("ok") is True for r in tool_by_task[i]))
        if t.get("tools") == "none" and (int_count(t.get("tool_count")) or 0) > 0:
            anomalies["task_reports_unexpected_tool"] += 1
    # Duplicate tasks are an integrity error, not extra samples.
    unique = {}
    for t in tasks:
        unique.setdefault(t.get("id"), t)
    tlist = list(unique.values())
    oks = [t for t in tlist if task_ok(t)]
    overall, complete = round_stats(rounds)
    categories = {}
    grouped_rounds = group(rounds, "category")
    for category, rows in group(tlist, "category").items():
        rstat, cr = round_stats(grouped_rounds.get(category, []))
        categories[category] = {
            "task": task_stats(rows), "round": rstat,
            "token_latency_spearman": spearman([(metric(r, "output_tokens"), metric(r, "total_ms")) for r in cr]),
            "cache": compare_rounds(cr, cache_bins),
            "successful_with_without_tools": {
                "with": task_stats([t for t in rows if task_ok(t) and (int_count(t.get("tool_count")) or 0)>0]),
                "without": task_stats([t for t in rows if task_ok(t) and int_count(t.get("tool_count"))==0]),
            },
        }
    op_stats = {}
    for name in sorted({label(t.get("tool")) for t in tools}):
        rows = [t for t in tools if label(t.get("tool")) == name]
        op_stats[name] = {"events": len(rows), "successful": sum(t.get("ok") is True for t in rows),
                          "failed": sum(t.get("ok") is False for t in rows), "duration_ms": measures(rows, "duration_ms")}
    source_stats = {name:{"events":len(v),"successful":sum(t.get("ok") is True for t in v),
                          "duration_ms":measures(v,"duration_ms")} for name,v in group(tools,"source").items()}
    single, multi = [t for t in oks if int_count(t.get("round_count")) == 1], [t for t in oks if (int_count(t.get("round_count")) or 0) > 1]
    local_success = [t for t in oks if int_count(t.get("round_count")) == 0]
    no_tool, with_tool = [t for t in oks if int_count(t.get("tool_count")) == 0], [t for t in oks if (int_count(t.get("tool_count")) or 0) > 0]
    token_rho = {
        "round_total": spearman([(metric(r, "output_tokens"), metric(r, "total_ms")) for r in complete]),
        "first_text": spearman([(metric(r, "output_tokens"), metric(r, "first_text_ms")) for r in complete]),
        "first_text_to_return": spearman([(metric(r, "output_tokens"), difference(r, "total_ms", "first_text_ms")) for r in complete]),
        "input_vs_first_text": spearman([(metric(r, "input_tokens"), metric(r, "first_text_ms")) for r in complete]),
    }
    return {
        "expected_distinct_tasks": expected,
        "distinct_logged_tasks": len(idset),
        "workload_dataset_distinct": len(known_dataset_ids) if known_dataset_ids is not None else None,
        "missing_workload_tasks": len(known_dataset_ids - idset) if known_dataset_ids is not None else max(0, expected-len(idset)),
        "distinct_tasks_with_round": sum(bool(by_task[i]) for i in idset),
        "distinct_tasks_with_2xx_round": sum(any(accepted(r) for r in by_task[i]) for i in idset),
        "integrity_anomalies": {k:v for k,v in sorted(anomalies.items()) if v},
        "task": task_stats(tlist), "round": overall, "categories": categories,
        "task_modes": {k: task_stats(v) for k,v in group(tlist,"mode").items()},
        "task_tool_policies": {k: task_stats(v) for k,v in group(tlist,"tools").items()},
        "round_latency_by_reported_output_tokens": compare_rounds(complete, output_bin),
        "output_token_spearman": token_rho,
        "cache_groups": compare_rounds(complete, cache_bins),
        "successful_tasks_with_0_1_multiple_rounds": {
            "zero_rounds": task_stats(local_success), "one_round": task_stats(single), "multiple_rounds": task_stats(multi)},
        "successful_tasks_without_with_tools": {"without": task_stats(no_tool), "with": task_stats(with_tool)},
        "tool_events": op_stats,
        "tool_sources": source_stats,
        "wall_decomposition": task_round_local(oks, by_task, tools),
        "order_concurrency": order_analysis(tlist, oks),
        "methodology": [
            "Distributions exclude failed/truncated rounds and task failures from successful latency metrics; all counts remain visible.",
            "A distinct task is not one API call; rounds are attempts, 2xx is HTTP acceptance, not proof of answer completion.",
            "First text is raw model content callback, not necessarily a user-visible reply. First data line is not a complete SSE event; header/raw/line deltas are client-read wall-clock.",
            "Local pre/post intervals are elapsed wall time, not CPU; task-minus-round residual includes tools and storage/scheduling.",
            "Reported tokens/cache may be missing, include reasoning, or reflect provider metadata. Unknown is not zero.",
            "Category, response complexity, provider queue/network/cache, order and overlapping workers confound every observational comparison. Public tool durations also include lock/queue wait; artifact writes and widget parsing are not model calls. Order/overlap based on wall timestamps is approximate if the clock jumps.",
            "Spearman ranks are descriptive, n<5 or constant variables unavailable. With small category groups P90/P95 are unstable.",
            "A returned alias differing from the requested model does not itself prove substitution; internal reasoning cannot be certified."
        ],
    }


def fmt_ms(d):
    if not d or not d["n"]:
        return "n=0"
    return f"n={d['n']}, med={d['median']:.1f}, P90={d['p90']:.1f}, P95={d['p95']:.1f} ms"


def markdown(report):
    t, r = report["task"], report["round"]
    lines = ["# DeepSeek HIGH benchmark — offline analysis",
             f"Distinct tasks logged: {report['distinct_logged_tasks']}/{report['expected_distinct_tasks']}; missing: {report['missing_workload_tasks']}; with HTTP 2xx: {report['distinct_tasks_with_2xx_round']}.",
             f"Tasks ok/failed: {t['successful']}/{t['failed']}; exact checks passed: {t['exact_check_passed']}, contains checks passed: {t['contains_check_passed']}, nonempty-only smoke ok: {t['nonempty_only_ok']}; check kind unknown: {t['check_kind_unknown']}; expected tool missing: {t['expected_tool_missing']}.",
             f"Strict answer-format equality true/false: {t['answer_exact_format_true']}/{t['answer_exact_format_false']}; calculator typed-value correct/incorrect: {t['calculator_value_correct']}/{t['calculator_value_incorrect']}.",
             f"API attempts: {r['attempts']}; HTTP 2xx: {r['http_2xx']}; HIGH sent-confirmed: {r['sent_high']}; missing/different: {r['sent_effort_missing']}/{r['sent_other_effort']}; provider HIGH confirmation: {r['reported_high']}; truncated: {r['truncated']}.",
             f"Reported output/input token sums (known only): {r['reported_output_token_sum']}/{r['reported_input_token_sum']}.",
             f"Integrity anomalies: {report['integrity_anomalies'] or 'none'}",
             f"Successful task total: {fmt_ms(t['successful_total_ms'])}. Failed task total: {fmt_ms(t['failed_total_ms'])}.",
             "", "## Categories", "| Category | Tasks ok/total | Task total (ms) | API attempts | Round first text (ms) | Round total (ms) | Output-token rho vs round latency |",
             "|---|---:|---|---:|---|---|---|"]
    budget=report.get("budget",{})
    if budget.get("final_summary_present"):
        lines.insert(1, f"Runner: workers={budget.get('workers')}; token cap={budget.get('token_cap')}; stopped by guard={budget.get('stopped_by_token_guard')}; unreported usage rounds={budget.get('unknown_usage_rounds')}.")
    else:
        lines.insert(1,"No final runner summary: this report may describe an in-progress or interrupted run.")
    if report.get("dataset_sha256"):
        lines.insert(2,"Dataset SHA256: "+report["dataset_sha256"])
    for name, row in report["categories"].items():
        a,b = row["task"], row["round"]
        lines.append(f"| {name} | {a['successful']}/{a['tasks']} | {fmt_ms(a['successful_total_ms'])} | {b['attempts']} | {fmt_ms(b['first_text_ms'])} | {fmt_ms(b['round_total_ms'])} | {row['token_latency_spearman']} |")
    lines += ["", "## API response-stage wall time"]
    for name in ("header_ms","first_raw_ms","first_data_line_ms","first_text_ms","header_to_raw_ms","raw_to_data_line_ms","data_line_to_text_ms","first_text_to_return_ms","local_serialization_prep_ms","local_final_read_to_return_ms"):
        lines.append(f"- {name}: {fmt_ms(r[name])}")
    lines += ["", "## Output-token bins (provider-reported, not visible token counts)"]
    for name,v in report["round_latency_by_reported_output_tokens"].items():
        lines.append(f"- {name}: total {fmt_ms(v['round_total_ms'])}; first text {fmt_ms(v['first_text_ms'])}; text→return {fmt_ms(v['text_to_return_ms'])}")
    for name,v in report["output_token_spearman"].items():
        lines.append(f"- Spearman {name}: {v}")
    lines += ["", "## Cache (not a randomized experiment)"]
    for name,v in report["cache_groups"].items():
        lines.append(f"- {name}: {fmt_ms(v['round_total_ms'])}; first text {fmt_ms(v['first_text_ms'])}")
    lines += ["", "## Tool/round effects"]
    for block in ("successful_tasks_with_0_1_multiple_rounds","successful_tasks_without_with_tools"):
        for name,v in report[block].items():
            lines.append(f"- {name}: {fmt_ms(v['successful_total_ms'])}")
    for name,v in report["tool_events"].items():
        lines.append(f"- {name}: {v['successful']}/{v['events']} logged successful; {fmt_ms(v['duration_ms'])}")
    for name,v in report["tool_sources"].items():
        lines.append(f"- Source {name}: {v['successful']}/{v['events']} logged successful; {fmt_ms(v['duration_ms'])}.")
    for category, row in report["categories"].items():
        variation=row["successful_with_without_tools"]
        if variation["with"]["tasks"] and variation["without"]["tasks"]:
            lines.append(f"- Within {category}: with tools {fmt_ms(variation['with']['successful_total_ms'])}; without tools {fmt_ms(variation['without']['successful_total_ms'])}.")
    for mode,v in report["task_modes"].items():
        lines.append(f"- Mode {mode}: {v['successful']}/{v['tasks']} ok; {fmt_ms(v['successful_total_ms'])}.")
    for name,v in report["wall_decomposition"].items():
        lines.append(f"- {name}: {fmt_ms(v)}")
    order=report["order_concurrency"]
    lines += ["", "## Order and overlap", f"- Overlap: {order['tasks_overlapping_other']}/{order['tasks_with_valid_wall_intervals']} tasks; max simultaneous observed {order['observed_max_simultaneous_tasks']}.",
              f"- First quarter {fmt_ms(order['first_quarter'])}; last quarter {fmt_ms(order['last_quarter'])}; sequence rho {order['successful_order_spearman']}.",
              "", "## Interpretation limits"]
    lines += ["- "+x for x in report["methodology"]]
    return "\n".join(lines)+"\n"


def budget_summary(directory: Path, report):
    path=directory/"summary.json"
    if not path.is_file():
        return {"final_summary_present":False}
    if path.stat().st_size>MAX_LINE:
        raise ValueError("summary.json exceeds size limit")
    try:
        obj=json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError:
        raise ValueError("summary.json invalid") from None
    if not isinstance(obj,dict):
        raise ValueError("summary.json expected object")
    result={"final_summary_present":True}
    for field in ("dataset_tasks","recorded_tasks","rounds","known_output_tokens","token_cap","unknown_usage_rounds","workers","max_rounds_per_task","task_timeout_sec","not_started"):
        result[field]=int_count(obj.get(field))
    result["stopped_by_token_guard"]=obj.get("stopped_by_token_guard") if type(obj.get("stopped_by_token_guard")) is bool else None
    expected=report["round"]["reported_output_token_sum"]
    loaded=result.get("known_output_tokens")
    if loaded is not None and loaded != expected:
        report["integrity_anomalies"]["summary_token_sum_mismatch"]=1
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("result_dir", type=Path)
    parser.add_argument("--dataset", type=Path)
    parser.add_argument("--expected", type=int, default=100)
    parser.add_argument("--json", action="store_true", help="print sanitized machine-readable report instead of Markdown")
    args = parser.parse_args()
    if not 1 <= args.expected <= MAX_ROWS:
        parser.error("--expected out of range")
    try:
        report = analyze(read_rows(args.result_dir/"tasks.jsonl"), read_rows(args.result_dir/"rounds.jsonl"),
                         read_rows(args.result_dir/"tools.jsonl",optional=True), args.expected,
                         read_rows(args.dataset) if args.dataset else None)
        report["budget"]=budget_summary(args.result_dir,report)
        report["dataset_sha256"]=hashlib.sha256(args.dataset.read_bytes()).hexdigest() if args.dataset else None
    except ValueError as exc:
        parser.error(str(exc))
    print(json.dumps(report,indent=2,ensure_ascii=True) if args.json else markdown(report), end="" if not args.json else "\n")


if __name__ == "__main__":
    main()
