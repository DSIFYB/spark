# Blind formatting task
Two synthetic attachments: plain TXT source, separate strict DOCX style specification. Actual user-like prompt only requests formatting the source by the supplied specification and creation of a DOCX. The model must retain exact body content and table cells while choosing native headings and table syntax. Actual production GenerationRunner, attachment importer, document access and artifact creation/materialization are used, with same overlay jars as blind audit.

## Current runner

From the repository root, `bash qa/gate.sh --preflight` checks the single application JAR offline. The script prints the run directory and writes a classpath and frozen hashes there. Only `bash qa/gate.sh --live` starts the full paid suite. It requires prior budget approval and a test credential on stdin. See the root README for manual review and scoring.

The runner stores sanitized actual tool evidence and draft, generated candidates, and final committed `result.docx`. Independent scorer reads actual Word XML only; no external model or provider. Physical Android app display untested.
