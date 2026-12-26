# Spark 1.0.8 independent Work helper / planner QA

All provider traffic was synthetic local HTTP/SSE; no owner credentials, private records, live provider, paid request or live search probe.

## New actual Work tests (12/12 exit 0)

`LUMEN_TOOLCHAIN=.../spark-toolchain bash qa/run_work_natural_helper_checks.sh`

Production `WorkRunner`, `WorkspaceRepository`, `WorkPlan`, `WorkHelperIntent`, actual `OpenAiTransport.streamWithInfo`, controlled synthetic `HttpURLConnection`, actual filesystem and DOCX encoder. PDF writer substituted at the explicit Android-only writer seam; the test does not claim Android PDF rendering/10-page pagination.

1. Exact user screenshot `создай pdf файл с 10 страницами, описание что такое мат. анализ примеры и теория` + old helper flag: genuine multiline CRLF/LF/tab instruction accepted and normalized, original user text preserved in plan and synthesis, exactly one PDF target, 2 model attempts, no separate helper or paid planner retry. Source bytes and durable output association checked at synthetic PDF writer seam.
2. Blank/missing compose guidance receives safe user-scope fallback. A benign malformed planner response gets one deterministic local plan for an unambiguous single PDF or explicit text-only task, no second planner call. No guessed file for unspecified format/multiple requested formats, 2 or 10 PDFs, 2 named PDF files. QA caught 10-file count bypass when intent detector missed count; final fallback guard prevents it. 10 pages remain normal one-file request.
3. Unknown planner helper/shell, wrong requested format, file path, extra field, unsafe control/format instruction and oversized guidance rejected; no arbitrary action, path or fake artifact and no automatic paid retry.
4. Exact natural `подключи агента уровня xhigh, дай ему задачу: Подбери два примера пределов`: one planning request `high`, one actual auxiliary `xhigh`, one primary synthesis `high` with identical same frozen endpoint/model/temperature, captured JSON wire `reasoning_effort` exactly matches each request. Auxiliary receives actual user assignment/original task/selected evidence only, not unrelated task/hidden thought/key. Assistant notes are untrusted evidence in primary synthesis, no helper file creation. Genuine SSE reasoning and first content cause actual RUNNING→THINKING→WRITING→COMPLETE status; optional model review dropped to respect 3-call cap. Real DOCX XML/bytes and file association verified.
5. Text-only default helper omits `reasoning_effort` on wire, no fabricated THOUGHT status, actual completed helper presence and no file.
6. Unsupported/invalid explicit effort and multiple-agent command rejected before any paid attempt, no fake agent status or artifact.
7. Quoted and multiline/fenced example commands and malicious selected file cannot activate helper. Ordinary task still works with only 2 model calls; actual selected file data remains untrusted context.
8. Actual mock HTTP 429 on auxiliary terminates before primary, 2 counted attempts, real FAILED status, no artifact. Explicit new user addendum disables helper and resumes same saved plan, one remaining primary call, preserved task ID/history/attempt count.
9. Actual cancellation on auxiliary first SSE content disconnects exact mock transport, STOP before primary, no fake artifact. Explicit continuation only.
10. Successful auxiliary memo durable in same task; restored exact fingerprint/notes after reopen. Failed primary manually retried with only primary call, no extra helper request or token cost. Changed user addendum invalidates memo; insufficient remaining helper+primary budget rejected before dispatch. Explicit disable permits only last allowed request, cumulative cap6.
11. New assignment and allowed effort in real append-only addendum dispatches new actual helper (not stale notes), then primary with exactly new evidence, count5, exact task prior data preserved.
12. Stop after durable final synthesis and explicitly finish local pending output consumes no further helper/model attempt, preserves exact saved output source.

Final suite production WorkRunner `f5e56a14e1bf14d5fef56ae967e0e0e9aff18c80c3fe23f022f10134f846074b`, WorkspaceRepository `f9e6e744bed3f11b2ac8a4cc66e449549cbd36d26b41cf00ce2ac3e0061408ab`, WorkHelperIntent `46de59c05bab1e341cda48ac8c1af4f1ec1a4fb6f6567522662d8704f1f6c83a`, WorkService `064ff4a31be3430b15d04aa50783cf129391256f3080b9ea53820da1f27e50b9`. Legacy Work suites 45/45 passed before final clarification/multi-file guard, WorkInternet 6/6 passed after corrected WorkRunner compiled. Product agent separately owns the new question→answer clarification runner regression and storage agent owns helper parser/memo/service source groups.

## Chat calculator regression (41/41 exit 0)

`bash qa/run_direct_progress_checks.sh`: prior 40 groups plus exact user ambiguity follow-up. Previous actual USER `посчитай 1837372817371889198888/322, без запятой и умножь на 3` followed by `отбрось дробную часть` → 17118380286073501851, followed by `округли` → 17118380286073501854. Original multiply preserved, exact rational typed, deliberately replaced assistant prose ignored, no paid calls. Prior weather, cards, truthful SSE, artifacts, direct calculator and genuine model calculator rounds regressions all passed. Independent exact arithmetic fixture, not physical Android JNI. CalculatorSequence `5ccb5779d37d4d8ff0db85d2cdfc595ade7b5e6d3d333e7840ca13ab5a3e6cc3`.

## UI source gates

`python3 qa/ui_work_natural_helper_checks.py` 3/3 PASS; `python3 qa/ui_work_background_checks.py` 4/4 PASS; `python3 qa/ui_work_agent_checks.py` 7/7 PASS; `python3 qa/ui_source_checks.py` 5/5 PASS. Actual WorkActivity new task removes old checkbox, freezes available non-experimental effort choices; native helper row reads actual runner presence only; service validates exact requested effort from saved user assignment before sending same frozen provider/model. Real explicit Send amendment durably stages exact task/addendum ID BEFORE stopping old job; only actual visible selected resumed Activity token (never stored/restored) authorizes exactly one continuation after CAS and old job inactive. Token consumed before launch, cleared on pause/destroy/navigation/manual Stop. Recovery/poll persistence does not itself authorize a launch. Physical Android UI/runtime not tested; these are source checks.

## MCP regression (17/17 exit 0)

`bash qa/run_mcp_search_checks.sh` compiled current 108 calculator and generation sources. All 10 production keyless MCP transport/runner cases and 7 deep/regular research cases pass: default Parallel, explicit Tavily, selected-service-only, strict authorization/quota/denial distinctions, privacy, no automatic/paid provider rotation, real cancellation handle and draft retention. Actual external search remains unverified; no authorized live retry this version.

Independent checks total: 121 executed JVM groups (12 new Work +45 previous Work +6 Work Internet +41 direct +17 MCP), and 19 static UI/source groups. The 45 baseline Work run preceded final tiny clarification/multi-file guard; 12 final new groups ran final WorkRunner hash above. Additional product/arch suites tracked by parent.
