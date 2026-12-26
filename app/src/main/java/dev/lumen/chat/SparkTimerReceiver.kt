package dev.lumen.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Private receiver: no model invocation, Activity launch or foreground service. */
class SparkTimerReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        when(intent.action){
            SparkTimers.TRIGGER->{
                val id=intent.getStringExtra("timer_id")?.takeIf(::validLocalId)?:return
                val deadline=intent.getLongExtra("timer_deadline",-1L)
                val boot=intent.getIntExtra("timer_boot",-1)
                if(deadline<0||boot<0||intent.dataString!="spark-timer://occurrence/$id/$deadline")return
                dispatch(context){SparkTimers.receive(it,id,deadline,boot)}
            }
            Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"->dispatch(context){context->SparkTimers.restore(context)}
        }
    }
    private fun dispatch(context:Context,block:(Context)->Unit){
        val app=context.applicationContext
        val pending=goAsync()
        try {
            SparkTimerOperations.execute {
                try { runCatching{block(app)} }
                finally { pending.finish() }
            }
        }catch(_:RuntimeException){pending.finish()}
    }
}
