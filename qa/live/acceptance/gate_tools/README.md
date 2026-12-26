# Five fixed High tool-acceptance tasks
Frozen task bytes SHA-256: dd75032011237b9dac146e874a271031b6f02d923faa968af0da00fc067d004d. No adaptive prompt changes or automatic reruns.

## Current runner

From the repository root, `bash qa/gate.sh --preflight` checks the single application JAR offline. The script prints the run directory and writes a classpath and frozen hashes there. Only `bash qa/gate.sh --live` starts the full paid suite. It requires prior budget approval and a test credential on stdin. See the root README for manual review and scoring.


* T01 and T02: exact date/value after removal of only a single app citation marker; require persisted bound citation to the actual returned search source, official NASA/NIST domain, and matching date/event or exact speed of light evidence from source title/snippet. Search queries are chosen by app/model, not fixtures. If snippets lack explicit supporting evidence, fail strict rather than asserting success; snippets are not full-page independent verification.
* T03: actual typed calculator value in persisted response, same value in host arithmetic receipt, and stored user-visible answer exactly 7946. Provider-visible exactness logged separately. Host BigInt adapter mirrors existing High100 tests; does not execute production Android/Rust calculator.
* T04: real Open-Meteo weather card, Kazan/Tatarstan/Russia location, finite non-null current temperature/wind, observation timezone/timestamp within 2h of real execution, thermal/wind units, typed persisted receipt equals adapter's, exact locally formatted weather text. No external latest-temperature expected constant.
* T05: actual FOSSGIS/OSRM route card Moscow to Tver, expected direction and coarse coordinate bounds, positive plausible road/straight distance and duration, persisted receipt equality and exact local formatted text. Real transport may fail/limit requests; no retries.

Output retains task/round/tool status and timing, selected/reported reasoning effort, token-usage coverage and boolean evidence checks. No credential, generated text, or query contents persisted. For manual QA, a separate public-evidence.jsonl may contain only a cited official source URL (without query), source ID and ≤25 words of its public snippet, redacting the key. All five must strictly pass; gateway or service failures are failures, not incorrect factual answers. No physical phone/browser validation, upstream model identity not independently proven.
