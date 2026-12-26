# Exact late-record retrieval gate
The synthetic DOCX contains 112 paragraphs, >15,000 characters, and a single target record far beyond the model's 800-character catalog preview. Prompt tells the model the code only, not the value. A passing run requires actual retained-original read/search proof including matching code/value/unit, transmission of that receipt to the model, committed final answer with exact code/value/unit, selected High effort on every provider round, no alias conflict and no failure. Only synthetic source content is sent. The answer key is in the separate offline scorer and never in the prompt or model input except genuine local tool evidence.

## Current runner

From the repository root, `bash qa/gate.sh --preflight` checks the single application JAR offline. The script prints the run directory and writes a classpath and frozen hashes there. Only `bash qa/gate.sh --live` starts the full paid suite. It requires prior budget approval and a test credential on stdin. See the root README for manual review and scoring.

The output folder must be fresh. Existing runs never overwritten.
