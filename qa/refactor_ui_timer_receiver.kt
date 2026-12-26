package dev.lumen.chat

import android.content.Context
import android.content.Intent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Timer engine stand-in; exercises the production Android receiver's actual
 * dispatch and asynchronous completion logic, not the SDK's JVM stubs. */
internal object SparkTimers {
    const val TRIGGER="dev.lumen.chat.TIMER_TRIGGER"
    val entered=CountDownLatch(1)
    val release=CountDownLatch(1)
    val deliveries=AtomicInteger()
    val restorations=AtomicInteger()
    @Volatile var worker:String?=null
    @Volatile var processContext=false
    fun restore(context:Context){
        processContext=context.applicationContext===context
        worker=Thread.currentThread().name
        restorations.incrementAndGet()
        entered.countDown()
        check(release.await(12,TimeUnit.SECONDS))
        throw IllegalStateException("simulated storage error")
    }
    fun receive(context:Context,id:String,deadline:Long,boot:Int){
        check(context.applicationContext===context)
        check(id=="b6d048d7-ebc7-41aa-b0e6-55f72a94c37f"&&deadline==120_000L&&boot==19)
        deliveries.incrementAndGet()
    }
}

fun main(){
    val app=Context()
    val receiverContext=Context(app)
    val returned=CountDownLatch(1)
    val receiver=SparkTimerReceiver()
    val caller=Thread({
        try { receiver.onReceive(receiverContext,Intent(Intent.ACTION_BOOT_COMPLETED)) }
        finally { returned.countDown() }
    },"fixture-main")
    caller.start()
    try {
        check(SparkTimers.entered.await(8,TimeUnit.SECONDS))
        check(returned.await(2,TimeUnit.SECONDS)){"Receiver blocked its caller during a slow system restore"}
        check(SparkTimers.processContext&&SparkTimers.worker!="fixture-main"&&receiver.pending.size==1)
        check(receiver.pending[0].done.count==1L){"PendingResult was finished before restore ended"}
        val id="b6d048d7-ebc7-41aa-b0e6-55f72a94c37f"
        fun trigger(uri:String)=Intent(SparkTimers.TRIGGER,uri,mapOf("timer_id" to id,"timer_deadline" to 120_000L,"timer_boot" to 19))
        receiver.onReceive(receiverContext,trigger("spark-timer://occurrence/$id/999"))
        check(receiver.pending.size==1){"Invalid occurrence scheduled work"}
        receiver.onReceive(receiverContext,trigger("spark-timer://occurrence/$id/120000"))
        check(receiver.pending.size==2&&SparkTimers.deliveries.get()==0){"Validated delivery did not queue behind restore"}
    }finally{
        SparkTimers.release.countDown()
        caller.join()
    }
    check(receiver.pending.all{it.done.await(2,TimeUnit.SECONDS)&&it.finishCount.get()==1})
    check(SparkTimers.restorations.get()==1&&SparkTimers.deliveries.get()==1)
    println("PASS actual timer receiver returns while restore is blocked, orders valid delivery, rejects wrong occurrence and always finishes once even after failure")
}
