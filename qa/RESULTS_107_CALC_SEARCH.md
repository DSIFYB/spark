# Spark 1.0.7 independent QA: selected keyless search and calculator hotfix

All local test traffic used synthetic transports and fixture data. No provider account, keys, private user data, paid request or live search attempt in this release.

## Exact calculator screenshot

`посчитай 1837372817371889198888/322, без запятой и умножь на 3`

Independent `BigInteger.divideAndRemainder` oracle: quotient `5706126762024500617`, remainder 214, denominator 322. Truncation then multiply = `17118380286073501851`. Nearest integer first then multiply = `17118380286073501854`. These are distinct interpretations, not a floating-point approximation.

`LUMEN_TOOLCHAIN=.../spark-toolchain bash qa/run_direct_progress_checks.sh` exited 0 (40 groups, 12 direct +8 card +5 truthful SSE +4 quick artifact +11 calculator). Actual `GenerationRunner`, direct-intent parser and `CalculatorSequence` route the exact Russian screenshot locally even without provider model/key. Both interpretations are computed and displayed with **no** single stored rational, no model passport/usage, no paid calls. Independent evaluator recorded exactly one quotient and two multiplications; explicit truncate and round produce the correct separate typed rational outputs; signed truncation is toward zero. Prior 3125, legacy continuation, no assistant prose execution, unavailable draft retention, privacy and two concurrent separate jobs regressions pass.

New actual model-calculator integration verifies both fenced leading marker and fenced JSON body, two permitted bounded operations (`trunc`, `round(...,0)`), actual arithmetic only enters evaluator, whole reply parsed first; no raw marker in snapshot/history, no arbitrary/nested/unrecognized function, non-zero rounding precision, extra fields or trailing prose, missing closing fence, or second paid call on invalid frame. Existing 2-round/4-expression limits and usage summation pass. This suite uses an exact injected arithmetic evaluator; it is not Android JNI execution.

`bash qa/run_model_calculator_generation_checks.sh` exited 0 (3 groups): real web synthesis tool loop, summed usage and conflict reporting; real TXT artifact after local tool round trip, no envelope exposure; cancellation prevents next request and no partial marker persistence.

## Search choices and truthful failures

`bash qa/run_mcp_search_checks.sh` exited 0 (17 groups, 10 MCP +7 Web/Deep Research). Actual production `KeylessMcpSearchTransport` against scripted HTTP and actual `GenerationRunner`:
* 3-argument default selects Parallel only; explicit Parallel/Tavily each uses only its selected documented keyless endpoint. Both valid synthetic responses work; every selected-provider technical failure/503 terminates, no rotation. Manual new selection may succeed separately.
* JSON/SSE and documented Tavily labelled-result output, negotiated protocol and isolated session, exact safe schema, no Authorization/Cookie/API key/paid override, no redirects. Bounded maximum 20 public HTTPS sources and title/snippet limits, dedup and unsafe links removed.
* 401 = AUTH_REQUIRED, 402/403 = ACCESS_DENIED, 429 = RATE_LIMIT. Generic 432/433/434 = ACCESS_DENIED (not false quota), explicit 433 rate/quota/auth body correctly distinguished. RPC and tool error categories correct, actual HTTP status metadata only for actual HTTP response. Selected provider name and sanitized error only, no raw provider body or key in UI. None opens a second service. Cancellation disconnects exact handle; pre-cancel no connection. Bad query/response/empty safe evidence no model call. Chat latest public query only, sources validated and persisted, failure retains draft, no external model call. Deep prior regression passes (denial stops remaining steps, empty means no final synthesis).
* `python3 qa/ui_mcp_search_source_checks.py` exited 0 (3 groups): production service wiring uses the captured request/task provider, no backup, private query scope and Work local completion no repeat search.

Provider storage and frozen Work/Chat selection separately tested by storage agent (4/4). Prior Spark106 sole authorized neutral live search failed at MCP init; **not retried in 107**. Actual provider availability on the user's Samsung is not verified; no claim that either live service succeeds. Errors distinguish real denial/auth/rate rather than generic false quota.

## Work, inline, other regressions

`bash qa/run_work_reasoning_progress_checks.sh` exited 0 (45 groups), `bash qa/run_work_internet_checks.sh` exited 0 (6 groups). Production Work runner, immutable scope/repository, concurrent helper, stop/resume/addendum, exact attempt caps, genuine SSE markers, no phantom artifact, private filesystem safety. Genuine DOCX/TXT/MD/JSON bytes and mock PDF writer seam (Android PDF rendering not tested). Explicit search before planning, no paid request on failure, no re-search on local-only continuation, worker branches share one evidence result.

`python3 qa/ui_calculator_sequence_checks.py` and `python3 qa/ui_direct_tool_progress_checks.py` exited 0 (5 static groups). Inline wrapper pure Kotlin markup PASS (`qa/run_inline_checks.sh` first stage). Browser stage blocked: `/usr/bin/chromium` wrapper launches but `/usr/lib/chromium/chromium` binary missing, exit 127; Playwright cached executable absent. No current browser runtime or physical Android/Samsung execution. Other agents' math/widget/storage suites reported separately.

Total this independent QA: 111 actual JVM scenario groups exit 0 (17 MCP/Research +51 Work +40 direct +3 model-generation), 8 matching static source groups, inline pure shell generation PASS; browser unavailable. No claim APK installation or real provider/model response or physical Android UI tested.

Final reviewed code hashes: WebSearch `279a641436a1569398ede18b4dff886c556f970cc683ec7910f740031186364a`; GenerationState `25366f0a10ea05c302389519fa57bb963fa827fd92ab74684507578c6434e02d`; CalculatorSequence `eb3f5e44baa69ee67dbd8ddf3cd830f446a0e758aaf9bb76c7da1cc30fe101b0`; ModelCalculatorTool `95bd7a4be71ea14a3d4272b2cca548659b15a6d37cc1b9666c28dad40eeda7a8`; Data `f932847b8cd02cae148544a1b09fe8fac30763a281b3cf9b2e96a042ec7cd7d8`; WorkspaceRepository `2ac91ad8776d407f37571ae70a9444651953ba6bf1b21252b74dd92c72a2e406`; WorkRunner `305af8fa19208f8aa95e785731c1dcb80f5604c4282727aa669ee435cb91d7ac`.
