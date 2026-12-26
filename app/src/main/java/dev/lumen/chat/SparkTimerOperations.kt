package dev.lumen.chat

import android.content.Context
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android timer work is local, but its ledger commits and platform binder
 * calls can block. Keep broadcast handling, startup recovery and card reads
 * off the UI thread, in order, without giving a card access to mutation.
 */
internal object SparkTimerOperations {
    private val worker=ThreadPoolExecutor(0,1,15L,TimeUnit.SECONDS,LinkedBlockingQueue()) { job ->
        Thread(job,"spark-timer-operations").apply{isDaemon=true}
    }
    private val restoredOnEntry=AtomicBoolean(false)

    fun execute(block:()->Unit){worker.execute(block)}

    fun restoreOnAppEntry(context:Context){
        if(!restoredOnEntry.compareAndSet(false,true))return
        val app=context.applicationContext
        try {
            execute { if(runCatching{SparkTimers.restore(app)}.isFailure)restoredOnEntry.set(false) }
        }catch(e:RuntimeException){
            restoredOnEntry.set(false)
            throw e
        }
    }
}
