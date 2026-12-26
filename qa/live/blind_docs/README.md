# Blind four-document audit
Four synthetic attached files, mixed DOCX/TXT/CSV. No real data. The ordinary audit prompt does not reveal the answer, location, number, or existence of a flaw. The target values are after the first 800 characters in the real retained originals. The application document tool's actual on-demand results, separate confirmed outbound evidence messages, round timing, final answer, and selected reasoning-effort receipt are saved to the requested new output directory. No raw reasoning, keys, headers, complete requests, or response bodies are retained. The model uses the same text-frame local tool harness used by the comparison QA runner. Catalog/native-tool declaration is not re-queried for this explicit QA route.

## Current runner

From the repository root, `bash qa/gate.sh --preflight` checks the single application JAR offline. The script prints the run directory and writes a classpath and frozen hashes there. Only `bash qa/gate.sh --live` starts the full paid suite. It requires prior budget approval and a test credential on stdin. See the root README for manual review and scoring.

Review the single finding manually and verify that there are no invented discrepancies.


Scoring script contains the answer key. Do not mount or attach it to the generation request. Only the four files in fixtures/ are attached. Frozen file hashes are stored by the runner for verification. The host stubs validate JVM application document code, not Android device/UI performance.
