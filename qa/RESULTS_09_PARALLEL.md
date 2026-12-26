# Spark 0.9 parallel generation QA

Local Kotlin compiler and Android SDK 35; synthetic files/credentials, offline mock stream callbacks. No paid/live API, no actual user's data.

## Executed (exit 0)
- `run_parallel_generation_checks.sh` — **7/7** groups: production GenerationLedger, GenerationRunner and ChatStore (JVM Android filesystem doubles). Distinct chat ownership and epochs; same chat/third refusal; simultaneous admission contention and duplicate claims; target-specific stop/timeout/launch failure and stale callbacks; 50 actual claim-vs-expiry races with exactly one winner; unrelated guarded mutation and tombstone; atomic storage check prevents stale move/delete resurrection; two concurrent runner threads held by barrier until both reach mock transport, each with correct project instructions/memory/history/explicit file, exactly one call per chat, C draft saved while both stream, unrelated OLD deleted, A stopped with a single saved partial assistant, B independently completes with one saved assistant and its own usage/passport; fresh ledger cannot claim old jobs. Storage reopened and project memberships, pins, memory and drafts checked.
- `run_generation_checks.sh` — **8/8** groups, after replacing old global-owner duplicate assertion with duplicate for same chat.
- `run_background_generation_checks.sh` — **7/7** groups. Existing explicit limitation still holds: no durable intermediate stream checkpoint prior to terminal write; process death retains committed user turn, not guaranteed received partial text.
- `run_generation_scope_passport_checks.sh` — **6/6** groups. Corrected old test mistake where stale authoritative thread had a *different chatId* from request. New ledger refuses such cross-chat substitution.
- `ui_background_source_checks.py` — **5/5 static** groups. Manifest, bounded executor/two jobs, Intent IDs only, claim and watchdog, no paid automatic redelivery, separate private open & Stop PendingIntents/notification IDs, per-slot wake lock/timeout, remaining worker promoted before old note removal, pending idle watchdog, Activity pause/destroy not canceling, chat-scoped atomic save.
- `ui_generation_navigation_checks.py` — **3/3 static** groups. Projects entry above search; history/new chat/idle chat delete while another job runs; own chat send-stop state, third can draft and receives clear limit, unrelated job deltas do not touch current composer, no full stream HTML rebuild, reduced motion retained.

## What this does not prove
- These tests use production ledger/runner/store code but mock transport/Android filesystem and fixture compare-and-save closure. The real Android GenerationService callback, notification promotion, on-screen navigation, OS Process/Activity death and physical Samsung S25 FE performance were **not executed**.
- A fresh ledger/process has no outstanding job to replay; actual Android force-stop/OEM kill interrupts any ongoing request and durable text survives only as already written. No guarantee of remote cancellation or payment reversal.
- Static source checks are guardrails, not proof of device UI behavior. No live provider capability or billing was verified.
