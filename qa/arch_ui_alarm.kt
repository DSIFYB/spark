package dev.lumen.chat

import java.time.Instant
import java.time.ZoneId

/** Reproduce an OS-dequeued immutable occurrence while startup obtains the
 * durable ledger lock first. Fake backend owns two disjoint token types. */
fun main(){
    val first=Instant.parse("2026-12-27T11:00:00Z").toEpochMilli()
    val second=Instant.parse("2027-01-03T11:00:00Z").toEpochMilli()
    val start=Instant.parse("2026-12-26T10:00:00Z")
    val id="e28de55c-607a-4388-8af1-f52659406341"
    val repeated=checkNotNull(AgentAlarmIntent.parse("поставь будильник каждое воскресенье на 11:00"))
    val once=checkNotNull(AgentAlarmIntent.parse("поставь будильник на 11:00 завтра"))
    var now=start;var zone=ZoneId.of("UTC")
    var data="[]"
    var allowed=true;var cleanupAccepted=true
    val rings=mutableSetOf<Pair<String,Long>>()
    val expiries=mutableMapOf<Pair<String,Long>,Long>()
    var ringRegistrations=0
    val backend=object:ExactAlarmBackend{
        override fun allowed()=allowed
        override fun arm(record:SparkAlarmRecord){rings.add(record.id to record.triggerAt);ringRegistrations++}
        override fun cancel(record:SparkAlarmRecord){rings.remove(record.id to record.triggerAt);expiries.remove(record.id to record.triggerAt)}
        override fun deferExpired(record:SparkAlarmRecord,after:Long):Boolean{
            if(!cleanupAccepted)return false
            expiries[record.id to record.triggerAt]=after;return true
        }
    }
    fun open()=AlarmLedger(AlarmRecordCodec.decode(data),{data=AlarmRecordCodec.encode(it)},backend,{now},{zone})
    fun fresh(request:AgentAlarmIntent.Request){
        now=start;zone=ZoneId.of("UTC");allowed=true;cleanupAccepted=true
        data="[]";rings.clear();expiries.clear();ringRegistrations=0
        check(open().create(request,id).success&&rings.remove(id to first))
        now=Instant.ofEpochMilli(first+10)
    }
    for(request in listOf(repeated,once)){
        fresh(request)
        open().reschedule(preserveQueuedDelivery=true)
        open().reschedule(preserveQueuedDelivery=true)
        val preserved=open().records.single()
        check(preserved.phase==AlarmPhase.ARMED&&preserved.triggerAt==first)
        check(rings.isEmpty()&&ringRegistrations==1){"Restoration must never register an audible overdue token"}
        check(expiries[id to first]==first+AlarmLedger.MAX_LATE_MS+1&&expiries.size==1)
        val claim=checkNotNull(open().claim(id,first,true)){"Queued exact occurrence was lost"}
        check(open().ringClaimValid(claim)&&open().claim(id,first,true)==null)
        check(expiries.isEmpty()&&rings==(if(request==repeated)setOf(id to second)else emptySet()))
        now=Instant.ofEpochMilli(first+AlarmLedger.MAX_LATE_MS+1)
        open().expireUndelivered(id,first)
        check(rings==(if(request==repeated)setOf(id to second)else emptySet()))
    }
    println("PASS queued one-shot/repeating exact occurrences survive two startup/unlock restores; watchdog never rings, duplicate delivery is fenced")

    fresh(repeated)
    open().reschedule(preserveQueuedDelivery=true)
    now=Instant.ofEpochMilli(first+AlarmLedger.MAX_LATE_MS+1)
    open().expireUndelivered(id,first)
    check(rings==setOf(id to second)&&open().claim(id,first,true)==null)
    now=Instant.ofEpochMilli(first-1000) // clock rollback must not resurrect missed date
    open().reschedule()
    check(rings==setOf(id to second))
    fresh(once)
    open().reschedule(preserveQueuedDelivery=true)
    now=Instant.ofEpochMilli(first+AlarmLedger.MAX_LATE_MS+1)
    open().expireUndelivered(id,first)
    check(open().records.single().phase==AlarmPhase.MISSED&&rings.isEmpty())
    println("PASS missing delivery expires silently and advances repeat; missed date cannot resurrect after rollback")

    fresh(repeated)
    open().reschedule(preserveQueuedDelivery=true)
    check(open().disable(setOf(id))==1)
    now=Instant.ofEpochMilli(first+AlarmLedger.MAX_LATE_MS+1)
    open().expireUndelivered(id,first)
    check(open().claim(id,first,true)==null&&rings.isEmpty())
    fresh(once)
    open().reschedule(clearRings=true) // locked boot: strict
    check(open().claim(id,first,true)==null&&expiries.isEmpty()&&rings.isEmpty())
    fresh(repeated)
    zone=ZoneId.of("Europe/Moscow")
    check(open().claim(id,first,true)==null) // old local time; TIMEZONE_CHANGED queued
    open().reschedule()
    check(expiries.isEmpty()&&rings.none{it.second==first})
    fresh(repeated);allowed=false
    open().reschedule(preserveQueuedDelivery=true)
    check(open().claim(id,first,false)==null&&expiries.isEmpty())
    fresh(repeated);cleanupAccepted=false
    open().reschedule(preserveQueuedDelivery=true)
    check(open().claim(id,first,true)==null&&rings==setOf(id to second))
    println("PASS cancel, strict boot, wrong civil zone, revoked permission and unavailable watchdog never authorize catch-up audio")
}
