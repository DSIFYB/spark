package dev.lumen.chat

import java.net.HttpURLConnection
import java.util.concurrent.CancellationException

/** Create one handle per call. Call cancel from any thread; network cleanup never blocks the UI. */
class ApiCall private constructor(private val deadline:ApiDeadline?) {
    constructor():this(null)
    private enum class Stop { USER, DEADLINE }
    private val lock = Any()
    @Volatile private var stop:Stop? = null
    private var connection: HttpURLConnection? = null
    private val children=LinkedHashSet<ApiCall>()

    val isCanceled: Boolean get() = stop != null
    internal val isExpired:Boolean get() = stop==Stop.DEADLINE

    /** A parallel worker owns its own HTTP handle but inherits the earlier
     * deadline and cancellation of its parent. */
    internal fun child():ApiCall=child(deadline)
    private fun child(budget:ApiDeadline?):ApiCall=synchronized(lock){
        check()
        ApiCall(budget).also{children.add(it)}
    }
    internal fun bounded(milliseconds:Long):ApiDeadlineScope {
        val bound=ApiDeadline.after(milliseconds).noLaterThan(deadline)
        val child=child(bound)
        return try{ApiDeadlineScope(this,child,bound)}
        catch(e:Exception){releaseChild(child);child.cancel();throw e}
    }
    internal fun releaseChild(child:ApiCall)=synchronized(lock){children.remove(child);Unit}

    fun cancel()=stop(Stop.USER)
    internal fun expire()=stop(Stop.DEADLINE)
    private fun stop(reason:Stop) {
        val pending = synchronized(lock) {
            if (stop!=null) return
            stop=reason
            (connection to children.toList()).also{children.clear()}
        }
        pending.second.forEach{it.stop(reason)}
        val active=pending.first
        if (active != null) {
            Thread({ runCatching { active.disconnect() } }, "lumen-http-cancel")
                .apply { isDaemon = true }
                .start()
        }
    }

    internal fun check() {
        if(stop==null&&deadline?.remainingNanos()==0L)expire()
        when{
            stop==Stop.USER||Thread.currentThread().isInterrupted->throw CancellationException("Запрос остановлен")
            stop==Stop.DEADLINE->throw ApiDeadlineExceeded()
        }
    }

    /** Socket idle limits are also clamped by the remaining whole-operation
     * budget. The watchdog handles active or stalled I/O independently. */
    internal fun timeoutCap(configured:Int):Int{
        check()
        val nanos=deadline?.remainingNanos()?:return configured
        if(nanos==0L){expire();check()}
        return minOf(configured,((nanos+999_999L)/1_000_000L).coerceIn(1,Int.MAX_VALUE.toLong()).toInt())
    }

    internal fun attach(value: HttpURLConnection) = synchronized(lock) {
        check()
        kotlin.check(connection == null) { "ApiCall is already in use" }
        connection = value
    }

    internal fun detach(value: HttpURLConnection) = synchronized(lock) {
        if (connection === value) connection = null
    }
}
