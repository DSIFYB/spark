package dev.lumen.chat
import java.util.Calendar
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.json.JSONArray
fun main(){
    fun checkAlarm(text:String, hour:Int, minute:Int, days:List<Int>){
        val alarm=checkNotNull(AgentAlarmIntent.parse(text)){text}
        check(alarm.hour==hour&&alarm.minute==minute&&alarm.days==days){"$text => $alarm"}
    }
    checkAlarm("по воскресеньям будильник на 11 утра",11,0,listOf(Calendar.SUNDAY))
    checkAlarm("Поставь мне будильник на 7:30 по будням",7,30,listOf(2,3,4,5,6))
    checkAlarm("Пожалуйста, создай будильник по понедельникам и средам в 22:15",22,15,listOf(2,4))
    checkAlarm("будильник каждый день на 8 утра",8,0,listOf(2,3,4,5,6,7,1))
    checkAlarm("Установи будильник на 7 вечера каждое воскресенье",19,0,listOf(1))
    checkAlarm("Будильник на 6:00",6,0,emptyList())
    check(AgentAlarmIntent.parse("Поставь будильник на 7:00 завтра")?.dateOffset==1)
    listOf("не ставь будильник на 7:00","Как поставить будильник на 7:00?","Напиши 'будильник на 7:00'","Поставь будильник на 7:99","Поставь будильник на 24:00","Будильник на 7 и на 8","Поставь будильник на 7:00 и позвони маме","Переведи: будильник на 7:00","Поставь будильник на 7:00; поставь будильник на 9:00","Будильник на 7:00 по воскресеньям по будням","Поставь будильник на 12 утра","Будильник завтра по будням на 7 утра").forEach{check(AgentAlarmIntent.parse(it)==null){"Unexpected $it"}}
    check(AgentAlarmIntent.parseCommand("Покажи будильники")==AgentAlarmIntent.Command.ListAlarms)
    check(AgentAlarmIntent.parseCommand("Отмени все будильники")==AgentAlarmIntent.Command.CancelAll)
    check(AgentAlarmIntent.parseCommand("Отмени будильник на 07:30")==AgentAlarmIntent.Command.CancelTime(7,30))
    check(AgentAlarmIntent.parseCommand("Останови будильник")==AgentAlarmIntent.Command.StopRinging)
    check(AgentAlarmIntent.parseCommand("Поставь будильник через пять минут")==AgentAlarmIntent.Command.NeedsClarification)
    check(AgentAlarmIntent.parseCommand("не ставь будильник на 7:00")==null)
    println("PASS: explicit alarm grammar, time/day values, invalid/quoted/mixed rejection")

    val sunday=AgentAlarmIntent.Request(11,0,listOf(Calendar.SUNDAY))
    val y=ZoneId.of("Asia/Yekaterinburg")
    val now=Instant.parse("2026-12-27T05:30:00Z")
    val due=Instant.parse("2026-12-27T06:00:00Z")
    check(AlarmTiming.next(sunday,now,y)==due)
    check(AlarmTiming.next(sunday,due,y)==Instant.parse("2027-01-03T06:00:00Z"))
    val ny=ZoneId.of("America/New_York")
    val gap=AgentAlarmIntent.Request(2,30,emptyList())
    check(AlarmTiming.next(gap,Instant.parse("2027-03-14T05:00:00Z"),ny,LocalDate.parse("2027-03-14"))==Instant.parse("2027-03-14T07:30:00Z"))
    val overlap=AgentAlarmIntent.Request(1,30,emptyList())
    check(AlarmTiming.next(overlap,Instant.parse("2027-11-07T04:00:00Z"),ny,LocalDate.parse("2027-11-07"))==Instant.parse("2027-11-07T05:30:00Z"))
    check(AlarmTiming.next(overlap,Instant.parse("2027-11-07T05:30:00Z"),ny,LocalDate.parse("2027-11-07"))==null)
    println("PASS: strictly future local calendar, Sunday, DST gap and single overlap")

    class Fake:ExactAlarmBackend{
        var consent=true;var failArm=false;var arms=0
        val active=linkedMapOf<String,Long>()
        override fun allowed()=consent
        override fun arm(record:SparkAlarmRecord){if(failArm)error("OS rejected");arms++;active[record.id]=record.triggerAt}
        override fun cancel(record:SparkAlarmRecord){if(active[record.id]==record.triggerAt)active.remove(record.id)}
    }
    val fake=Fake();var clock=now;var zone=y
    var durable=emptyList<SparkAlarmRecord>();var failCommit=false
    fun store(items:List<SparkAlarmRecord>){
        if(failCommit&&items.any{it.phase==AlarmPhase.ARMED})error("disk failure")
        durable=AlarmRecordCodec.decode(AlarmRecordCodec.encode(items))
    }
    fun open()=AlarmLedger(durable,::store,fake,{clock},{zone})
    fun id()=UUID.randomUUID().toString()
    val first=id()
    var ledger=open()
    val success=ledger.create(sunday,first)
    check(success.success&&fake.active[first]==due.toEpochMilli()&&durable.single().phase==AlarmPhase.ARMED)
    check(success.registeredRecord==durable.single()&&success.registrationZone==y)
    val receipt=checkNotNull(SparkAlarmReceipt.fromRecord(checkNotNull(success.registeredRecord),checkNotNull(success.registrationZone)))
    check(receipt.timeText()=="11:00"&&receipt.schedule(false)=="Вс"&&receipt.nextText(false)=="27.12.2026 · 11:00")
    check(SparkAlarmReceipt.fromJson(receipt.toJson())==receipt)
    check(SparkAlarmReceipt.fromJson(receipt.toJson().put("hour","11"))==null)
    check(SparkAlarmReceipt.fromRecord(durable.single().copy(phase=AlarmPhase.FAILED),y)==null)
    val duplicate=ledger.create(sunday,id())
    check(ledger.create(sunday,first).success&&duplicate.success&&duplicate.registeredRecord?.id==first&&fake.active.size==1&&fake.arms==1)
    check(ledger.claim(first,due.toEpochMilli(),true)==null)
    clock=due.plusSeconds(5)
    val claim=checkNotNull(ledger.claim(first,due.toEpochMilli(),true))
    check(ledger.ringClaimValid(claim)&&ledger.claim(first,due.toEpochMilli(),true)==null)
    check(fake.active[first]==Instant.parse("2027-01-03T06:00:00Z").toEpochMilli())
    ledger.clearRings(setOf(claim));check(!ledger.ringClaimValid(claim))
    clock=now;ledger=open();ledger.reschedule();check(fake.active[first]==Instant.parse("2027-01-03T06:00:00Z").toEpochMilli())
    check(ledger.disable(setOf(first))==1&&first !in fake.active&&ledger.claim(first,due.toEpochMilli(),true)==null)
    println("PASS: durable acceptance, same-slot idempotence, exact claim, one repeat, rollback fence and cancel")

    val single=id();val tomorrow=AgentAlarmIntent.Request(7,30,emptyList(),1)
    check(ledger.create(tomorrow,single).success)
    val record=durable.single{it.id==single};check(record.onceDate==LocalDate.parse("2026-12-28"))
    zone=ZoneId.of("Europe/Moscow");ledger=open();ledger.reschedule()
    check(fake.active[single]==Instant.parse("2026-12-28T04:30:00Z").toEpochMilli())
    clock=Instant.parse("2026-12-29T04:30:00Z");ledger=open();ledger.reschedule(clearRings=true)
    check(single !in fake.active&&durable.single{it.id==single}.phase==AlarmPhase.MISSED)
    println("PASS: one-shot fixed local date survives timezone change, boot skips overdue")

    fake.consent=false;check(ledger.create(sunday,id()).let{!it.success&&it.registeredRecord==null&&it.registrationZone==null});fake.consent=true
    val rejected=id();fake.failArm=true;check(ledger.create(sunday,rejected).let{!it.success&&it.registeredRecord==null}&&rejected !in fake.active)
    fake.failArm=false;val half=id();failCommit=true
    check(ledger.create(sunday,half).let{!it.success&&it.registeredRecord==null}&&half !in fake.active&&durable.single{it.id==half}.phase==AlarmPhase.ARMING)
    failCommit=false;ledger=open();ledger.reschedule();check(half !in fake.active)
    check(!ledger.create(sunday,half).success)
    println("PASS: no false success on denial, OS registration refusal or failed final commit; no replay")
    val raw=AlarmRecordCodec.encode(durable)
    val forged=JSONArray(raw).apply{getJSONObject(0).put("hour","11")}.toString()
    check(runCatching{AlarmRecordCodec.decode(forged)}.isFailure)
    val extra=JSONArray(raw).apply{getJSONObject(0).put("extra","bad")}.toString()
    check(runCatching{AlarmRecordCodec.decode(extra)}.isFailure)
    println("PASS: strict persisted record schema, no silent coercion or discarded malformed fields")
}
