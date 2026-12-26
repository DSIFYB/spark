# Spark 1.2.0 native document structure

The app's existing local artifact export path now uses a shared, bounded source parser for DOCX/PDF. The canonical source remains user-editable Markdown/plain text. No external service, template execution, macros, or paid model call is needed for encoding.

- DOCX contains actual native Word styles, title/headings, direct bold runs, numbering definitions, editable tables/repeating headers, page-number field, A4 margins and explicit validated section breaks. The allowlisted math subset emits OMML fractions, roots, sub/superscripts (including integral limits), Greek/operators and rectangular matrices. Unsupported or too-large expressions retain literal source.
- PDF uses Android PdfDocument with styled heading/body/list layout, wrapped cells, paginated rows/repeated headers and real page-number text. Supported math is readable linear notation in PDF. Actual native PDF rendering on a device was not available.
- Long documents have no imposed minimum page count; only requested standalone page-break markers between actual, nonempty sections are applied. Canonical raw TXT/MD/CSV/JSON/HTML encoders remain unchanged.
- Both ordinary Chat and Work receive a structured Markdown/TeX guideline. Existing legacy text and unmarked TeX fixtures retain the original text semantics. A still-valid old cached artifact is reused; if evicted, the existing immutable source is re-encoded by the current writer.

## Checks (post cloud recovery)
- `run_document_structure_safety_checks.sh` (SDK 35 compilation): 13 PASS output groups, including lossless Unicode/tabs, 5 raw file types, legacy bare math, currency, malformed/oversize matrix and formula fallback, bold/styles/list starts, escaped table pipes and explicit math, no blank sections/padding, deterministic ZIP/page field, no external relationships/DOCTYPE, old cache regeneration/tamper safety and 16 positive/16 negative/4 clarification intents.
- `run_work_document_checks.sh`: 3 PASS output groups (real ZIP/XML page break, exact narrow escaped math repair, Unicode/size rejection and JSON/SSE truncation metadata).
- Independent QA inspected actual generated representative DOCX via LibreOffice, two rendered pages. Native headings, bold, lists, table, editable equations/matrix/fraction/root and numbered footer were readable with no clipping, overlap or blank pages. This is host DOCX evidence, not Microsoft Word on Samsung or Android PDF evidence.

Limits: no general TeX interpreter, no arbitrary imported Word template preservation, no claim of an exact physical Word page count until rendered, no real Lachuga/paid model or physical-phone test.
