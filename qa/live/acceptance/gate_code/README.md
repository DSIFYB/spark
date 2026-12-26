# Frozen Work coding acceptance gate — HIGH

Suite SHA-256: `b088372c9206960b67141042337786e62468729c7acdfcc30b5a1caf4e00b012` (scenarios.json). This is a fixed machine-checkable **coding lane**, not a general model-quality score.

| ID | Actual requirements |
|---|---|
| C1_new_run | Create src/double.js, run it with local qjs, exact stdout `42\n`, final bytes match write/run receipts, independently test exact source on new inputs |
| C2_read_patch_run | Seed an existing src/rate.js; actual file_read receipt must contain the original bytes and SHA. Actual file_patch must use the exact before/after hashes and preserve all other bytes. Current source qjs must actually return `54\n`. Read precedes patch precedes run |
| C3_multifile_run | Create exactly src/summary.js and README.md (README exact, including LF). Actual qjs stdout `A,B,C\n18\n`; independent alternate-input evaluation of the same JavaScript source verifies sorting, duplicate codes and numeric sum |

All eight checks must pass for each case; the lane passes only 3/3 on the frozen suite, same explicitly selected model and HIGH. Successful Work status or a plausible final answer alone is insufficient. Real production WorkRunner and durable coding receipts are used; tool functions operate on the true host CodingWorkspace, with the vendored Spark QuickJS sandbox core, not Node or an OS shell. The independent re-execution is an additional host check; it is not misrepresented as a model-requested action. Android UI/JNI service lifecycle and browser visual behavior are outside this gate.

The scope of writable/readable files and qjs target is bounded by the case. No web, additional agents, workspace shell, or undeclared file mutations are authorized. Each case uses one production run (maximum 8 coding requests), with a six-minute outer deadline and no harness retries. Production's existing bounded format repair remains active. All accepted model requests must carry actual HIGH metadata.

## Current runner

From the repository root, `bash qa/gate.sh --preflight` checks the single application JAR offline. The script prints the run directory and writes a classpath and frozen hashes there. Only `bash qa/gate.sh --live` starts the full paid suite. It requires prior budget approval and a test credential on stdin. See the root README for manual review and scoring.

Controlled mock HTTP replies are scripted, but actual production routing, writes, reads, patch hashing and native host QuickJS evaluation run. A separate wrong-stdout case intentionally completes Work but must fail machine acceptance. The preflight is not a model score.
