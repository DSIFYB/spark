# Local host adapters for live-provider smoke tests

This directory contains test-only platform adapters, not app changes.
Run from the shared checkout:

```bash
bash spark_micro/qa/live/host/run.sh spark_302/out/work/app.jar
```

The runner compiles only the tests against the exact JAR and compiles the vendored, hash-checked QuickJS sandbox core offline using the same patched upstream source as Spark. To reuse an already-built worker, set `SPARK_QJS_HOST=/absolute/path/to/worker`. No provider/key/network involved in the two self-test groups.

Integration: add `HostXml.kt`, `SmokeAdapters.kt`, and the Android QA stubs Context, Cursor, Uri, AtomicFile to the host compile of a live-provider harness; put the harness JAR before the exact app JAR on the runtime classpath. Use `SmokeHost(...).use { h -> ... }` with the actual response callback:

- `GenerationBackend(createArtifact=h::create, discardArtifact={ChatArtifact.discard(h.ctx,it)}, documentAccess=h.documentBackend, ...)`.
- Verify final descriptors from `snapshot.thread.messages.last().generatedChatArtifacts()` with `h.materialize`. Inspect expected semantic content separately (the adapter does not assert model-generated document quality).
- `h.imported(docxFile,ArtifactFormat.DOCX.mime)` verifies exact retained original bytes from the real AttachmentImporter, then use `h.documentBackend` or pass it to GenerationRunner.
- `WorkBackend(get=h.repo::get, checkpoint=h.repo::checkpoint, writeArtifact=h.repo::writeArtifact, codingTool=h::coding, model=...)` receives real model output via a caller-provided transport. Use an approved credential only in that external harness; no secrets or network are needed here. Validate workspace contents by reopening the repository and checking read/terminal receipts; semantic task success must be checked separately.

The true app file writer, importer, document access, generation runner, workspace, terminal and WorkRunner execute from the specified exact JAR. Android SAF is a controlled host resolver; XmlPullParser methods are backed by JDK StAX with DTD/external resources disabled. The host QuickJS process uses Spark's native sandbox core, not the general-purpose qjs shell or Node, and does not use JNI marshaling. Android permission/lifecycle/JNI/service/UI and physical phone rendering remain untested. Host adapter failures are not automatically app defects.

## Optional authorized live Muse Ember smoke

Compile-only (no key and no network) is the default:

```bash
SPARK_LIVE_OUT=/tmp/spark-live-files-compiled bash spark_micro/qa/live/host/run-live.sh spark_302/out/work/app.jar --compile-only
```

A caller who already has authorization and a credential may choose **one case** (`files`, `document`, or `workspace`) in place of `--compile-only`, providing the credential on stdin (never argv, shell history, env or files). This opens the fixed Lachuga endpoint and model; it honors the configured host HTTPS proxy and trust certificate. It can incur model usage. The optional fixed host QuickJS worker may be supplied using `SPARK_QJS_HOST`.

Each case reports call count, timestamps/TTFT, visible text chunk count, provider token usage when returned, and local semantic checks, with no raw provider output or credential. `files` expects two hash-checked files with exact synthetic control values; `document` expects an actual local tool receipt and correct answer from the imported original; `workspace` expects the actual file, successful native sandbox stdout and persisted receipts. The program exits nonzero on any failed check. Live cases are intentionally not run by the offline suite.

Two explicit QA switches are supported after the chosen scenario. Use `--known-muse-fallback` only when the caller has already independently observed the fixed Muse Ember model listed with no explicit native-tools capability; it skips a redundant catalog lookup and tests fallback directly. It does not claim another successful live catalog lookup. For `files`, `--original-counted` selects the exact earlier failed counted-file request; run it with the patched app JAR (the baseline fails routing preflight intentionally).

For controlled comparisons, `--model=muse-ember`, `--model=deepseek-v4.1-flash-1214`, `--model=kimi-k3.2-flash`, `--model=gpt-6.2-sol`, and `--model=gpt-6.3-astra` select exactly one allowed model on the fixed endpoint. Muse remains the default. The known Muse fallback switch is rejected for other models. No automatic sweep, substitution or retries across models. A workspace case additionally emits the path to one bounded redacted visible synthetic text frame per actual model round, and a whitelisted final status/error code; no private reasoning or raw request logs. These files are local temporary QA diagnostics, not user deliverables.

## Latency pair (one Spark and one direct request)

```bash
bash spark_micro/qa/live/host/run-max-latency-pair.sh spark_302/out/work/app.jar /tmp/spark-live-total-final.jar --compile-only
```

With a separately authorized credential on stdin, the explicit `--live` mode sends exactly one synthetic DeepSeek 1214 max request via the real GenerationRunner/OpenAiTransport and one raw direct HTTP comparison. The app JSON is captured in-memory from the actual output stream and replayed byte-for-byte; both use the same Java connection factory, proxy, TLS trust, headers, method, streaming length and observed timeout caps. Logs compare request size/SHA, connection timing, raw data-line arrival, visible content callback (not on-device UI), terminal completion and token counts. No raw input/output/latent reasoning is saved. The direct parser now checks error/finish/truncated states, multiline SSE and EOF completion, so partial content is not falsely marked successful.

Interpretation: before/after transport are elapsed wall times, while thread CPU is recorded separately when supported. Time between first raw bytes and first visible content may be provider reasoning or network wait, not local parser overhead. Last stream-read to first content is a narrower local callback latency signal; it is not Android render time. A sequential A/B can differ due to TLS/proxy warmup, provider scheduling, output length and prefix cache; it is not a controlled server-identical performance experiment. The direct second request is only a comparison, never proof that every difference is an app defect.
