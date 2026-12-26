package dev.lumen.chat

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject
import org.json.JSONArray

/** Immutable receipt of a successful alarm registration, not a live alarm state.
 * Construct only from an ARMED, successfully persisted ledger record. */
data class SparkAlarmReceipt(
    val id:String,val hour:Int,val minute:Int,val days:List<Int>,val triggerAt:Long,val zoneId:String
){
    init {
        require(AlarmRecordCodec.validId(id)&&hour in 0..23&&minute in 0..59)
        require(days.size<=7&&days.distinct()==days&&days.all{it in 1..7})
        require(triggerAt>0L&&zoneId.length in 1..128)
        ZoneId.of(zoneId)
        Instant.ofEpochMilli(triggerAt)
    }
    fun timeText():String=String.format(Locale.ROOT,"%02d:%02d",hour,minute)
    fun schedule(english:Boolean):String {
        val names=if(english)listOf("Sun","Mon","Tue","Wed","Thu","Fri","Sat")
            else listOf("Вс","Пн","Вт","Ср","Чт","Пт","Сб")
        return when(days.size){
            0->if(english)"One time" else "Без повтора"
            7->if(english)"Every day" else "Ежедневно"
            else->(2..7).plus(1).filter{it in days}.joinToString(", "){names[it-1]}
        }
    }
    fun nextText(english:Boolean):String{
        val value=Instant.ofEpochMilli(triggerAt).atZone(ZoneId.of(zoneId))
        return DateTimeFormatter.ofPattern(if(english)"MMM d, yyyy · HH:mm" else "dd.MM.yyyy · HH:mm",if(english)Locale.ENGLISH else Locale.ROOT).format(value)
    }
    fun toJson():JSONObject=JSONObject().put("id",id).put("hour",hour).put("minute",minute)
        .put("days",JSONArray(days)).put("triggerAt",triggerAt).put("zoneId",zoneId)
    companion object {
        internal fun fromRecord(record:SparkAlarmRecord,zone:ZoneId):SparkAlarmReceipt? =
            if(record.phase!=AlarmPhase.ARMED)null else SparkAlarmReceipt(record.id,record.request.hour,record.request.minute,record.request.days.toList(),record.triggerAt,zone.id)
        fun fromJson(json:JSONObject):SparkAlarmReceipt?=runCatching{
            require(json.keys().asSequence().toSet()==setOf("id","hour","minute","days","triggerAt","zoneId"))
            fun number(value:Any):Long=when(value){is Int->value.toLong();is Long->value;else->error("invalid number")}
            val h=number(json.get("hour"));val m=number(json.get("minute"));require(h in 0..23&&m in 0..59)
            val a=json.getJSONArray("days");require(a.length()<=7)
            SparkAlarmReceipt(json.get("id") as String,h.toInt(),m.toInt(),List(a.length()){
                number(a.get(it)).also{n->require(n in 1..7)}.toInt()
            },number(json.get("triggerAt")),json.get("zoneId") as String)
        }.getOrNull()
    }
}
