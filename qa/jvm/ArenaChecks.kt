package dev.lumen.chat

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger

fun main() {
    val config = ApiConfig("https://fixture.invalid/v1", "fixture-key")
    val text = "Один и тот же запрос."
    fun terminal(out: ConcurrentHashMap<String, ArenaResult>, finish: CountDownLatch): (ArenaResult) -> Unit = { r ->
        if (r.state != ArenaState.RUNNING) {
            check(out.putIfAbsent(r.modelId, r) == null) { "Duplicate terminal event" }
            finish.countDown()
        }
    }

    // One simultaneous invocation per selected model, identical single user turn, no extra context.
    val seen = ConcurrentHashMap<String, AtomicInteger>()
    val started = CountDownLatch(3)
    val result = ConcurrentHashMap<String, ArenaResult>()
    val finish = CountDownLatch(3)
    val models = listOf("model-a", "model-b", "model-c")
    val run = ArenaBatch(config, models, text, terminal(result, finish), { cfg, model, messages, call, delta ->
        check(cfg === config)
        check(messages == listOf(RequestMessage("user", text)))
        check(seen.computeIfAbsent(model) { AtomicInteger() }.incrementAndGet() == 1)
        started.countDown()
        check(started.await(3, TimeUnit.SECONDS)) { "Models must be independent concurrent calls" }
        call.check()
        delta("Привет ")
        delta(model)
        if (model == "model-c") null else ApiUsage(11, 6, if (model == "model-a") 4 else null)
    })
    run.start()
    check(finish.await(5, TimeUnit.SECONDS))
    check(seen.keys == models.toSet())
    check(result.values.all { it.state == ArenaState.COMPLETE && it.elapsedMs >= 0L })
    check(result["model-a"]?.text == "Привет model-a")
    check(result["model-a"]?.usage == ApiUsage(11, 6, 4))
    check(result["model-b"]?.usage == ApiUsage(11, 6, null))
    check(result["model-c"]?.usage == null)
    check(runCatching { run.start() }.isFailure)
    println("PASS 3 independent model calls, single identical user message, exact usage or absence, no replay")

    // Failure in one model never retries or discards other model results; retain partial text.
    val errors = ConcurrentHashMap<String, ArenaResult>()
    val errorDone = CountDownLatch(2)
    val errorCalls = AtomicInteger()
    ArenaBatch(config, listOf("ok", "rate"), text, terminal(errors, errorDone), { _, model, _, _, delta ->
        errorCalls.incrementAndGet()
        delta(model)
        if (model == "rate") throw ApiException("rate limited", 429)
        ApiUsage(3, 4, null)
    }).start()
    check(errorDone.await(5, TimeUnit.SECONDS))
    check(errorCalls.get() == 2)
    check(errors["rate"]?.state == ArenaState.ERROR && errors["rate"]?.text == "rate")
    check(errors["rate"]?.error?.contains("лимит") == true)
    check(errors["ok"]?.state == ArenaState.COMPLETE)
    println("PASS independent HTTP error, partial output, other result retained, no retry")

    // Explicit cancellation acts on all calls, including a model still waiting for its answer.
    val pending = CountDownLatch(2)
    val cancelled = ConcurrentHashMap<String, ArenaResult>()
    val cancelDone = CountDownLatch(2)
    val cancelRun = ArenaBatch(config, listOf("one", "two"), text, terminal(cancelled, cancelDone), { _, _, _, call, delta ->
        delta("часть ")
        pending.countDown()
        while (!call.isCanceled) Thread.sleep(10)
        call.check()
        throw CancellationException()
    })
    cancelRun.start()
    check(pending.await(3, TimeUnit.SECONDS))
    cancelRun.cancel()
    check(cancelDone.await(5, TimeUnit.SECONDS))
    check(cancelled.values.all { it.state == ArenaState.CANCELLED && it.text == "часть " })
    println("PASS cancel both independent calls; partial answers retained")

    // Local bound is deliberate: stop the oversized stream, label partial result, never retry.
    val limits = ConcurrentHashMap<String, ArenaResult>()
    val limitDone = CountDownLatch(2)
    val limitedCalls = AtomicInteger()
    ArenaBatch(config, listOf("large", "small"), text, terminal(limits, limitDone), { _, model, _, _, delta ->
        limitedCalls.incrementAndGet()
        delta(if (model == "large") "x".repeat(ARENA_MAX_ANSWER_CHARS + 100) else "ok")
        null
    }).start()
    check(limitDone.await(5, TimeUnit.SECONDS))
    check(limitedCalls.get() == 2)
    check(limits["large"]?.state == ArenaState.ERROR && limits["large"]?.text?.length == ARENA_MAX_ANSWER_CHARS)
    check(limits["small"]?.state == ArenaState.COMPLETE)
    check(runCatching { ArenaBatch(config, listOf("same", "same"), text, {}) }.isFailure)
    check(runCatching { ArenaBatch(config, listOf("1", "2", "3", "4"), text, {}) }.isFailure)
    check(runCatching { ArenaBatch(config, listOf("1", "2"), " ", {}) }.isFailure)
    println("PASS bounded output, unique 2–3 models, nonempty prompt validated")
    // A hidden/closed comparison holds its lease through actual cancellation,
    // not just a stop gesture. A stale token cannot release a newer comparison.
    val lease = checkNotNull(ArenaComparisonLease.tryAcquire())
    check(ArenaComparisonLease.hasActiveComparison())
    check(ArenaComparisonLease.tryAcquire() == null)
    ArenaComparisonLease.release(Any())
    check(ArenaComparisonLease.hasActiveComparison())
    val leaseStarted = CountDownLatch(2)
    val allowFinish = CountDownLatch(1)
    val leaseDone = CountDownLatch(2)
    val leaseRemaining = AtomicInteger(2)
    val leasedRun = ArenaBatch(config, listOf("l-one", "l-two"), text, { r ->
        if (r.state != ArenaState.RUNNING) {
            if (leaseRemaining.decrementAndGet() == 0) ArenaComparisonLease.release(lease)
            leaseDone.countDown()
        }
    }, { _, _, _, call, _ ->
        leaseStarted.countDown()
        while (!call.isCanceled) Thread.sleep(5)
        check(allowFinish.await(3, TimeUnit.SECONDS))
        call.check()
        null
    })
    leasedRun.start()
    check(leaseStarted.await(3, TimeUnit.SECONDS))
    leasedRun.cancel()
    check(ArenaComparisonLease.hasActiveComparison()) { "Cancel gesture alone must not release lease" }
    allowFinish.countDown()
    check(leaseDone.await(5, TimeUnit.SECONDS))
    check(!ArenaComparisonLease.hasActiveComparison())
    val newer = checkNotNull(ArenaComparisonLease.tryAcquire())
    ArenaComparisonLease.release(lease)
    check(ArenaComparisonLease.hasActiveComparison())
    ArenaComparisonLease.release(newer)
    check(!ArenaComparisonLease.hasActiveComparison())
    println("PASS lease excludes overlapping paid runs, holds through actual worker cancellation and ignores stale releases")
    println("5 Arena fixture scenario groups passed.")
}
