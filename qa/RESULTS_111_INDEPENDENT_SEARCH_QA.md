# Spark 1.0.11 — independent model-authored query QA

The independent JVM fixture `qa/jvm/SearchPlannerWireChecks.kt` exercises production `GenerationRunner`, `WorkRunner`, `WorkspaceRepository`, `OpenAiTransport`, and `KeylessMcpSearchTransport` through synthetic HTTP sockets. Both provider URLs and requests are captured; no real user credential, service, network request or Samsung is used.

Run:

```bash
LUMEN_TOOLCHAIN="$PWD/../spark-toolchain" bash qa/run_search_planner_wire_checks.sh
python3 qa/ui_search_planner_wire_checks.py
```

Independent JVM result: **10 scenario groups PASS** (coordinator's `spark111-qa-wire.log`).

- Chat and scoped permanent Agent: chosen model receives the actual latest public question in a two-message planning request; prior history, attachments, custom/project system instructions, memory and selected skill are absent. Actual captured keyless Parallel and Tavily MCP tool calls contain model-produced keywords, not the complete user instruction, and neither credentials nor private context. Ordinary WEB retains at most 30 distinct validated public URL sources; unsafe URLs/duplicates are removed and synthesis receives actual snippets only.
- Explicit natural web request with globe off still plans before searching. Unrelated ordinary chat does not search.
- Empty, malformed, unrelated, verbatim imperative echo, sensitive and oversized plans in WEB/DEEP have no raw fallback, second model retry, or external request. Actual model clarification is persisted as a question without a search. Private question, blank attachment-only question, explicit prohibition and retry cannot activate planning.
- Planner output marked truncated or model HTTP 429, cancellation, and public provider quota failure do not proceed to synthesis or switch provider. Original chat draft is retained. The final fixture also includes cancellation from an in-flight mock MCP response.
- Work: real initial model planning selects a public query, then one bounded search, then synthesis from actual evidence. Selected file contents only reach the ordinary Work synthesis, never search. Missing/unauthorized/unrelated/sensitive queries fail closed. Exact unusual configured credential validator prevents even local query-plan persistence. Explicit user resume reuses the saved authorized keywords; a new explicit unapplied topic can get one query-only call with only its public topic, within the existing paid-call cap.

The new source seam audit **PASS** verifies the actual Android service binds the frozen selected anonymous provider and actual model planning metadata, key checks precede Work plan writes and wire dispatch, and Parallel uses exact model keywords in its `search_queries` argument. Existing owner Work Internet tests also **7/7 PASS** (coordinator log `spark111-qa-work-internet.log`).

**Limitations:** no real provider access/availability, live quota, answer quality, device rendering or Android lifecycle claim. Source validation and synthetic evidence do not establish actual source trustworthiness; search results are untrusted snippets, not full page visits.
