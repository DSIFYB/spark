# Spark 0.8 — project/pin and answer passport QA

Run against the 0.8 production `Data.kt` source using the restored official Kotlin compiler, Android API 35 compile-time jar, JVM-only `Context`/`AtomicFile` shims and a disposable synthetic filesystem. No network, provider requests, user chat files or Android Keystore access.

## Executed: project/pin storage (`qa/run_project_checks.sh`)

**7/7 scenario groups PASS, process exit 0.**

- Handwritten legacy JSON without project/pin fields opens Inbox; original bytes unchanged after read, messages, draft, attachments, web sources, research plan and legacy endpoint memory retained.
- Project creation/rename, isolated Inbox/A/B lists, move to project or Inbox, invalid target rejected, stale project membership remains visible in Inbox.
- Project+endpoint memory scope survives store reopen, legacy Inbox memory retained, invalid scope write rejected.
- Explicit active project instructions/memory and current chat are in prepared context; unrelated chat/memory/description/files excluded. A selected project file can be explicitly attached.
- Project files: max 20 distinct IDs, invalid ID and empty project name rejected; only unreferenced imported images removed, path identity checked.
- Pin by stable message ID persists/reopens; duplicate/unknown ID ignored; removed assistant pin drops, unpin retains text; max100 pins without deleting messages.
- Delete project moves associated chats to Inbox without losing draft, messages, pins or chat-used attachments; clears that project's memory for all stored endpoints; shared image references survive other project/chat removal until no remaining reference.

## Executed: answer passport (`qa/run_passport_checks.sh`)

**4/4 scenario groups PASS, process exit 0.**

- Requested model and provider-reported model remain distinct; missing counters/report are null, conflicting model not presented as verified.
- Invalid provider host/credentials/path/query/port, bad numbers/status/mode, excessive labels and common credential-shaped labels rejected/bounded.
- Assistant-only JSON roundtrip, legacy metadata absent, malicious user-injected metadata and fake numeric strings ignored; invalid host secret not retained.
- Passport metadata removed from future ContextBuilder output; normal message text unchanged.

These are actual JVM tests of production storage/codec/context methods, not an Android Activity/Keystore/device test. No physical Samsung test, actual API request, real project-file picker, or full APK upgrade with existing user data has been performed by this QA run. Arena has separate test harness. Scope invalidation/foreground generation and UI project mutations have separate regression checks.
