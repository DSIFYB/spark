# Spark 0.9 whole-chat pins QA
User distinguished whole-chat pinning from message pins.

Executed `LUMEN_TOOLCHAIN=... bash qa/run_chat_pin_checks.sh` (exit 0), **5/5** groups:
1. Legacy JSON without the whole-chat pin defaults false and the read doesn't rewrite bytes. Set/unset is durable after reopen; original message pin, timestamp, history and draft unchanged. Unknown IDs rejected.
2. Multiple pinned chats sort first (recency within pinned section) in each separate project and Inbox, persisted on reopen, project memory intact.
3. Whole-chat pin/unpin independently retains message pins, answer passport, attachments, draft and original ordering metadata; idempotent.
4. Moving across projects and deleting a project preserves pin and content when moved into Inbox.
5. Idle C can be pinned with A/B owned by real two-slot ledger; active A/B guarded. Real GenerationRunner with mock transport preserves previously pinned A through terminal save while B remains independently owned.

Executed `python3 qa/ui_chat_pin_source_checks.py` (exit 0): grouped pinned vs other rows, accessible pin icon, menu "Закрепить чат"/"Открепить чат", project-local sorting; mutation checks own target; service validates whole-chat pin in initial and atomic subsequent saves. Re-ran `ui_background_source_checks.py` and `ui_generation_navigation_checks.py` (8 prior static groups PASS).

Real production ChatStore/GenerationLedger/GenerationRunner compiled using JVM Android filesystem doubles. No live API, real user data, physical device, actual Android Service execution or on-screen menu interaction. Static checks do not prove physical Android behavior.
