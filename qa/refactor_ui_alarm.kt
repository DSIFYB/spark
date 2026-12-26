package dev.lumen.chat

import java.time.Instant
import java.time.ZoneId

private class ProcessLost:Error()

/** Reopen the exact bytes surviving a process cut between successful ledger
 * writes, without assuming that any Android OS registration survived. */
fun main(){
    val utc=ZoneId.of("UTC")
    val start=Instant.parse("2026-12-26T10:00:00Z")
    val first=Instant.parse("2026-12-27T11:00:00Z").toEpochMilli()
    val second=Instant.parse("2027-01-03T11:00:00Z").toEpochMilli()
    val id="e28de55c-607a-4388-8af1-f52659406341"
    val recurring=checkNotNull(AgentAlarmIntent.parse("поставь будильник каждое воскресенье на 11:00"))
    check(recurring.days.isNotEmpty())
    var now=start
    var durable="[]"
    var cutAt:AlarmPhase?=null
    val registered=mutableMapOf<String,Long>()
    val android=object:ExactAlarmBackend{
        override fun allowed()=true
        override fun arm(record:SparkAlarmRecord){registered[record.id]=record.triggerAt}
        override fun cancel(record:SparkAlarmRecord){registered.remove(record.id)}
    }
    fun open()=AlarmLedger(AlarmRecordCodec.decode(durable),{rows->
        durable=AlarmRecordCodec.encode(rows)
        if(rows.singleOrNull()?.phase==cutAt)throw ProcessLost()
    },android,{now},{utc})

    for(cut in listOf(AlarmPhase.FIRED,AlarmPhase.MISSED,AlarmPhase.ARMING)){
        registered.clear();durable="[]";now=start;cutAt=null
        val firstProcess=open()
        check(firstProcess.create(recurring,id).success&&registered[id]==first)
        registered.remove(id) // OS dequeued the exact alarm.
        now=Instant.ofEpochMilli(first+1_000);cutAt=cut
        runCatching { firstProcess.claim(id,first,cut!=AlarmPhase.MISSED) }
        cutAt=null
        check(AlarmRecordCodec.decode(durable).single().phase==cut)
        val restarted=open()
        restarted.reschedule(clearRings=true)
        check(registered[id]==second){"Lost the next confirmed recurrence after process cut at $cut"}
        check(restarted.claim(id,first,true)==null){"Replayed consumed occurrence after cut at $cut"}
        check(restarted.disable(setOf(id))==1)
        open().reschedule()
        check(registered.isEmpty()){"Reschedule resurrected an explicitly cancelled repeat"}
    }
    println("PASS recurring lost-process checkpoints FIRED/MISSED/ARMING retain next local occurrence, never re-ring old occurrence or revive cancellation")

    registered.clear();durable="[]";now=start;cutAt=AlarmPhase.ARMING
    check(runCatching{open().create(recurring,id)}.exceptionOrNull() is ProcessLost)
    cutAt=null
    open().reschedule()
    check(registered.isEmpty()){"First-time unconfirmed registration was replayed"}
    durable="[]"
    val single=checkNotNull(AgentAlarmIntent.parse("поставь будильник на 11:00 завтра"))
    check(open().create(single,id).success&&registered[id]==first)
    now=Instant.ofEpochMilli(first+1_000)
    open().reschedule(clearRings=true)
    check(registered.isEmpty()&&open().claimsNone(id,first))
    println("PASS interrupted first-time registration and overdue dated one-shot never replayed on restore")
}

private fun AlarmLedger.claimsNone(id:String,at:Long)=claim(id,at,true)==null
