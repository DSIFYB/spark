package dev.lumen.chat

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.time.Instant
import java.time.ZoneId

/** Durable user-turn fence for alarm changes, including command aliases and
 * ambiguous/failed attempts. Only a UUID and outcome are retained; no chat
 * content, schedule metadata or API secrets. Use the same device-protected
 * preferences as the alarm records so the fence survives system restarts.
 * Old alarm records remain unchanged and no old record is reinterpreted. */
internal object AlarmTurnJournal {
    private const val PREFIX="alarm_turn:"
    private const val MAX_RECORDS=8192
    enum class Claim { READY,REPLAY_DONE,REPLAY_UNCERTAIN,INVALID,LIMIT,UNCONFIRMED }
    private val savedReceipt=Regex("done:[a-f0-9]{64}")
    private fun marker(receipt:SparkAlarmReceipt):String="done:"+java.security.MessageDigest.getInstance("SHA-256")
        .digest(receipt.toJson().toString().toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(java.util.Locale.ROOT,it.toInt() and 255)}
    /** Null denotes legacy records with no journal. False never grants authority. */
    @Synchronized fun receiptVerified(store:SharedPreferences,registrationTurnId:String,receipt:SparkAlarmReceipt):Boolean?{
        if(!AlarmRecordCodec.validId(registrationTurnId))return false
        return runCatching { store.getString(PREFIX+registrationTurnId,null)?.takeUnless{it=="legacy"}?.let{it==marker(receipt)} }.getOrElse{false}
    }
    @Synchronized fun claim(store:SharedPreferences,id:String):Claim {
        if(!AlarmRecordCodec.validId(id))return Claim.INVALID
        val key=PREFIX+id
        return runCatching{
            if(store.contains(key))return@runCatching if(store.getString(key,null)?.let{it=="done"||it=="legacy"||savedReceipt.matches(it)}==true)Claim.REPLAY_DONE else Claim.REPLAY_UNCERTAIN
            if(store.all.keys.count{it.startsWith(PREFIX)}>=MAX_RECORDS)return@runCatching Claim.LIMIT
            if(store.edit().putString(key,"claimed").commit())Claim.READY else Claim.UNCONFIRMED
        }.getOrDefault(Claim.UNCONFIRMED)
    }
    /** A pre-journal record may later be evicted from the bounded history.
     * Retain its consumed ID before a fresh registration can evict it. Legacy
     * typed receipts still use the record-derived exact occurrence check. */
    @Synchronized fun reserveLegacy(store:SharedPreferences,ids:List<String>):Boolean=runCatching{
        val missing=ids.distinct().filter{AlarmRecordCodec.validId(it)&&!store.contains(PREFIX+it)}
        val room=(MAX_RECORDS-store.all.keys.count{it.startsWith(PREFIX)}).coerceAtLeast(0)
        // If capacity is exhausted, a further chat mutation already fails closed.
        val selected=missing.take(room)
        if(selected.isEmpty())return@runCatching true
        val edit=store.edit();selected.forEach{edit.putString(PREFIX+it,"legacy")};edit.commit()
    }.getOrDefault(false)
    @Synchronized fun finish(store:SharedPreferences,id:String,success:Boolean,receipt:SparkAlarmReceipt?=null){
        if(!AlarmRecordCodec.validId(id))return
        val key=PREFIX+id
        runCatching{
            // Never fabricate a completion marker for an unclaimed operation.
            if(store.getString(key,null)=="claimed")store.edit().putString(key,if(success)receipt?.let(::marker)?:"done" else "failed").commit()
        }
    }
}

/** No API/model execution. Only explicit Agent commands and app-owned alarms. */
internal object SparkAlarms {
    const val CHANNEL="spark_owned_alarm"
    const val TRIGGER="dev.lumen.chat.ALARM_TRIGGER"
    const val EXPIRE="dev.lumen.chat.ALARM_EXPIRE_UNDELIVERED"
    const val PLAY="dev.lumen.chat.ALARM_PLAY"
    const val STOP="dev.lumen.chat.ALARM_STOP"
    const val ID="alarm_id"
    const val AT="alarm_at"
    enum class Access { READY, EXACT_PERMISSION, NOTIFICATION_PERMISSION, NOTIFICATIONS_BLOCKED }
    data class Result(val text:String,val success:Boolean,val alarmReceipt:SparkAlarmReceipt?=null)
    private val lock=Any()
    private var restoredOnEntry=false

