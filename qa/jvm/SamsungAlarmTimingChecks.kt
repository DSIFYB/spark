package dev.lumen.chat

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar

/** Independent timing, durable arm/claim, permission and restart fixture.
 * Does not trigger a device alarm or claim Android service runtime coverage. */
fun main(){
    val local=ZoneId.of("Asia/Yekaterinburg")
    fun time(raw:String)=Instant.parse(raw)
    fun id(index:Int)="00000000-0000-4000-8000-"+index.toString().padStart(12,'0')
    val sunday=AgentAlarmIntent.parse("по воскресеньям будильник на 11 утра")!!
    check(sunday.days==listOf(Calendar.SUNDAY))
    check(AlarmTiming.next(sunday,time("2026-12-23T16:30:00Z"),local)==time("2026-12-27T06:00:00Z"))
    check(AlarmTiming.next(sunday,time("2026-12-27T06:00:00Z"),local)==time("2027-01-03T06:00:00Z"))
    val today=AgentAlarmIntent.parse("Будильник на 11 утра сегодня")!!
    val tomorrow=AgentAlarmIntent.parse("Будильник на 11 утра завтра")!!
    check(AlarmTiming.next(today,time("2026-12-23T16:30:00Z"),local)==null)
    check(AlarmTiming.next(tomorrow,time("2026-12-23T16:30:00Z"),local)==time("2026-12-24T06:00:00Z"))
    check(AlarmTiming.next(today.copy(dateOffset=null),time("2026-12-24T12:30:00Z"),local,LocalDate.parse("2026-12-24"))==null)
    val europe=ZoneId.of("Europe/Berlin")
    val dst=sunday.copy(hour=2,minute=30)
    check(AlarmTiming.next(dst,time("2027-03-27T23:00:00Z"),europe)==time("2027-03-28T01:30:00Z"))
    check(AlarmTiming.next(dst,time("2027-10-30T23:00:00Z"),europe)==time("2027-10-31T00:30:00Z"))
    check(AlarmTiming.next(dst,time("2027-10-31T00:31:00Z"),europe)==time("2027-11-07T01:30:00Z"))
    println("PASS phone local Sunday, strict future, today/tomorrow/fixed-date expiry, DST gap and single first overlap")

    var now=time("2026-12-23T16:30:00Z")
    var zone=local
    val attached=linkedMapOf<String,Long>()
    var allow=true
    var calls=0
    var failArm=false
    var failCommit=false
    var durable=emptyList<SparkAlarmRecord>()
    val backend=object:ExactAlarmBackend{
        override fun allowed()=allow
        override fun arm(record:SparkAlarmRecord){
            calls++
            check(durable.any{it.id==record.id&&it.phase==AlarmPhase.ARMING&&it.triggerAt==record.triggerAt})
            if(failArm)error("synthetic OS denial")
            attached[record.id]=record.triggerAt
        }
        override fun cancel(record:SparkAlarmRecord){attached.remove(record.id)}
    }
    fun restore()=AlarmLedger(durable,{candidate->
        if(failCommit&&candidate.any{it.phase==AlarmPhase.ARMED})error("synthetic durable commit failure")
        durable=AlarmRecordCodec.decode(AlarmRecordCodec.encode(candidate))
    },backend,{now},{zone})
    var ledger=restore()
    allow=false
    check(!ledger.create(sunday,id(1)).success&&durable.isEmpty()&&calls==0&&attached.isEmpty())
    allow=true;failArm=true
    check(!ledger.create(sunday,id(2)).success&&durable.single().phase!=AlarmPhase.ARMED&&attached.isEmpty())
    failArm=false;failCommit=true
    check(!ledger.create(sunday,id(3)).success&&attached.isEmpty())
    failCommit=false;ledger=restore()
    val before=calls;ledger.reschedule();check(calls==before&&attached.isEmpty())
    check(ledger.claim(id(3),time("2026-12-27T06:00:00Z").toEpochMilli(),true)==null)
    println("PASS denied permission/registration/final commit never reports success, ARMING restart cannot replay or ring")

    check(ledger.create(sunday,id(4)).success)
    // A new explicit Send can schedule the same slot. The unconfirmed
    // registration was retired; no automatic replay occurred above.
    val actual=durable.single{it.phase==AlarmPhase.ARMED}.id
    val first=attached.getValue(actual);val firstCalls=calls
    check(ledger.create(sunday,id(4)).success&&ledger.create(sunday,id(5)).success&&calls==firstCalls)
    now=Instant.ofEpochMilli(first-1000)
    check(ledger.claim(actual,first,true)==null)
    now=Instant.ofEpochMilli(first+1000)
    val claim=checkNotNull(ledger.claim(actual,first,true))
    check(ledger.ringClaimValid(claim)&&ledger.claim(actual,first,true)==null)
    check(attached.getValue(actual)==time("2027-01-03T06:00:00Z").toEpochMilli())
    check(ledger.clearRings(setOf(claim))==1&&!ledger.ringClaimValid(claim))
    val later=attached.getValue(actual);now=Instant.ofEpochMilli(first-60_000)
    ledger=restore();ledger.reschedule(clearRings=true)
    check(attached.getValue(actual)==later){"Clock rollback must not schedule already consumed Sunday again"}
    println("PASS exact delivery at most once, duplicate command no registration, stop sound and clock rollback preserve next repeat")

    allow=false;ledger.reschedule()
    check(durable.single{it.id==actual}.phase==AlarmPhase.WAITING_PERMISSION&&actual !in attached)
    check(ledger.claim(actual,later,true)==null)
    allow=true;ledger=restore();ledger.reschedule()
    check(durable.single{it.id==actual}.phase==AlarmPhase.ARMED&&attached.getValue(actual)==later)
    println("PASS revocation leaves a truthful waiting existing authorization, permission return re-arms only its future occurrence")

    now=time("2026-12-27T08:00:00Z")
    val one=AgentAlarmIntent.Request(19,0,emptyList())
    check(ledger.create(one,id(6)).success)
    val original=attached.getValue(id(6));check(original==time("2026-12-27T14:00:00Z").toEpochMilli())
    zone=ZoneId.of("Asia/Tokyo") // same date, local 19:00 not UTC timestamp
    ledger=restore();ledger.reschedule();check(attached.getValue(id(6))==time("2026-12-27T10:00:00Z").toEpochMilli())
    now=time("2026-12-28T02:00:00Z")
    ledger=restore();ledger.reschedule(clearRings=true)
    check(durable.single{it.id==id(6)}.phase==AlarmPhase.MISSED&&id(6) !in attached)
    val repeatAt=attached.getValue(actual);now=Instant.ofEpochMilli(repeatAt+AlarmLedger.MAX_LATE_MS+1)
    check(ledger.claim(actual,repeatAt,true)==null&&attached.getValue(actual)>repeatAt)
    check(ledger.disable(setOf(actual))==1&&actual !in attached&&ledger.claim(actual,repeatAt,true)==null)
    println("PASS timezone one-shot same civil date, reboot expiry no catch-up ring, late repeat skipped and disabled exact delivery rejected")

    val serialized=AlarmRecordCodec.encode(durable)
    for(change in listOf<(org.json.JSONObject)->Unit>({it.put("minute",0.25)},{it.put("hour","11")},
        {it.put("untrustedExtra","record")},{it.put("at",0)},{it.remove("lastDate")})){
        val rows=org.json.JSONArray(serialized);change(rows.getJSONObject(0))
        check(runCatching{AlarmRecordCodec.decode(rows.toString())}.isFailure)
    }
    check(AlarmRecordCodec.decode(serialized)==durable)
    println("PASS exact persisted alarm schema rejects fraction/coercion/extra/missing fields, valid roundtrip retained")
}
