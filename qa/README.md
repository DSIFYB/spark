# Lumen QA

The fixtures are synthetic, use a known dummy token only, and use no real provider or user records. Release APK remains HTTPS-only.

## Tests

```bash
PYTHONDONTWRITEBYTECODE=1 python3 qa/test_mock_provider.py
qa/run_api_integration.sh
qa/run_context_checks.sh
qa/run_research_runner_checks.sh
qa/run_behavior_checks.sh
qa/run_attachment_checks.sh
qa/run_pdf_symbols.sh
qa/run_artifact_checks.sh
qa/run_workspace_revision_checks.sh
qa/run_math_checks.sh
qa/run_geometry_checks.sh
python3 qa/ui_beta_source_checks.py
python3 qa/ui_source_checks.py
qa/check_apk.sh path/to/Lumen-0.7.0-beta.apk
python3 qa/make_fixtures.py /tmp/lumen-fixtures
```

- Provider self-test makes seven checks on the fixture server, not the app.
- API JVM integration compiles real `Api.kt` and runs it against a real loopback socket through its test-only connection factory. It validates auth/errors, safe URL parsing, capabilities, UTF-8 SSE, cancellation, usage parsing, multimodal parameter envelopes, and ordinary JSON fallback. There is no claim of Android TLS or Lachuga compatibility beyond the documented interface and passing fixture cases.
- Context JVM tests cover the pure Kotlin estimated budget, optional system prompt, local summaries, document clipping, and preserved latest messages including 250 deterministic randomized preparations.
- Attachment importer JVM tests cover synthetic formats with an SAF shim (text, CSV, DOCX, ODT, XLSX, PPTX). Real SAF picker and bitmap handling are not covered. PDF symbol check covers only linking; separate PDF parsing smoke test with JVM shims is in `tests/storage/pdf-jvm/`.
- APK distribution gate checks a signed, aligned, ZIP-valid Lumen Preview 0.7.0-beta APK with the matching 0.2.0 signing certificate, separate preview package and fully qualified launcher, explicit key masking in DEX, disabled backup/cleartext, network permission and local font/PDF resources. It does not install or run the APK.
- A connected device or emulator and its UI checks remain needed for full release acceptance.

## Device smoke scripts

On a disposable fresh Android emulator (not a personal phone), use:
```bash
qa/ui_boot_check.sh path/to/Lumen-0.7.0-beta.apk emulator-5554
qa/ui_settings_check.sh path/to/Lumen-0.7.0-beta.apk emulator-5554
qa/ui_beta_check.sh path/to/Lumen-0.7.0-beta.apk emulator-5554
```
The second script opens the drawer and grouped settings and verifies a dummy token
is masked, deliberately revealable, and remasked. It does not press the API
check button or access a real endpoint. The third script checks local workspace
and geometry screen navigation. These scripts do not imply a run occurred.

Once Android actually exports a PDF, run `qa/check_pdf.sh path/to/export.pdf 1 "expected text"`.
An optional browser check uses `LUMEN_CHROMIUM=/path/to/chrome-headless-shell node qa/math_page_browser.cjs` after math JVM tests generate the fixture.

## Phone acceptance

| Area | Procedure | Expected |
|---|---|---|
| First run | Fresh install from APK, open | Russian empty state, one obvious API setup action, no key disclosure |
| Connection | Paste fixture key into a dedicated mock build or use own key locally with Lachuga | List populates; key is masked, unknown metadata not presented as confirmed capability |
| Wrong key and network | Try wrong fixture key, a 429, and no connection | Clear errors, no silent generation or erased chat/draft |
| Models | Pick text vs vision model in settings; change screen and reopen | Selection persists; supported reasoning options only; prior effort resets if unsupported |
| Streaming | Ask short bilingual question. Hit stop during second generation. Scroll upward during long reply | Legible UTF-8, partial retained, no extra chunks or forced jump |
| Durable chats | Make two threads, edit/retry, rename one, force-stop and reopen | Correct independent chat histories, active request indicator not stuck |
| Context | Build long chat with short budget; temporarily disable summaries | Recent data stays within estimated budget; summarized content separated; disabling summaries does not delete history |
| Documents | Pick generated TXT/CSV/DOCX using Android file picker, examine preview, remove and re-add | Correct extraction, no automatic API requests, excessive content bounded and indicated |
| Images | Attach synthetic PNG to confirmed vision model; attempt same with text-only model | Allowed only where model supports image |
| HTML | Open the synthetic counter artifact explicitly; tap several times, return to chat | Local interactive counter works, network / app files / native interfaces not bridged |
| Typography | Check Cyrillic, English, code, 200% font and keyboard, light/dark | Readable Markdown/code with no clipping, accessible control labels, send/stop reachable |
| Privacy | Inspect manifest/build outputs, verify resetting key and local persistence | No embedded credentials, no backup of secrets, no involuntary cloud copy |