    private fun manager(context:Context)=context.getSystemService(AlarmManager::class.java)
    private fun exactAllowed(context:Context):Boolean =
        Build.VERSION.SDK_INT<31||runCatching{manager(context).canScheduleExactAlarms()}.getOrDefault(false)
    fun access(context:Context):Access{
        if(!exactAllowed(context))return Access.EXACT_PERMISSION
        if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            return Access.NOTIFICATION_PERMISSION
        val nm=context.getSystemService(NotificationManager::class.java)
        if(!nm.areNotificationsEnabled()||nm.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE)
            return Access.NOTIFICATIONS_BLOCKED
        return Access.READY
    }
    fun permissionIntent(context:Context)=Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+context.packageName))
    fun managementIntent(context:Context)=Intent(context,SparkAlarmActivity::class.java)
    fun notificationsIntent(context:Context):Intent {
        val nm=context.getSystemService(NotificationManager::class.java)
        return if(nm.areNotificationsEnabled()&&nm.getNotificationChannel(CHANNEL)!=null)
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID,CHANNEL)
        else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName)
    }
    fun hasRecords(context:Context):Boolean=runCatching{records(context).isNotEmpty()}.getOrDefault(true)

    /** Device-protected time/day metadata only so a reboot before first unlock
     * can re-arm the app's own alarm. The chat store is never opened here. */
    private fun prefs(context:Context)=context.createDeviceProtectedStorageContext()
        .getSharedPreferences("spark_owned_alarms_v1",Context.MODE_PRIVATE)
    private fun ledger(context:Context):AlarmLedger{
        val preferences=prefs(context)
        return AlarmLedger(AlarmRecordCodec.decode(preferences.getString("records","[]")?:error("alarm store")),
            {rows->check(preferences.edit().putString("records",AlarmRecordCodec.encode(rows)).commit())},
            object:ExactAlarmBackend{
                override fun allowed()=exactAllowed(context)
                override fun arm(record:SparkAlarmRecord){
                    val pi=checkNotNull(triggerIntent(context,record,PendingIntent.FLAG_UPDATE_CURRENT))
                    val show=PendingIntent.getActivity(context,9821,managementIntent(context),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    manager(context).setAlarmClock(AlarmManager.AlarmClockInfo(record.triggerAt,show),pi)
                }
                override fun cancel(record:SparkAlarmRecord){
                    for(expiry in listOf(false,true)){
                        triggerIntent(context,record,PendingIntent.FLAG_NO_CREATE,expiry)?.let{pi->
                            manager(context).cancel(pi);pi.cancel()
                        }
                    }
                }
                override fun deferExpired(record:SparkAlarmRecord,after:Long):Boolean{
                    val pi=checkNotNull(triggerIntent(context,record,PendingIntent.FLAG_UPDATE_CURRENT,expiry=true))
                    return runCatching{
                        // This maintenance is silent and owns a different
                        // PendingIntent. It cannot recreate the old sound.
                        manager(context).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,after,pi);true
                    }.getOrElse{pi.cancel();false}
                }
            },Instant::now,ZoneId::systemDefault)
    }
    private fun triggerIntent(context:Context,record:SparkAlarmRecord,flags:Int,expiry:Boolean=false):PendingIntent?{
        val intent=Intent(context,SparkAlarmReceiver::class.java).apply{
            action=if(expiry)EXPIRE else TRIGGER
            data=Uri.parse("spark-alarm://${if(expiry)"expiry" else "occurrence"}/${record.id}/${record.triggerAt}")
            putExtra(ID,record.id);putExtra(AT,record.triggerAt)
        }
        return PendingIntent.getBroadcast(context,0,intent,PendingIntent.FLAG_IMMUTABLE or flags)
    }
    fun records(context:Context):List<SparkAlarmRecord> = synchronized(lock){ledger(context).records}
    fun claim(context:Context,id:String,at:Long):AlarmRingClaim?=synchronized(lock){
        if(!AlarmRecordCodec.validId(id)||at<=0)return@synchronized null
        ledger(context).claim(id,at,access(context)==Access.READY)
    }
    fun expireUndelivered(context:Context,id:String,at:Long)=synchronized(lock){
        if(AlarmRecordCodec.validId(id)&&at>0)ledger(context).expireUndelivered(id,at)
    }
    fun ringValid(context:Context,claim:AlarmRingClaim):Boolean=synchronized(lock){ledger(context).ringClaimValid(claim)}
    fun clearRings(context:Context,claims:Set<AlarmRingClaim>?=null):Int=synchronized(lock){ledger(context).clearRings(claims)}
    fun restore(context:Context,clearRings:Boolean=false,preserveQueuedDelivery:Boolean=false)=synchronized(lock){
        ledger(context).reschedule(clearRings,preserveQueuedDelivery)
    }
    /** Once on a real process's user entry (e.g. reopening after force-stop). */
    fun restoreOnAppEntry(context:Context)=synchronized(lock){
        if(!restoredOnEntry){
            ledger(context).reschedule(preserveQueuedDelivery=true)
            restoredOnEntry=true
        }
    }

    fun stopPlayback(context:Context):Result{
        return try{
            val n=clearRings(context)
            context.stopService(Intent(context,SparkAlarmPlaybackService::class.java))
            Result(if(n>0)SparkLocale.t(context,"Звонок будильника Spark остановлен.","Spark alarm ringing stopped.") else SparkLocale.t(context,"Сейчас будильник Spark не звонит.","No Spark alarm is ringing right now."),true)
        }catch(_:Exception){
            // Still stop the audible foreground service if storage is unavailable.
            runCatching{context.stopService(Intent(context,SparkAlarmPlaybackService::class.java))}
            Result(SparkLocale.t(context,"Остановил службу звонка, но не удалось обновить запись будильника.","Stopped the ringing service, but could not update the alarm record."),false)
        }
    }
    fun disable(context:Context,id:String):Boolean=synchronized(lock){ledger(context).disable(setOf(id))>0}

    fun execute(context:Context,command:AgentAlarmIntent.Command,requestId:String):Result = synchronized(lock){
        val changing=command!=AgentAlarmIntent.Command.ListAlarms&&command!=AgentAlarmIntent.Command.NeedsClarification&&command!=AgentAlarmIntent.Command.NeedsCancelTarget
        // Fence the entire operation, not just registration. In particular a
        // replayed Stop/CancelAll must never stop an alarm set by a later turn.
        val journal=if(changing)runCatching{prefs(context)}.getOrNull() else null
        if(changing){
            val claim=journal?.let{AlarmTurnJournal.claim(it,requestId)}?:AlarmTurnJournal.Claim.UNCONFIRMED
            when(claim){
                AlarmTurnJournal.Claim.READY->Unit
                AlarmTurnJournal.Claim.REPLAY_DONE->return@synchronized Result("Этот запрос будильника уже обработан. Расписание и звонки не изменены.",true)
                AlarmTurnJournal.Claim.REPLAY_UNCERTAIN->return@synchronized Result("Этот запрос будильника уже был обработан или прерван. Проверь список перед новым запросом. Расписание не изменено.",false)
                AlarmTurnJournal.Claim.LIMIT->return@synchronized Result("История команд будильника заполнена. Расписание не изменено.",false)
                AlarmTurnJournal.Claim.INVALID,AlarmTurnJournal.Claim.UNCONFIRMED->return@synchronized Result("Не удалось подтвердить команду будильника. Расписание не изменено.",false)
            }
        }
        val result=try{
            if(command==AgentAlarmIntent.Command.StopRinging)stopPlayback(context)
            else {
                val shelf=ledger(context)
                shelf.expireRingClaims()
                val candidates=shelf.records.filter{it.enabled||it.lastRingAt!=null}
                when(command){
                    is AgentAlarmIntent.Command.Create->{
                        when(access(context)){
                            Access.EXACT_PERMISSION->Result("Будильник не установлен: Android требует разрешение на точные будильники.",false)
                            Access.NOTIFICATION_PERMISSION,Access.NOTIFICATIONS_BLOCKED->Result("Будильник не установлен: разреши уведомления Spark, чтобы видеть звонок и кнопку остановки.",false)
                            Access.READY->if(journal==null||!AlarmTurnJournal.reserveLegacy(journal,shelf.records.map{it.id}))
                                Result("Не удалось подтвердить историю будильников; новая запись не установлена.",false)
                            else shelf.create(command.request,requestId).let{registered->
                                val allowed=access(context)==Access.READY
                                val receipt=if(registered.success&&allowed)
                                    registered.registeredRecord?.let{record->registered.registrationZone?.let{zone->SparkAlarmReceipt.fromRecord(record,zone)}} else null
                                if(registered.success&&receipt==null)Result("Android принял запись будильника, но разрешения изменились. Срабатывание сейчас не подтверждено; проверь список будильников Spark.",false)
                                else Result(registered.text,registered.success,receipt)
                            }
                        }
                    }
                    AgentAlarmIntent.Command.ListAlarms->Result(describe(context,shelf.records),true)
                    AgentAlarmIntent.Command.CancelAll->{
                        val count=shelf.disable(candidates.map{it.id}.toSet())
                        Result(if(count>0)"Будильники Spark отключены: $count." else "Нет активных будильников Spark.",true)
                    }
                    AgentAlarmIntent.Command.CancelOnly->{
                        if(candidates.size>1)Result("У тебя несколько будильников Spark. Укажи время, например: «Отмени будильник на 07:30».",false)
                        else if(candidates.isEmpty())Result("Нет активных будильников Spark.",false)
                        else if(shelf.disable(setOf(candidates.single().id))==1)Result("Будильник Spark отключён: "+candidates.single().summary()+".",true)
                        else Result("Не удалось подтвердить отмену этого будильника.",false)
                    }
                    is AgentAlarmIntent.Command.CancelTime->{
                        val matches=candidates.filter{it.request.hour==command.hour&&it.request.minute==command.minute}
                        if(matches.size==1){
                            if(shelf.disable(setOf(matches.single().id))==1)Result("Будильник Spark отключён: "+matches.single().summary()+".",true)
                            else Result("Не удалось подтвердить отмену этого будильника.",false)
                        }else Result(if(matches.isEmpty())"Будильник на это время не найден." else "На это время несколько будильников с разным повтором. Открой список в Agent и выбери нужный.",false)
                    }
                    is AgentAlarmIntent.Command.CancelReceipt->{
                        val r=command.receipt
                        val verified=journal?.let{AlarmTurnJournal.receiptVerified(it,command.registrationTurnId,r)}
                        // Aliases require a persisted exact receipt. A legacy ID can
                        // still be linked to its own record, never another alarm.
                        val eligible=verified==true||(verified==null&&command.registrationTurnId==r.id)
                        if(!eligible)Result("Не удалось подтвердить, о каком будильнике речь. Укажи точное время; другие будильники не изменены.",false)
                        else when(shelf.cancelReceipt(r,verified==true)){
                            AlarmLedger.ReceiptCancellation.CANCELLED->Result("Этот будильник Spark отключён. Другие будильники не изменены.",true)
                            AlarmLedger.ReceiptCancellation.ALREADY_DISABLED->Result("Этот будильник уже отключён. Другие будильники не изменены.",true)
                            AlarmLedger.ReceiptCancellation.ELAPSED->Result("Время этого будильника уже наступило. Другие будильники не изменены.",true)
                            AlarmLedger.ReceiptCancellation.UNAVAILABLE->Result("Не удалось найти точную запись этого будильника. Другие будильники не изменены.",false)
                            AlarmLedger.ReceiptCancellation.UNCONFIRMED->Result("Не удалось подтвердить отмену этого будильника. Проверь список.",false)
                        }
                    }
                    AgentAlarmIntent.Command.NeedsCancelTarget->Result("Какой будильник отключить? Укажи точное время, например: «Отмени будильник на 07:30».",false)
                    AgentAlarmIntent.Command.NeedsClarification->Result("Будильник не изменён. Укажи точное время (например: «Поставь будильник на 07:30 завтра» или «Отмени будильник на 07:30»).",false)
                    AgentAlarmIntent.Command.StopRinging->error("handled")
                }
            }
        }catch(_:Exception){Result("Не удалось выполнить действие с будильником Spark. Проверь список: изменение не подтверждено.",false)}
        journal?.let{AlarmTurnJournal.finish(it,requestId,result.success,result.alarmReceipt)}
        result
    }
    fun status(context:Context,record:SparkAlarmRecord):String {
        fun tr(ru:String,en:String)=SparkLocale.t(context,ru,en)
        val now=Instant.now()
        val zone=ZoneId.systemDefault()
        val reached=record.lastRingAt?.let{now.toEpochMilli()-it in 0..AlarmLedger.MAX_LATE_MS}==true
        val scheduled=AlarmTiming.confirmsFuture(record,now,zone)&&access(context)==Access.READY
        if(reached&&record.phase!=AlarmPhase.DISABLED){
            // Durable ring claim means the alarm time was reached. It doesn't
            // prove that audio playback succeeded, so never claim sound from it.
            return tr("Время наступило","Alarm time reached")+if(scheduled)tr(" · следующий "," · next ")+AlarmTiming.display(record.triggerAt,zone)else ""
        }
        return when(record.phase){
            AlarmPhase.ARMED->if(scheduled)tr("Назначен · ","Scheduled · ")+AlarmTiming.display(record.triggerAt,zone) else tr("Точное срабатывание не подтверждено","Exact ringing is not confirmed")
            AlarmPhase.ARMING->tr("Установка не завершена","Registration incomplete")
            AlarmPhase.WAITING_PERMISSION->tr("Ожидает доступа к точным будильникам","Waiting for exact alarm permission")
            AlarmPhase.DISABLED->tr("Отключён","Disabled")
            AlarmPhase.FIRED->tr("Время наступило","Alarm time reached")
            AlarmPhase.MISSED->tr("Время пропущено","Alarm time missed")
            AlarmPhase.FAILED->tr("Не удалось назначить","Could not schedule")
        }
    }
    private fun describe(context:Context,rows:List<SparkAlarmRecord>):String{
        val english=SparkLocale.isEnglish(context)
        val visible=rows.filter{it.enabled||it.lastRingAt!=null||it.phase==AlarmPhase.FAILED}.sortedBy{it.triggerAt}
        if(visible.isEmpty())return SparkLocale.t(context,"Нет активных будильников Spark.","No active Spark alarms.")
        return SparkLocale.t(context,"Твои будильники Spark:","Your Spark alarms:")+"\n"+visible.joinToString("\n"){r->"• "+r.summary(english)+" — "+status(context,r)}
    }
    fun ensureChannel(context:Context){
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL,"Будильник Spark",NotificationManager.IMPORTANCE_HIGH).apply{
                description="Звонок и кнопка остановки"
                setSound(null,null)
                enableVibration(false) // foreground service owns alarm-stream audio and vibration
                lockscreenVisibility=android.app.Notification.VISIBILITY_PRIVATE
            })
    }
}

