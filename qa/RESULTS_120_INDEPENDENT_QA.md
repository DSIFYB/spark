# Spark 1.2.0 independent QA (synthetic data only)

## Actual structured Word output

The independent fixture `qa/run_structured_word_120_checks.sh` uses production `ArtifactEncoding.write` to produce real DOCX bytes. The OOXML audit `qa/inspect_structured_word_120.py` **passes for all three files**: structured Work, structured ordinary-Chat, and intentionally unsupported notation. The archive has valid internal relationships/content types, real styles and Title/Heading1/Heading2, native bold and numbered/bulleted lists, actual repeating table header and in-margin grid, ≥4 editable OMML equations including exact 2×2 matrix cells, fractions and radical, footer PAGE field and explicit page break. Unsupported math retains original literal notation and Unicode. Invalid empty page sections and invalid controls are rejected.

The production Russian math DOCX was rendered by the bundled LibreOffice renderer and **both actual page PNGs visually inspected**. Page 1 has a readable one-line title, three-column table, centered editable matrix, native bullets and footer 1; page 2 has actual stacked inline fraction, definite integral with limits, radical/superscript equation, numbered list and footer 2. No clipping, overlap, broken table, blank page, stranded heading or missing glyph observed. The lower whitespace is due to the explicit meaningful section break, not a padding-only page. This is a representative **2-page synthetic rendered fixture**, not a claim that arbitrary user page-count requests render exactly or that Android PDF was rendered.

Actual host-JVM local encoding measurements from the synthetic writer suite: cold 4,982-byte Work DOCX **98.80 ms**, warm 4,950-byte ordinary DOCX **6.71 ms**, unsupported 3,411-byte DOCX **1.99 ms**. These are local fixture observations, not network, model generation, Samsung speed or comparative performance guarantees.

## Actual short/long Work and document editing

`qa/run_fast_work_edit_120_checks.sh` **5/5 PASS**, using real `OpenAiTransport` against captured synthetic HTTP, actual WorkRunner/repository, structured writer and version policy/store:

1. Affirmative short single DOCX is exactly one paid-model-shaped synthesis attempt, persistent modelCalls=1, actual native artifact. Host synthetic end-to-end fixture elapsed **358.97 ms** (no live model).
2. Wrong output target, malformed envelope, actual truncation metadata, HTTP 429: one attempt, no fake output, no automatic retry; explicitly requested resume uses the durable local plan within bounds.
3. Long, multi-format, numeric, separate review and selected-file tasks are not eligible for this shortcut; actual runner under explicit helper/search retains its separate established routes and budgets.
4. Selected-fragment edit wire receives only selected source text and explicit instruction, not whole document/other text. Model proposal is inert until explicit CAS save. New native v2 copy and source text validated, original task/artifact bytes and prior external copy unchanged, stale selection/version/source rejected.
5. Explicit long single document uses planner + two separate synthesis sections with stable target; second truncation creates no partial/fake final file, exact first-part checkpoint is durable and transmitted to the resumed second-part synthesis. Explicit resume only second, combined native document contains both distinct sections exactly once.

The Work owner's latest dedicated 5-group regression additionally passes the new requirement appended before first section completes: obsolete pending split removed, stable target, one actual full synthesis, no duplicated call. This is separate from the independent suite.

## Visual source checks and boundaries

**37/37 current source checks pass** after moving the historical PDF guard to the actual StructuredPdf page-cap/finish/close path and updating Agent drawer labels to the actual role, memory and schedule actions. Independent `ui_design_document_120_checks.py` passes 5 groups: minimum actual optional accent color-pair contrast 5.48:1 on declared backgrounds; thin 3dp track / 16dp thumb with 48dp native hit region, actual model-supported ordinal levels and cancellation/experimental gate; responsive full-phone drawer cap and coherent project/settings/history/new-chat controls; editor proposal explicit version CAS/new-copy export/private Activity; bounded Work shortcut and attempt caps.

The prior 1.1-on-1.2 aggregate core suite, now compiled with the production structured writer, ran **35/36** initially. All search/model wire, old 108,984-character source+9 explicit break recovery, Work repository/chain/documents/internet, calculator, Agent, memory, skills and simultaneous-generation suites passed. Its sole historical Work helper fixture used the exact same response for both newly separated long-document synthesis sections and expected the old one-section plan; production correctly rejected the duplicated continuation. The fixture has been updated to return actual distinct content and insist on one planner, two synthesis calls, stable target ID, exact first-source wire and exact joined source. Its isolated focused rerun is **15/15 PASS** (`spark120-qa-helper-focused.log`), so all 36 core suite entrypoints now have passing results on the final production source. No production safety rule was relaxed.

## Limitations

No live external model/search service, no user credential/private document, no physical Samsung or usable emulator was used. The Android PDF writer is SDK compiled/source checked, not actual Android PDF-rendered. LibreOffice render confirms only actual sample DOCX layout. The visual UX controls are source/pure-policy checks, not measured physical Android hierarchy or frame rate. The preceding 1.1 release core suite is rerun against the combined 1.2 source by the coordinator; see final core log for actual results. Do not equate any synthetic or local elapsed timing to live model latency.
