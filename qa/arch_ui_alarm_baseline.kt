package dev.lumen.chat

import java.time.Instant
import java.time.ZoneId

fun main(){
    var now=Instant.parse("2026-12-26T10:00:00Z");var rows=emptyList<SparkAlarmRecord>()
    val id="e28de55c-607a-4388-8af1-f52659406341"
    val date=checkNotNull(AgentAlarmIntent.parse("поставь будильник на 11:00 завтра"))
    val backend=object:ExactAlarmBackend{
        override fun allowed()=true
        override fun arm(record:SparkAlarmRecord)=Unit
        override fun cancel(record:SparkAlarmRecord)=Unit
    }
    fun open()=AlarmLedger(rows,{rows=AlarmRecordCodec.decode(AlarmRecordCodec.encode(it))},backend,{now},{ZoneId.of("UTC")})
    check(open().create(date,id).success)
    val at=rows.single().triggerAt
    now=Instant.ofEpochMilli(at+10)
    open().reschedule() // actual 2.7.2 ordinary app-entry path
    check(open().claim(id,at,true)!=null){"BASELINE reproduces loss of already queued exact delivery on app entry"}
}