/** Explicit immutable PendingIntent, private receiver, exact durable occurrence. */
class SparkAlarmReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val expiry=intent.action==SparkAlarms.EXPIRE
        if(!expiry&&intent.action!=SparkAlarms.TRIGGER)return
        val id=intent.getStringExtra(SparkAlarms.ID)?:return
        val at=intent.getLongExtra(SparkAlarms.AT,-1L)
        if(!AlarmRecordCodec.validId(id)||at<=0||
            intent.dataString!="spark-alarm://${if(expiry)"expiry" else "occurrence"}/$id/$at")return
        val pending=goAsync()
        Thread({
            try{
                if(expiry){SparkAlarms.expireUndelivered(context,id,at);return@Thread}
                val claim=SparkAlarms.claim(context,id,at)?:return@Thread
                try{context.startForegroundService(Intent(context,SparkAlarmPlaybackService::class.java).apply{
                    action=SparkAlarms.PLAY;putExtra(SparkAlarms.ID,claim.id);putExtra(SparkAlarms.AT,claim.at)
                })}catch(_:Exception){runCatching{SparkAlarms.clearRings(context,setOf(claim))}}
            }catch(_:Exception){/* Nothing audible is claimed or invented on unreadable storage. */}
            finally{pending.finish()}
        },"spark-alarm-dispatch").start()
    }
}

/** Android cancels exact alarms on reboot/revocation. Re-arm only previously
 * authorized, still-future local occurrences, never ring from a boot broadcast. */
class SparkAlarmRestoreReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action !in setOf(Intent.ACTION_LOCKED_BOOT_COMPLETED,Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))return
        val pending=goAsync()
        Thread({
            try{
                runCatching{SparkAlarms.restore(context,
                    clearRings=intent.action==Intent.ACTION_LOCKED_BOOT_COMPLETED,
                    // Locked boot already performed strict future-only
                    // reconciliation. Unlock can race a newly due occurrence.
                    preserveQueuedDelivery=intent.action==Intent.ACTION_BOOT_COMPLETED)}
                // Weather metadata is credential-protected: never open it before
                // unlock. Recalculate the authorized future local-time job when
                // wall time/zone or app installation changes. No provider call.
                if(intent.action in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,
                        Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED)&&
                    runCatching{context.getSystemService(android.os.UserManager::class.java).isUserUnlocked}.getOrDefault(false))
                    runCatching{AgentWeatherStore.refreshForClock(context)}
            }finally{pending.finish()}
        },"spark-alarm-restore").start()
    }
}
