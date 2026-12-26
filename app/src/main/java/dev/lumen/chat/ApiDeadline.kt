package dev.lumen.chat

import java.io.IOException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Distinguishes local whole-operation expiry from user Stop and provider-idle timeout. */
internal class ApiDeadlineExceeded : IOException("Достигнут общий предел времени операции.")

internal class ApiDeadline private constructor(private val started:Long, private val durationNanos:Long) {
    companion object {
        fun after(milliseconds:Long):ApiDeadline {
            require(milliseconds in 1..TimeUnit.HOURS.toMillis(24))
            return ApiDeadline(System.nanoTime(),TimeUnit.MILLISECONDS.toNanos(milliseconds))
        }
    }

    fun remainingNanos():Long = (durationNanos-(System.nanoTime()-started)).coerceAtLeast(0)
    fun noLaterThan(other:ApiDeadline?):ApiDeadline =
        if(other!=null&&other.remainingNanos()<=remainingNanos())other else this
}

/** One shared watchdog; completed scopes revoke their scheduled task. The
 * scheduler never performs HTTP disconnect itself or waits for a network worker. */
internal class ApiDeadlineScope(
    private val parent:ApiCall,
    val call:ApiCall,
    deadline:ApiDeadline
):java.io.Closeable {
    private companion object {
        val watchdog=ScheduledThreadPoolExecutor(1){r->Thread(r,"spark-network-deadline").apply{isDaemon=true}}
            .apply{removeOnCancelPolicy=true}
    }
    private val future:ScheduledFuture<*> = watchdog.schedule({ call.expire() },deadline.remainingNanos(),TimeUnit.NANOSECONDS)
    override fun close(){
        future.cancel(false)
        call.cancel()
        parent.releaseChild(call)
    }
}
