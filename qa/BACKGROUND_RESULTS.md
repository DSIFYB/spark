# Lumen 0.5 foreground generation QA

## Independent gates (no real API)

- `bash qa/run_background_generation_checks.sh`: PASS, seven scenario groups using the **actual** `GenerationState.kt` ledger and runner with injected synthetic storage/stream. Success, UTF-8 streaming, ownership/duplicate claim, user commit-before-network, revision-safe old saves (two threads/latches), cancellation before preparation and during streaming, partial results on provider error, empty results, commit failure, input/vision validation. Terminal generation has one stable assistant message. This is pure JVM, not an Android service test.
- `python3 qa/ui_background_source_checks.py`: PASS manifest permissions/type, private same-process service (`stopWithTask=false`), synchronous visible foreground start before worker, explicit ID-only intent and no replay, notification privacy/immutable actions and optional permission, bounded wake lock, terminal teardown, Activity no generation ownership/cancel-on-destroy, stale-save fencing.
- Abrupt process death / force-stop closes the live request. The runner persists the accepted user turn before the API; currently it saves assistant text at termination, not intermediate checkpoints. A graceful Cancel or provider failure retains received partial text. No automatic replay/billing; Android/OEM/network/provider can interrupt even a foreground job.

## Disposable real-device fixture

`qa/make_background_fixture.sh /tmp/lumen-background-fixture.apk` creates a **QA-only** APK by copying source to a temporary directory, replacing only the API transport with deterministic 28-second synthetic deltas and only the credential read for reserved `fixture.invalid`, changing app ID to `dev.lumen.chat.backgroundqa`, and generating a separate temporary signature. It never uses a real key or calls a provider. The original source/release package stays unchanged. Never distribute this APK as Lumen.

`LUMEN_BACKGROUND_QA_DISPOSABLE=1 LUMEN_BACKGROUND_QA_QUICK=1 bash qa/ui_background_fixture_check.sh /tmp/lumen-background-fixture.apk emulator-5554 /tmp/lumen-background-ui-results`

Rootable disposable Android emulator only. The harness checks its serial, emulated system image, UID, and exact fixture APK package; it clears only the fixture package. Quick mode sends through the real composer, backgrounds app with HOME, reads foreground-service state and asserts the single completed response in actual app-private history; repeats with Android's `always_finish_activities` setting (restored). Full mode additionally tests foreground cancel, provider error, force-stop without replay, and API 33+ notification denial. Screenshots, accessibility XML, service/task dumps and private history snapshots contain only synthetic QA data.

Status: fixture scripts syntax/preparation checked; QA-only APK compiled and signed successfully with its independent package and key. Android execution depends on the disposable emulator being available. Do not equate JVM/static checks with verified runtime behavior. Physical Samsung S25 FE, Android 13/14/15 notification and task-manager behavior still require device verification.

Official Android platform references:

- [Start a foreground service](https://developer.android.com/develop/background-work/services/fgs/launch)
- [Foreground service types and permissions](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Notification runtime permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission)
- [Foreground service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)
