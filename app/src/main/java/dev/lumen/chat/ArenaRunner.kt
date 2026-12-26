package dev.lumen.chat

import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** An arena run is deliberately separate from chat history, memory and its foreground service. */
internal enum class ArenaState { RUNNING, COMPLETE, CANCELLED, ERROR }

internal data class ArenaResult(
    val modelId: String,
    val text: String = "",
    val elapsedMs: Long = 0L,
    val state: ArenaState = ArenaState.RUNNING,
    val usage: ApiUsage? = null,
    val error: String? = null
)

internal const val ARENA_MAX_PROMPT_CHARS = 12_000
internal const val ARENA_MAX_ANSWER_CHARS = 100_000

/**
 * Process-local lease for paid comparisons. Arena and chat starts both execute on
 * Android's main thread; a comparison holds the lease through every terminal worker
 * event, not merely while its Activity or UI is visible.
 */
internal object ArenaComparisonLease {
    private val owner = AtomicReference<Any?>(null)
    fun tryAcquire(): Any? {
        val token = Any()
        return WorkExecutionLease.whileFree { if (owner.compareAndSet(null, token)) token else null }
    }
    fun hasActiveComparison(): Boolean = owner.get() != null
    fun release(token: Any) { owner.compareAndSet(token, null) }
}

/** One transport invocation per selected model; no replay, fallback or automatic retry. */
internal typealias ArenaTransport = (ApiConfig, String, List<RequestMessage>, ApiCall, (String) -> Unit) -> ApiUsage?

internal typealias ArenaInfoTransport = (ApiConfig,String,List<RequestMessage>,ApiCall,(ApiResponseInfo)->Unit,(String)->Unit)->ApiUsage?
private class ArenaOutputTruncated(val usage:ApiUsage?):Exception()

/** Keep the same transport seam, but make an explicit provider output limit
 * a partial result rather than a successful comparison. */
internal fun arenaTransportWithInfo(stream:ArenaInfoTransport):ArenaTransport = { cfg, model, messages, call, delta ->
    var info:ApiResponseInfo?=null
    var truncated=false
    val usage=stream(cfg,model,messages,call,{next->info=next;truncated=truncated||next.outputTruncated},delta)
    call.check()
    val reported=info?.usage?:usage
    if(truncated)throw ArenaOutputTruncated(reported)
    reported
}

internal class ArenaBatch(
    private val config: ApiConfig,
    val modelIds: List<String>,
    private val prompt: String,
    private val onUpdate: (ArenaResult) -> Unit,
    private val transport: ArenaTransport = arenaTransportWithInfo { cfg, model, messages, call, info, delta ->
        ApiClient.streamWithInfo(cfg,model,messages,null,null,call,info,delta)
    },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val totalBudgetMs:Long = 30L*60_000L
) {
    init {
        require(modelIds.size in 2..3 && modelIds.distinct().size == modelIds.size)
        require(modelIds.all { it.isNotBlank() && it.length <= 512 })
        require(prompt.isNotBlank() && prompt.length <= ARENA_MAX_PROMPT_CHARS)
        require(totalBudgetMs in 1..TimeUnit.HOURS.toMillis(24))
    }

    private val started = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val parent = ApiCall()
    private val worker = Executors.newFixedThreadPool(modelIds.size)

    fun start() {
        check(started.compareAndSet(false, true)) { "Arena may be started only once" }
        // Exactly the same single user message is passed to every model.
        val messages = listOf(RequestMessage("user", prompt))
        var submitted = 0
        val left=AtomicInteger(modelIds.size)
        var scope:ApiDeadlineScope?=null
        fun finished(){if(left.decrementAndGet()==0)scope?.close()}
        try {
            val bounded=parent.bounded(totalBudgetMs)
            scope=bounded
            for (model in modelIds) {
                val call=bounded.call.child()
                try {
                    worker.execute {
                        try{runModel(model,messages,call)}
                        finally{bounded.call.releaseChild(call);finished()}
                    }
                    submitted++
                }catch(e:Exception){
                    bounded.call.releaseChild(call)
                    throw e
                }
            }
        } catch (e: Exception) {
            // Terminal events exist even if a worker could not be scheduled.
            // Already submitted workers retain their lease until they finish.
            val expiry=e is ApiDeadlineExceeded
            if(!expiry)parent.cancel()
            modelIds.drop(submitted).forEach { model ->
                try{
                    val byUser=cancelled.get()||e is CancellationException
                    onUpdate(ArenaResult(model,state=if(byUser)ArenaState.CANCELLED else ArenaState.ERROR,
                        error=if(byUser)null else if(expiry)deadlineMessage else "Не удалось запустить запрос."))
                }finally{finished()}
            }
        } finally {
            worker.shutdown()
        }
    }

    private val deadlineMessage="Достигнут общий предел времени сравнения. Полученная часть ответа сохранена; повтор не выполнялся."

    fun cancel() {
        cancelled.set(true)
        parent.cancel()
    }

    private fun runModel(model: String, messages: List<RequestMessage>, call: ApiCall) {
        val start = nowMs()
        val text = StringBuilder()
        var lastUpdate = start
        var limited = false
        var usage: ApiUsage? = null
        var error: String? = null
        var state = ArenaState.RUNNING
        fun publish() {
            onUpdate(ArenaResult(model, text.toString(), (nowMs() - start).coerceAtLeast(0L), state, usage, error))
        }
        try {
            call.check()
            publish()
            usage = transport(config, model, messages, call) { delta ->
                call.check()
                val remaining = ARENA_MAX_ANSWER_CHARS - text.length
                if (delta.length > remaining) {
                    var take = remaining.coerceAtLeast(0)
                    if (take > 0 && Character.isHighSurrogate(delta[take - 1])) take--
                    if (take > 0) text.append(delta, 0, take)
                    limited = true
                    call.cancel()
                    throw CancellationException("Arena output limit")
                }
                text.append(delta)
                val now = nowMs()
                if (now - lastUpdate >= 160L) {
                    lastUpdate = now
                    publish()
                }
            }
            call.check()
            if (text.isBlank()) {
                state = ArenaState.ERROR
                error = "Модель не вернула текст ответа."
            } else {
                state = ArenaState.COMPLETE
            }
        } catch (e: Exception) {
            when {
                limited -> {
                    state = ArenaState.ERROR
                    error = "Достигнут локальный предел длины ответа. Показана полученная часть."
                }
                cancelled.get() || e is CancellationException -> state = ArenaState.CANCELLED
                e is ApiDeadlineExceeded || call.isExpired -> {state=ArenaState.ERROR;error=deadlineMessage}
                e is ArenaOutputTruncated -> {
                    usage=e.usage;state=ArenaState.ERROR
                    error="Провайдер ограничил длину ответа. Показана полученная часть."
                }
                call.isCanceled -> state = ArenaState.CANCELLED
                else -> {
                    state = ArenaState.ERROR
                    // ApiException messages are already sanitized by the shared transport.
                    error = when {
                        e is ApiException && e.statusCode in listOf(401, 403) -> "API не принял ключ или доступ к модели."
                        e is ApiException && e.statusCode == 429 -> "Достигнут лимит запросов API."
                        e is ApiException -> e.message ?: "Ошибка API."
                        else -> "Не удалось получить ответ от API."
                    }
                }
            }
        } finally {
            if (state == ArenaState.RUNNING) state = ArenaState.ERROR
            if (limited) {
                state = ArenaState.ERROR
                error = "Достигнут локальный предел длины ответа. Показана полученная часть."
            }
            publish()
        }
    }
}
