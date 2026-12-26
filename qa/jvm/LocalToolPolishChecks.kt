package dev.lumen.chat

import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.util.Properties
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Disk-backed mock of the exact app-owned preference transaction. Never uses
 * Android scheduling, a user account, GPS, or paid model/network APIs. */
private class LocalDisk(private val file:File) {
    var rejectCommit=false
    private fun read()=Properties().apply{if(file.exists())file.inputStream().use{load(it)}}
    @Suppress("UNCHECKED_CAST")
    private fun <T> fake(type:Class<T>,call:(Any,String,Array<out Any?>)->Any?):T=
        Proxy.newProxyInstance(type.classLoader,arrayOf(type)){proxy,method,args->call(proxy,method.name,args.orEmpty())} as T
    val prefs:SharedPreferences=fake(SharedPreferences::class.java){_,method,args->when(method){
        "getAll"->read().entries.associate{it.key.toString() to it.value}
        "getString"->read().getProperty(args[0] as String)?:args[1]
        "contains"->read().containsKey(args[0])
        "edit"->{
            val changes=linkedMapOf<String,String?>()
            fake(SharedPreferences.Editor::class.java){editor,op,params->when(op){
                "putString"->{changes[params[0] as String]=params[1] as String?;editor}
                "remove"->{changes[params[0] as String]=null;editor}
                "commit"->if(rejectCommit)false else {
                    val next=read();for((k,v) in changes)if(v==null)next.remove(k)else next[k]=v
                    file.outputStream().use{next.store(it,null)};true
                }
                else->error("unexpected edit: $op")
            }}
        }
        else->error("unexpected preferences call: $method")
    }}
    fun put(k:String,v:String)=check(prefs.edit().putString(k,v).commit())
}
private fun id()=UUID.randomUUID().toString()
fun main(){
    val dir=Files.createTempDirectory("spark-local-polish").toFile()
    try{
        val file=File(dir,"alarm.properties")
        var clock=Instant.parse("2026-12-27T05:30:00Z")
        var zone=ZoneId.of("Asia/Yekaterinburg")
        var records=emptyList<SparkAlarmRecord>();var allowed=true
        val armed=linkedMapOf<String,Long>()
        val backend=object:ExactAlarmBackend{
            override fun allowed()=allowed
            override fun arm(record:SparkAlarmRecord){armed[record.id]=record.triggerAt}
            override fun cancel(record:SparkAlarmRecord){if(armed[record.id]==record.triggerAt)armed.remove(record.id)}
        }
        fun ledger()=AlarmLedger(records,{records=AlarmRecordCodec.decode(AlarmRecordCodec.encode(it))},backend,{clock},{zone})
        fun execute(turn:String,action:()->Boolean):AlarmTurnJournal.Claim {
            val claim=AlarmTurnJournal.claim(LocalDisk(file).prefs,turn)
            if(claim==AlarmTurnJournal.Claim.READY)AlarmTurnJournal.finish(LocalDisk(file).prefs,turn,action())
            return claim
        }
        check(AgentAlarmIntent.parseCommand("Set an alarm at 11 am every Sunday")==AgentAlarmIntent.Command.Create(AgentAlarmIntent.Request(11,0,listOf(1))))
        check(AgentAlarmIntent.parseCommand("Set an alarm for 12 am tomorrow")==AgentAlarmIntent.Command.Create(AgentAlarmIntent.Request(0,0,emptyList(),1)))
        check(AgentAlarmIntent.parseCommand("Alarm for 7:30 pm on Mondays and Wednesdays")==AgentAlarmIntent.Command.Create(AgentAlarmIntent.Request(19,30,listOf(2,4))))
        check(AgentAlarmIntent.parseCommand("Set an alarm at 7 on Monday")==AgentAlarmIntent.Command.NeedsClarification)
        check(AgentAlarmIntent.parseCommand("Set alarm in five minutes")==AgentAlarmIntent.Command.NeedsClarification)
        check(AgentAlarmIntent.parseCommand("Don't set an alarm at 7")==null)
        check(AgentAlarmIntent.parseCommand("Cancel the alarm at 7:30 pm")==AgentAlarmIntent.Command.CancelTime(19,30))
        check(AgentAlarmIntent.parseCommand("Cancel all my alarms")==AgentAlarmIntent.Command.CancelAll)
        val sunday=AgentAlarmIntent.Request(11,0,listOf(1))
        val first=id();val alias=id();val cancel=id();val newAlarm=id()
        check(execute(first){ledger().create(sunday,first).success}==AlarmTurnJournal.Claim.READY)
        check(records.single().triggerAt==Instant.parse("2026-12-27T06:00:00Z").toEpochMilli())
        check(AlarmTurnJournal.claim(LocalDisk(file).prefs,alias)==AlarmTurnJournal.Claim.READY)
        val duplicate=ledger().create(sunday,alias)
        val aliasReceipt=checkNotNull(SparkAlarmReceipt.fromRecord(checkNotNull(duplicate.registeredRecord),checkNotNull(duplicate.registrationZone)))
        AlarmTurnJournal.finish(LocalDisk(file).prefs,alias,duplicate.success,aliasReceipt)
        check(AlarmTurnJournal.receiptVerified(LocalDisk(file).prefs,alias,aliasReceipt)==true)
        check(AlarmTurnJournal.receiptVerified(LocalDisk(file).prefs,alias,aliasReceipt.copy(triggerAt=aliasReceipt.triggerAt+60_000L))==false)
        check(AlarmTurnJournal.receiptVerified(LocalDisk(file).prefs,id(),aliasReceipt)==null)
        check(records.single().id==first&&armed.keys==setOf(first)) // alias registered no extra alarm
        check(execute(cancel){ledger().disable(setOf(first))==1}==AlarmTurnJournal.Claim.READY)
        check(execute(newAlarm){ledger().create(sunday,newAlarm).success}==AlarmTurnJournal.Claim.READY)
        check(execute(cancel){error("old cancellation disabled replacement")}==AlarmTurnJournal.Claim.REPLAY_DONE)
        check(execute(alias){error("old alias recreated alarm")}==AlarmTurnJournal.Claim.REPLAY_DONE)
        check(armed.keys==setOf(newAlarm))
        check(ledger().cancelReceipt(aliasReceipt,true)==AlarmLedger.ReceiptCancellation.ALREADY_DISABLED)
        check(ledger().cancelReceipt(aliasReceipt.copy(triggerAt=aliasReceipt.triggerAt+1000L),false)==AlarmLedger.ReceiptCancellation.UNAVAILABLE)
        check(armed.keys==setOf(newAlarm))
        val alarmContext=ChatThread(id="00000000-0000-4000-8000-000000000002",projectId="00000000-0000-4000-8000-000000000001")
        val aliasUser=ChatMessage("user","по воскресеньям будильник на 11 утра",id=alias)
        val aliasAnswer=ChatMessage("assistant","Будильник назначен",alarmReceipt=aliasReceipt)
        val aliasTurns=listOf(aliasUser,aliasAnswer)
        val stop=ChatMessage("user","отключи")
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+stop)==AgentAlarmIntent.Command.CancelReceipt(aliasReceipt,alias))
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+ChatMessage("user","отмени будильник"))==AgentAlarmIntent.Command.CancelReceipt(aliasReceipt,alias))
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+ChatMessage("user","выключи звонок будильника"))==AgentAlarmIntent.Command.StopRinging)
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+ChatMessage("user","отмени будильник на 12:00"))==AgentAlarmIntent.Command.CancelTime(12,0))
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+ChatMessage("user","отмени все будильники"))==AgentAlarmIntent.Command.CancelAll)
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns.dropLast(1)+aliasAnswer.copy(alarmReceipt=null)+stop)==AgentAlarmIntent.Command.NeedsCancelTarget)
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns.dropLast(1)+aliasAnswer.copy(alarmReceipt=aliasReceipt.copy(hour=12))+stop)==AgentAlarmIntent.Command.NeedsCancelTarget)
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+ChatMessage("user","не отключай"))==null)
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+ChatMessage("user","«отключи»"))==null)
        check(AgentAlarmIntent.resolve(alarmContext,aliasTurns+listOf(ChatMessage("user","погода"),ChatMessage("assistant","Пасмурно"),stop))==null)
        check(AgentAlarmIntent.resolve(alarmContext.copy(temporary=true),aliasTurns+stop)==null)
        check(AgentAlarmIntent.resolve(ChatThread(),aliasTurns+stop)==null)
        // Retry/restart after an uncertain claim must not perform a second side effect.
        val interrupted=id();check(AlarmTurnJournal.claim(LocalDisk(file).prefs,interrupted)==AlarmTurnJournal.Claim.READY)
        check(execute(interrupted){error("replayed claimed turn")}==AlarmTurnJournal.Claim.REPLAY_UNCERTAIN)
        val ambiguous=id();check(execute(ambiguous){false}==AlarmTurnJournal.Claim.READY)
        check(execute(ambiguous){error("ambiguous old request became fresh")}==AlarmTurnJournal.Claim.REPLAY_UNCERTAIN)
        val denied=id();allowed=false;check(execute(denied){!ledger().create(sunday,denied).success;false}==AlarmTurnJournal.Claim.READY)
        allowed=true;check(execute(denied){error("permission-denied request was replayed")}==AlarmTurnJournal.Claim.REPLAY_UNCERTAIN)
        val disk=LocalDisk(file).apply{rejectCommit=true};check(AlarmTurnJournal.claim(disk.prefs,id())==AlarmTurnJournal.Claim.UNCONFIRMED)
        check(AlarmTurnJournal.claim(LocalDisk(file).prefs,"bad") == AlarmTurnJournal.Claim.INVALID)
        val legacy=id();check(AlarmTurnJournal.reserveLegacy(LocalDisk(file).prefs,listOf(legacy)))
        check(AlarmTurnJournal.claim(LocalDisk(file).prefs,legacy)==AlarmTurnJournal.Claim.REPLAY_DONE)
        check(AlarmTurnJournal.receiptVerified(LocalDisk(file).prefs,legacy,aliasReceipt)==null)
        val stopIds=ArrayDeque(listOf("first","second"));val alarmStop=AlarmPlaybackStopFence{stopIds.removeFirst()}
        val oldButton=alarmStop.uri();check(alarmStop.matches(oldButton));alarmStop.retire()
        check(!alarmStop.matches(oldButton)&&alarmStop.matches(alarmStop.uri())&&!alarmStop.matches(null))
        check(!ledger().create(sunday.copy(hour=12),newAlarm).success) // pre-journal record ID mismatch
        clock=Instant.parse("2026-12-27T05:35:00Z");zone=ZoneId.of("Europe/Moscow")
        ledger().reschedule();check(armed[newAlarm]==Instant.parse("2026-12-27T08:00:00Z").toEpochMilli())
        check(LocalDisk(file).prefs.all.keys.all{it.startsWith("alarm_turn:")})
        // Every adapter reconstructs disk state. Exactly one claim wins when
        // simultaneous retry/restart paths submit the same stable turn ID.
        val concurrent=id();val pool=Executors.newFixedThreadPool(8);val start=CountDownLatch(1)
        val futures=(1..16).map{pool.submit<AlarmTurnJournal.Claim>{start.await();AlarmTurnJournal.claim(LocalDisk(file).prefs,concurrent)}}
        start.countDown();val outcomes=futures.map{it.get(5,TimeUnit.SECONDS)};pool.shutdownNow()
        check(outcomes.count{it==AlarmTurnJournal.Claim.READY}==1&&outcomes.count{it==AlarmTurnJournal.Claim.REPLAY_UNCERTAIN}==15)
        println("PASS alarm durable exact local-time registration, alias/ambiguous/denied/uncertain retries, concurrent claims, reboot/same-time replacement fence")

        val weatherFile=File(dir,"weather.properties");val w=LocalDisk(weatherFile);val old=id();val replacement=id()
        check(AgentWeatherStore.claimScheduleTurn(w.prefs,old)==AgentWeatherStore.ScheduleClaim.READY)
        w.put("token",replacement)
        check(AgentWeatherStore.claimScheduleTurn(LocalDisk(weatherFile).prefs,old)==AgentWeatherStore.ScheduleClaim.REPLAY)
        check(AgentWeatherStore.claimScheduleTurn(LocalDisk(weatherFile).prefs,replacement)==AgentWeatherStore.ScheduleClaim.REPLAY)
        check(LocalDisk(weatherFile).prefs.getString("token",null)==replacement)
        val legacySchedule=id();w.put("token",legacySchedule)
        check(AgentWeatherStore.cancelForTurn(w.prefs,id()){true}==AgentWeatherStore.Cancellation.CANCELLED)
        check(AgentWeatherStore.claimScheduleTurn(LocalDisk(weatherFile).prefs,legacySchedule)==AgentWeatherStore.ScheduleClaim.REPLAY)
        w.rejectCommit=true;check(AgentWeatherStore.claimScheduleTurn(w.prefs,id())==AgentWeatherStore.ScheduleClaim.UNCONFIRMED)
        val city=WeatherCity(72,"Бузулук","Оренбургская область","Россия",52.78,52.26,displayDistrict="Бузулукский район")
        check(WeatherCity.parse(city.json())==city)
        val observation=WeatherForecast(city,100L,"2026-12-23T23:15",-9.0,-13.0,71,81.0,14.0,-15.0,-6.0,25.0,"Asia/Yekaterinburg")
        check(WeatherForecast.stored(observation.json())==observation)
        val newer=observation.copy(received=50L,localTime="2026-12-24T00:15")
        check(WeatherForecast.latestSameCity(city.id,listOf(observation.copy(received=5000L),newer))==newer)
        check(WeatherForecast.latestSameCity(city.id,listOf(newer.copy(city=city.copy(id=73)),observation))==observation)
        check(WeatherForecast.forecastIsToday(observation.localTime,observation.timeZone,Instant.parse("2026-12-23T18:17:00Z")))
        check(!WeatherForecast.forecastIsToday(observation.localTime,observation.timeZone,Instant.parse("2026-12-23T20:01:00Z")))
        check(!WeatherForecast.forecastIsToday(observation.localTime,null,Instant.parse("2026-12-23T18:17:00Z")))
        check(!WeatherForecast.forecastIsToday("invalid",observation.timeZone,Instant.EPOCH))
        check(runCatching{WeatherForecast.stored(observation.json().put("temperature","-9"))}.isFailure)
        check(runCatching{WeatherForecast.stored(observation.json().put("humidity",101.0))}.isFailure)
        check(WeatherForecast.stored(observation.json().put("rain",101.0)).rain==null)
        val lease=WeatherFetchLease();val firstRead=Any();val nextRead=Any()
        check(lease.begin(old,firstRead)&&lease.fetching(old)&&!lease.begin(old,Any()))
        check(lease.begin(replacement,nextRead)&&!lease.fetching(old))
        lease.end(old,firstRead);lease.end(replacement,firstRead);check(lease.fetching(replacement))
        lease.end(replacement,nextRead);check(!lease.fetching(replacement))
        val date=java.time.LocalDate.parse("2026-12-27")
        check(AgentWeatherStore.canClaimDate(old,date,null))
        check(!AgentWeatherStore.canClaimDate(old,date,"$old:$date"))
        check(!AgentWeatherStore.canClaimDate(old,date.minusDays(1),"$old:$date"))
        check(AgentWeatherStore.canClaimDate(old,date.plusDays(1),"$old:$date"))
        check(AgentWeatherStore.canClaimDate(replacement,date,"$old:$date"))
        println("PASS weather stable district, exact stored forecast/date, invalid readings, missing timezone, consumed schedule alias and replacement isolation")

        val agent=ChatThread(id="00000000-0000-4000-8000-000000000002",projectId="00000000-0000-4000-8000-000000000001")
        val oldUser=ChatMessage("user","таймер 5 минут")
        val receipt=SparkTimerReceipt(oldUser.id,300000,1000,301000,5,true,true)
        val rearmed=receipt.copy(exact=false,notificationEnabled=false)
        check(receipt.sameOccurrence(rearmed))
        check(!receipt.sameOccurrence(receipt.copy(startedElapsed=1001,deadlineElapsed=301001)))
        val timerFile=File(dir,"timer.properties");val timerPrefs=LocalDisk(timerFile)
        timerPrefs.put("timer_"+receipt.id,JSONObject().put("receipt",rearmed.toJson()).put("phase","RUNNING").toString())
        var disarmed:SparkTimerReceipt?=null
        check(SparkTimers.cancelReceiptForTurn(timerPrefs.prefs,receipt,id(),5,{2000L}){disarmed=it}==SparkTimers.ReceiptCancellation.CANCELLED)
        check(disarmed==rearmed)
        val assistant=ChatMessage("assistant","Таймер запущен.",timerReceipt=receipt)
        val turns=listOf(oldUser,assistant)
        for(command in listOf("отмени таймер","выключи таймер","отключи таймер","cancel the timer")){
            check(AgentTimerIntent.resolve(agent,turns+ChatMessage("user",command))==AgentTimerIntent.Command.CancelReceipt(receipt)){command}
        }
        check(AgentTimerIntent.resolve(agent,listOf(ChatMessage("user","отмени таймер")))==AgentTimerIntent.Command.CancelOnly)
        check(AgentTimerIntent.resolve(agent,turns+ChatMessage("user","отмени все таймеры"))==AgentTimerIntent.Command.CancelAll)
        check(AgentTimerIntent.resolve(agent,turns+ChatMessage("user","отмени таймер на 4 минуты"))==AgentTimerIntent.Command.CancelDuration(240000L))
        check(AgentTimerIntent.resolve(agent,turns+ChatMessage("user","не отменяй таймер"))==null)
        check(AgentAlarmIntent.resolve(agent,turns+ChatMessage("user","отключи"))==null)
        println("PASS explicit contextual cancellation selects exact receipt; independent duration/all/negated commands retain explicit semantics")
    }finally{dir.deleteRecursively()}
}
