package dev.lumen.chat

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject
import java.util.Locale

/** Independent app-owned timers. No generation session, model request, wall-clock scheduling or service. */
internal object SparkTimers {
    const val CHANNEL="spark_owned_timer_v1"
    const val TRIGGER="dev.lumen.chat.TIMER_TRIGGER"
    private const val PREFIX="timer_"
    private const val OP_PREFIX="cancel_"
    private const val MAX_ACTIVE=8
    private const val MAX_RECORDS=4096
    private const val MAX_CANCEL_RECORDS=8192
    enum class State { RUNNING, FINISHED, CANCELLED, INTERRUPTED }
    data class Status(val state:State,val remainingMs:Long,val exact:Boolean,val notificationEnabled:Boolean,val registeredExact:Boolean=exact)
    data class Result(val text:String,val success:Boolean,val timerReceipt:SparkTimerReceipt?=null)
    private enum class Phase { SCHEDULING, RUNNING, FINISHED, CANCELLED, INTERRUPTED }
    private data class Record(val receipt:SparkTimerReceipt,val phase:Phase)
    private val lock=Any()
    @Volatile private var knownBoot:Int?=null
    private fun boot(context:Context):Int=knownBoot?:runCatching{
        Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT,-1)
    }.getOrDefault(-1).also{if(it>=0)knownBoot=it}
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences("spark_owned_timers_v1",Context.MODE_PRIVATE)
    private fun decode(raw:Any?):Record?=runCatching{
        val json=JSONObject(raw as String)
        require(json.keys().asSequence().toSet()==setOf("receipt","phase"))
        Record(checkNotNull(SparkTimerReceipt.fromJson(json.getJSONObject("receipt"))),Phase.valueOf(json.getString("phase")))
    }.getOrNull()
    private fun get(store:SharedPreferences,id:String):Record?=if(validLocalId(id))decode(store.getString(PREFIX+id,null))?.takeIf{it.receipt.id==id}else null
    private fun get(c:Context,id:String):Record?=get(prefs(c),id)
    private fun rows(c:Context):List<Record> = prefs(c).all.mapNotNull{(k,v)->
        if(k.startsWith(PREFIX))decode(v)?.takeIf{PREFIX+it.receipt.id==k}else null
    }
    private fun save(store:SharedPreferences,r:Record):Boolean=runCatching{
        store.edit().putString(PREFIX+r.receipt.id,JSONObject().put("receipt",r.receipt.toJson()).put("phase",r.phase.name).toString()).commit()
    }.getOrDefault(false)
    private fun save(c:Context,r:Record):Boolean=save(prefs(c),r)
    private fun alarm(c:Context)=c.getSystemService(AlarmManager::class.java)
    private fun exactAllowed(c:Context)=Build.VERSION.SDK_INT<31||runCatching{alarm(c).canScheduleExactAlarms()}.getOrDefault(false)
    private fun notifyManager(c:Context)=c.getSystemService(NotificationManager::class.java)
    private fun tr(c:Context,ru:String,en:String)=SparkLocale.t(c,ru,en)
    private fun createChannel(c:Context){
        val name=tr(c,"Таймер Spark","Spark timer")
        notifyManager(c).createNotificationChannel(NotificationChannel(CHANNEL,name,NotificationManager.IMPORTANCE_HIGH).apply{
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            enableVibration(true)
        })
    }
    private fun notifications(c:Context):Boolean=runCatching{
        (Build.VERSION.SDK_INT<33||c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)&&
            notifyManager(c).areNotificationsEnabled()&&
            notifyManager(c).getNotificationChannel(CHANNEL)?.importance?.let{it!=NotificationManager.IMPORTANCE_NONE}==true
    }.getOrDefault(false)
    private fun pending(c:Context,r:SparkTimerReceipt,flags:Int):PendingIntent?{
        val intent=Intent(c,SparkTimerReceiver::class.java).apply{
            action=TRIGGER;data=Uri.parse("spark-timer://occurrence/${r.id}/${r.deadlineElapsed}")
            putExtra("timer_id",r.id);putExtra("timer_deadline",r.deadlineElapsed);putExtra("timer_boot",r.bootCount)
        }
        return PendingIntent.getBroadcast(c,0,intent,PendingIntent.FLAG_IMMUTABLE or flags)
    }
    /** Return actual registered mode; on permission race retry once inexactly. */
    private fun arm(c:Context,r:SparkTimerReceipt):Boolean{
        val pi=checkNotNull(pending(c,r,PendingIntent.FLAG_UPDATE_CURRENT))
        if(exactAllowed(c))try{
            alarm(c).setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,r.deadlineElapsed,pi)
            return true
        }catch(_:SecurityException){/* Android revoked permission between check and registration. */}
        alarm(c).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,r.deadlineElapsed,pi)
        return false
    }
    private fun disarm(c:Context,r:SparkTimerReceipt){
        pending(c,r,PendingIntent.FLAG_NO_CREATE)?.let{alarm(c).cancel(it);it.cancel()}
    }
    private fun remaining(c:Context,r:SparkTimerReceipt)=TimerClock.remaining(r.startedElapsed,r.deadlineElapsed,r.bootCount,boot(c),SystemClock.elapsedRealtime())
    private fun state(c:Context,record:Record):Status{
        val r=record.receipt;val remain=remaining(c,r)
        val current=when(record.phase){
            Phase.CANCELLED->State.CANCELLED
            Phase.FINISHED->State.FINISHED
            Phase.INTERRUPTED,Phase.SCHEDULING->State.INTERRUPTED
            Phase.RUNNING->when(remain){null->State.INTERRUPTED;0L->State.FINISHED;else->State.RUNNING}
        }
        return Status(current,if(current==State.RUNNING)remain!! else 0L,r.exact&&exactAllowed(c),notifications(c),r.exact)
    }
    private fun active(c:Context,r:Record)=r.phase==Phase.RUNNING&&(remaining(c,r.receipt)?:0L)>0L
    fun status(context:Context,id:String):Status?=synchronized(lock){runCatching{get(context,id)?.let{state(context,it)}}.getOrNull()}
    /** A historical UI receipt must match the full registered token, clock, and
     * duration. A permission-mode change does not replace that occurrence. */
    fun status(context:Context,receipt:SparkTimerReceipt):Status?=synchronized(lock){
        runCatching{get(context,receipt.id)?.takeIf{it.receipt.sameOccurrence(receipt)}?.let{state(context,it)}}.getOrNull()
    }
    fun runningCount(context:Context):Int=synchronized(lock){runCatching{rows(context).count{active(context,it)}}.getOrDefault(0)}
    private fun duration(ms:Long):String {
        val sec=(ms.coerceAtLeast(0)+999)/1000
        return if(sec>=3600)String.format(Locale.ROOT,"%d:%02d:%02d",sec/3600,(sec/60)%60,sec%60)
        else String.format(Locale.ROOT,"%02d:%02d",sec/60,sec%60)
    }
    private fun warning(c:Context,r:SparkTimerReceipt):String{
        val messages=mutableListOf<String>()
        if(r.exact&&!exactAllowed(c))messages+=tr(c,"Разрешение на точные будильники изменилось; сигнал таймера не гарантирован.","Exact-alarm permission has changed; the timer alert is not guaranteed.")
        else if(!r.exact)messages+=tr(c,"Android может задержать сигнал без разрешения на точные будильники.","Android may delay the alert without exact-alarm permission.")
        if(!notifications(c))messages+=tr(c,"Уведомления отключены — таймер отсчитает время, но сигнал на телефоне не гарантирован.","Notifications are disabled. The countdown runs, but a phone alert is not guaranteed.")
        return if(messages.isEmpty())"" else "\n"+messages.joinToString(" ")
    }
    private fun existing(c:Context,r:Record,durationMs:Long):Result{
        if(r.receipt.durationMs!=durationMs)return Result(tr(c,"Этот запрос уже связан с другим таймером.","This request already has a different timer."),false)
        return when(state(c,r).state){
            State.RUNNING->Result(tr(c,"Таймер уже идёт: осталось ","Timer already running: ")+duration(state(c,r).remainingMs)+warning(c,r.receipt),true,r.receipt)
            State.FINISHED->Result(tr(c,"Этот таймер уже завершился.","This timer has already finished."),true,r.receipt)
            State.CANCELLED->Result(tr(c,"Этот таймер был отменён.","This timer was cancelled."),false)
            State.INTERRUPTED->Result(tr(c,"Этот таймер прерван. Отправь новый запрос для запуска.","This timer was interrupted. Send a new request to start one."),false)
        }
    }
    private fun create(c:Context,command:AgentTimerIntent.Command.Create,id:String):Result{
        if(!validLocalId(id)||prefs(c).contains(OP_PREFIX+id))return Result(tr(c,"Не удалось связать таймер с запросом.","Could not bind timer to request."),false)
        // A corrupt saved request must never silently become a new registration.
        if(prefs(c).contains(PREFIX+id))return get(c,id)?.let{existing(c,it,command.durationMs)}
            ?:Result(tr(c,"Запись этого таймера повреждена. Отправь новый запрос.","This timer record is unreadable. Send a new request."),false)
        // Preserve request IDs; refuse new registrations before a bounded
        // ledger can grow without limit. No old request may become fresh again.
        if(prefs(c).all.keys.count{it.startsWith(PREFIX)}>=MAX_RECORDS)
            return Result(tr(c,"История таймеров заполнена. Новый таймер не запущен.","Timer history is full. New timer not started."),false)
        if(runningCount(c)>=MAX_ACTIVE)return Result(tr(c,"Уже запущено восемь таймеров. Отмени один.","Eight timers are already running. Cancel one first."),false)
        val bootCount=boot(c)
        if(bootCount<0)return Result(tr(c,"Не удалось подтвердить время работы телефона. Таймер не запущен.","Could not verify the phone uptime. Timer not started."),false)
        runCatching{createChannel(c)}
        val now=SystemClock.elapsedRealtime()
        val initial=SparkTimerReceipt(id,command.durationMs,now,now+command.durationMs,bootCount,exactAllowed(c),notifications(c))
        if(!save(c,Record(initial,Phase.SCHEDULING)))return Result(tr(c,"Не удалось сохранить таймер. Он не запущен.","Could not save timer. It was not started."),false)
        val registered=runCatching{initial.copy(exact=arm(c,initial))}
        val receipt=registered.getOrNull()
        if(receipt==null||!save(c,Record(receipt,Phase.RUNNING))){
            runCatching{disarm(c,initial)}
            save(c,Record(initial,Phase.INTERRUPTED))
            return Result(tr(c,"Не удалось подтвердить запуск таймера. Отправь новый запрос.","Could not confirm timer registration. Send a new request."),false)
        }
        return Result(tr(c,"Засекла ","Timer started for ")+duration(receipt.durationMs)+tr(c,". Можешь продолжать диалог.",". You can keep chatting.")+warning(c,receipt),true,receipt)
    }
    private fun cancel(c:Context,record:Record):Boolean{
        if(!active(c,record))return false
        // Persist cancellation first; a queued broadcast then cannot alert.
        if(!save(c,record.copy(phase=Phase.CANCELLED)))return false
        runCatching{disarm(c,record.receipt)}
        return true
    }
    private enum class Claim { READY,INVALID,ALREADY_DONE,ALREADY_OTHER,LIMIT,UNCONFIRMED }
    /** Persist the exact turn before mutating; a later replay is never fresh. */
    private fun claimCancellation(store:SharedPreferences,id:String):Claim{
        if(!validLocalId(id)||store.contains(PREFIX+id))return Claim.INVALID
        val key=OP_PREFIX+id
        if(store.contains(key))return if(store.getString(key,null)=="done")Claim.ALREADY_DONE else Claim.ALREADY_OTHER
        if(store.all.keys.count{it.startsWith(OP_PREFIX)}>=MAX_CANCEL_RECORDS)return Claim.LIMIT
        return if(store.edit().putString(key,"claimed").commit())Claim.READY else Claim.UNCONFIRMED
    }
    private fun finishCancellation(store:SharedPreferences,id:String,success:Boolean){
        // Even if recording the result fails, the claim survives.
        runCatching{store.edit().putString(OP_PREFIX+id,if(success)"done" else "failed").commit()}
    }
    private fun cancelOnce(c:Context,id:String,operation:()->Result):Result{
        val store=prefs(c)
        return when(val claim=claimCancellation(store,id)){
            Claim.READY->operation().also{finishCancellation(store,id,it.success)}
            Claim.INVALID->Result(tr(c,"Не удалось связать отмену с запросом.","Could not bind cancellation to request."),false)
            Claim.ALREADY_DONE,Claim.ALREADY_OTHER->Result(tr(c,"Этот запрос отмены уже обработан. Проверь активные таймеры.","This cancellation request was already processed. Check active timers."),claim==Claim.ALREADY_DONE)
            Claim.LIMIT->Result(tr(c,"Лимит истории отмен исчерпан. Таймеры не изменены.","Cancellation history limit reached. Timers unchanged."),false)
            Claim.UNCONFIRMED->Result(tr(c,"Не удалось сохранить команду отмены. Таймеры не изменены.","Could not save cancellation command. Timers unchanged."),false)
        }
    }

    internal enum class ReceiptCancellation {
        CANCELLED, FINISHED, ALREADY_CANCELLED, INTERRUPTED, UNAVAILABLE, UNCONFIRMED, REPLAY_DONE, REPLAY_UNCERTAIN, INVALID, LIMIT
    }
    /** Exact-receipt path. No enumeration or fall back to another current timer.
     * The same state machine is used on Android and in the disk-backed test. */
    internal fun cancelReceiptForTurn(store:SharedPreferences,expected:SparkTimerReceipt,id:String,
                                      currentBoot:Int,now:()->Long,disarm:(SparkTimerReceipt)->Unit):ReceiptCancellation=synchronized(lock){
        when(claimCancellation(store,id)){
            Claim.INVALID->return@synchronized ReceiptCancellation.INVALID
            Claim.ALREADY_DONE->return@synchronized ReceiptCancellation.REPLAY_DONE
            Claim.ALREADY_OTHER->return@synchronized ReceiptCancellation.REPLAY_UNCERTAIN
            Claim.LIMIT->return@synchronized ReceiptCancellation.LIMIT
            Claim.UNCONFIRMED->return@synchronized ReceiptCancellation.UNCONFIRMED
            Claim.READY->Unit
        }
        val record=get(store,expected.id)?.takeIf{it.receipt.sameOccurrence(expected)}
        val outcome=when(record?.phase){
            null->ReceiptCancellation.UNAVAILABLE
            Phase.FINISHED->ReceiptCancellation.FINISHED
            Phase.CANCELLED->ReceiptCancellation.ALREADY_CANCELLED
            Phase.INTERRUPTED,Phase.SCHEDULING->ReceiptCancellation.INTERRUPTED
            Phase.RUNNING->when(TimerClock.remaining(expected.startedElapsed,expected.deadlineElapsed,
                    expected.bootCount,currentBoot,now())){
                null->ReceiptCancellation.INTERRUPTED
                0L->ReceiptCancellation.FINISHED
                else->if(save(store,record.copy(phase=Phase.CANCELLED))){
                    // The durable phase prevents a queued broadcast from alerting.
                    runCatching{disarm(record.receipt)}
                    ReceiptCancellation.CANCELLED
                }else ReceiptCancellation.UNCONFIRMED
            }
        }
        finishCancellation(store,id,outcome in setOf(ReceiptCancellation.CANCELLED,ReceiptCancellation.FINISHED,ReceiptCancellation.ALREADY_CANCELLED))
        outcome
    }
    private fun cancelReceipt(c:Context,receipt:SparkTimerReceipt,id:String):Result{
        return when(cancelReceiptForTurn(prefs(c),receipt,id,boot(c),SystemClock::elapsedRealtime){disarm(c,it)}){
            ReceiptCancellation.CANCELLED->Result(tr(c,"Таймер отменён.","Timer cancelled."),true)
            ReceiptCancellation.FINISHED->Result(tr(c,"Этот таймер уже завершился. Другие таймеры не изменены.","This timer has already finished. Other timers are unchanged."),true)
            ReceiptCancellation.ALREADY_CANCELLED->Result(tr(c,"Этот таймер уже отменён.","This timer was already cancelled."),true)
            ReceiptCancellation.INTERRUPTED->Result(tr(c,"Этот таймер больше не идёт: он был прерван.","This timer is no longer running: it was interrupted."),true)
            ReceiptCancellation.UNAVAILABLE->Result(tr(c,"Не удалось найти запись этого таймера. Другие таймеры не изменены.","Could not find this timer's record. Other timers are unchanged."),false)
            ReceiptCancellation.UNCONFIRMED->Result(tr(c,"Не удалось подтвердить отмену этого таймера.","Could not confirm cancellation of this timer."),false)
            ReceiptCancellation.REPLAY_DONE->Result(tr(c,"Этот запрос уже обработан. Другие таймеры не изменены.","This request was already handled. Other timers are unchanged."),true)
            ReceiptCancellation.REPLAY_UNCERTAIN->Result(tr(c,"Этот запрос уже был обработан или прерван. Проверь состояние таймера перед повтором.","This request was already handled or interrupted. Check the timer before retrying."),false)
            ReceiptCancellation.INVALID->Result(tr(c,"Не удалось связать отмену с запросом.","Could not bind cancellation to request."),false)
            ReceiptCancellation.LIMIT->Result(tr(c,"Лимит истории отмен исчерпан. Таймеры не изменены.","Cancellation history limit reached. Timers unchanged."),false)
        }
    }
    fun execute(context:Context,command:AgentTimerIntent.Command,requestId:String):Result=synchronized(lock){
        val c=context.applicationContext
        try{
            if(command is AgentTimerIntent.Command.Create)return@synchronized create(c,command,requestId)
            if(command is AgentTimerIntent.Command.CancelReceipt)return@synchronized cancelReceipt(c,command.receipt,requestId)
            if(command==AgentTimerIntent.Command.NeedsCancelTarget)return@synchronized Result(
                tr(c,"Какой таймер отключить? Укажи длительность, например: «Отмени таймер на 5 минут».",
                    "Which timer should I stop? Specify its duration, for example: Cancel the 5-minute timer."),true)
            val active=rows(c).filter{active(c,it)}.sortedBy{it.receipt.deadlineElapsed}
            when(command){
                AgentTimerIntent.Command.ListTimers->{
                    if(active.isEmpty())Result(tr(c,"Активных таймеров нет.","No active timers."),true)
                    else Result(tr(c,"Активные таймеры:","Active timers:")+"\n"+active.joinToString("\n"){
                        "• "+duration(it.receipt.durationMs)+tr(c," — осталось "," — remaining ")+duration(state(c,it).remainingMs)
                    },true)
                }
                AgentTimerIntent.Command.CancelAll->cancelOnce(c,requestId){
                    val count=active.count{cancel(c,it)}
                    Result(tr(c,"Отменено таймеров: $count.","Timers cancelled: $count.")+
                        if(count!=active.size)tr(c," Не все отменены."," Some could not be cancelled.") else "",count==active.size)
                }
                AgentTimerIntent.Command.CancelOnly,is AgentTimerIntent.Command.CancelDuration,is AgentTimerIntent.Command.CancelId->cancelOnce(c,requestId){
                    val matches=when(command){
                        is AgentTimerIntent.Command.CancelDuration->active.filter{it.receipt.durationMs==command.durationMs}
                        is AgentTimerIntent.Command.CancelId->active.filter{it.receipt.id==command.id}
                        else->active
                    }
                    when {
                        matches.size>1->Result(tr(c,"Запущено несколько подходящих таймеров. Укажи ID нужного (например: «Отмени таймер ID»), или попроси отменить все.","Several timers match. Specify the exact ID (for example: Cancel timer ID), or ask to cancel all.")+"\n"+
                            matches.joinToString("\n"){r->"• "+duration(r.receipt.durationMs)+tr(c," — осталось "," — remaining ")+duration(state(c,r).remainingMs)+" · ID: "+r.receipt.id},false)
                        matches.isEmpty()->Result(tr(c,"Подходящего активного таймера нет.","No matching active timer."),true)
                        cancel(c,matches.single())->Result(tr(c,"Таймер отменён.","Timer cancelled."),true)
                        else->Result(tr(c,"Не удалось подтвердить отмену таймера.","Could not confirm timer cancellation."),false)
                    }
                }
                AgentTimerIntent.Command.NeedsClarification->Result(tr(c,"Укажи длительность таймера (от 1 секунды до 24 часов) или какой таймер отменить.","Specify a duration (1 second to 24 hours) or which timer to cancel."),false)
                is AgentTimerIntent.Command.Create,is AgentTimerIntent.Command.CancelReceipt,AgentTimerIntent.Command.NeedsCancelTarget->error("handled")
            }
        }catch(_:Exception){Result(tr(c,"Не удалось подтвердить действие с таймером. Проверь активные таймеры.","Could not confirm timer action. Check active timers."),false)}
    }
    private fun alert(c:Context,r:SparkTimerReceipt){
        if(!notifications(c))return
        val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java).apply{
            action=Intent.ACTION_VIEW;data=Uri.parse("spark-timer://open/${r.id}");putExtra(MainActivity.EXTRA_MODE,"agent")
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(c,CHANNEL)
            .setSmallIcon(c.resources.getIdentifier("spark_mascot","drawable",c.packageName).takeIf{it!=0}?:android.R.drawable.ic_lock_idle_alarm).setContentTitle(tr(c,"Таймер завершён","Timer finished"))
            .setContentText(duration(r.durationMs)).setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true).setContentIntent(open).build()
        runCatching{notifyManager(c).notify("spark_timer_"+r.id,1,notification)}
    }
    /** Validate exact occurrence and monotonic deadline; commit before notifying.
     * Duplicate, early, cancelled or reboot-stale deliveries never alert. */
    fun receive(context:Context,id:String,deadline:Long,bootCount:Int)=synchronized(lock){
        val c=context.applicationContext
        val record=get(c,id)?:return@synchronized
        val r=record.receipt
        if(record.phase!=Phase.RUNNING||r.deadlineElapsed!=deadline||r.bootCount!=bootCount)return@synchronized
        val left=remaining(c,r)
        if(left==null){save(c,record.copy(phase=Phase.INTERRUPTED));return@synchronized}
        if(left>0){
            val mode=runCatching{arm(c,r)}.getOrNull()
            if(mode==null){runCatching{disarm(c,r)};save(c,record.copy(phase=Phase.INTERRUPTED))}
            else if(mode!=r.exact&&!save(c,record.copy(receipt=r.copy(exact=mode)))){
                runCatching{disarm(c,r)};save(c,record.copy(phase=Phase.INTERRUPTED))
            }
            return@synchronized
        }
        if(save(c,record.copy(phase=Phase.FINISHED)))alert(c,r)
    }
    /** Same-boot package replacement / exact permission change may remove alarms.
     * A reboot invalidates the monotonic origin: mark interrupted, never guess. */
    fun restore(context:Context)=synchronized(lock){
        val c=context.applicationContext
        for(record in rows(c)){
            if(record.phase==Phase.SCHEDULING){runCatching{disarm(c,record.receipt)};save(c,record.copy(phase=Phase.INTERRUPTED));continue}
            if(record.phase!=Phase.RUNNING)continue
            val r=record.receipt;val left=remaining(c,r)
            when {
                left==null->save(c,record.copy(phase=Phase.INTERRUPTED))
                left==0L->{if(save(c,record.copy(phase=Phase.FINISHED)))alert(c,r)}
                else->{
                    val mode=runCatching{arm(c,r)}.getOrNull()
                    if(mode==null){runCatching{disarm(c,r)};save(c,record.copy(phase=Phase.INTERRUPTED))}
                    else if(mode!=r.exact){if(!save(c,record.copy(receipt=r.copy(exact=mode)))){
                        runCatching{disarm(c,r)};save(c,record.copy(phase=Phase.INTERRUPTED))
                    }}
                }
            }
        }
    }
}
