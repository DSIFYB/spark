package dev.lumen.chat

import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar

private fun recoveryId(i:Int)="00000000-0000-4000-8000-"+i.toString().padStart(12,'0')

/** Uses the production ledger and on-disk codec; only OS registration is a fake. */
private class RecoveryFixture : AutoCloseable {
    private val disk=Files.createTempFile("spark-alarm-ledger-", ".json")
    var now:Instant=Instant.parse("2026-12-25T14:00:00Z")
    var zone:ZoneId=ZoneId.of("Asia/Yekaterinburg")
    var failFinalCommit=false
    val platform=linkedMapOf<String,Long>()
    val arms=mutableListOf<Pair<String,Long>>()
    private val backend=object:ExactAlarmBackend{
        override fun allowed()=true
        override fun arm(record:SparkAlarmRecord){
            check(read().any{it.id==record.id&&it.phase==AlarmPhase.ARMING&&it.triggerAt==record.triggerAt})
            platform[record.id]=record.triggerAt
            arms+=record.id to record.triggerAt
        }
        override fun cancel(record:SparkAlarmRecord){
            if(platform[record.id]==record.triggerAt)platform.remove(record.id)
        }
    }
    init { seed(emptyList()) }
    fun seed(rows:List<SparkAlarmRecord>) { disk.toFile().writeText(AlarmRecordCodec.encode(rows)) }
    fun read()=AlarmRecordCodec.decode(disk.toFile().readText())
    fun restart()=AlarmLedger(read(),{rows->
        if(failFinalCommit&&rows.any{it.phase==AlarmPhase.ARMED})error("disk commit failed")
        seed(rows)
    },backend,{now},{zone})
    override fun close(){Files.deleteIfExists(disk)}
}

fun main() {
    RecoveryFixture().use { f->
        // An actual transaction failure leaves a durable but unconfirmed row.
        val command=AgentAlarmIntent.parse("Поставь будильник на 21:15")!!
        f.failFinalCommit=true
        check(!f.restart().create(command,recoveryId(1)).success)
        f.failFinalCommit=false
        val first=f.read().single()
        check(first.phase==AlarmPhase.ARMING&&f.platform.isEmpty())
        // Valid old ledger filled by earlier interrupted first-time attempts.
        val abandoned=(1..15).map { first.copy(id=recoveryId(it)) }
        val recurrence=AgentAlarmIntent.parse("По воскресеньям будильник на 11 утра")!!
        check(recurrence.days==listOf(Calendar.SUNDAY))
        val next=AlarmTiming.next(recurrence,f.now,f.zone)!!.toEpochMilli()
        val trusted=SparkAlarmRecord(recoveryId(16),recurrence,null,next,AlarmPhase.ARMING,
            f.now.minusSeconds(86400*7).toEpochMilli(),lastOccurrenceDate=LocalDate.parse("2026-12-20"))
        f.seed(abandoned+trusted)
        // OS might have accepted a trigger immediately before process death.
        f.platform[first.id]=first.triggerAt
        f.arms.clear()
        val reopened=f.restart()
        reopened.reschedule(preserveQueuedDelivery=true)
        val abandonedIds=abandoned.map{it.id}.toSet()
        val retired=f.read().filter{it.id in abandonedIds}
        check(retired.size==15&&retired.all{it.phase==AlarmPhase.FAILED&&!it.enabled&&
            SparkAlarmReceipt.fromRecord(it,f.zone)==null}) {
            "Unconfirmed first registration must not occupy a slot or ring after restart"
        }
        check(f.arms==listOf(trusted.id to next)&&f.platform==mapOf(trusted.id to next))
        val restored=f.read().single{it.id==trusted.id}
        check(AlarmTiming.matches(restored,f.zone)&&SparkAlarmReceipt.fromRecord(restored,f.zone)!=null)
        check(reopened.claim(first.id,first.triggerAt,true)==null)
        val count=f.arms.size
        check(!reopened.create(command,first.id).success&&f.arms.size==count)
        // New ID from a new explicitly sent turn is allowed.
        check(reopened.create(command,recoveryId(17)).successfulNewOccurrence(recoveryId(17)))
        check(f.read().count{it.enabled}==2)
    }
    println("PASS 1 — persisted interrupted first arms retired, existing recurrence restored, replay denied and fresh alarm works")

    RecoveryFixture().use { f->
        val command=AgentAlarmIntent.parse("Поставь будильник на 23:00 сегодня")!!
        val id=recoveryId(25)
        check(f.restart().create(command,id).successfulNewOccurrence(id))
        val old=f.platform.getValue(id)
        f.zone=ZoneId.of("Asia/Tokyo") // same civil date but different valid instant
        f.now=Instant.parse("2026-12-25T13:00:00Z")
        val reopened=f.restart()
        check(!AlarmTiming.matches(f.read().single(),f.zone))
        val count=f.arms.size
        check(!reopened.create(command,id).success&&f.arms.size==count) {
            "A replay must neither report a stale zone's schedule nor trigger re-registration"
        }
        val registered=reopened.create(command,recoveryId(26))
        check(registered.success&&registered.registeredRecord?.id==id)
        val current=f.platform.getValue(id)
        check(current==Instant.parse("2026-12-25T14:00:00Z").toEpochMilli()&&current!=old)
        check(f.arms.size==count+1&&reopened.claim(id,old,true)==null)
        check(AlarmTiming.matches(f.read().single(),f.zone))
        check(f.restart().create(command,recoveryId(27)).success&&f.arms.size==count+1)
    }
    println("PASS 2 — zone change invalidates stale confirmations; only new explicit turn registers correct local time")
}

private fun AlarmLedgerResult.successfulNewOccurrence(id:String)=
    success&&registeredRecord?.id==id&&registeredRecord.phase==AlarmPhase.ARMED
