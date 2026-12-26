package dev.lumen.chat

import org.json.JSONObject

/** Immutable receipt of verified local registration. Live state belongs to SparkTimers. */
data class SparkTimerReceipt(
    val id:String,val durationMs:Long,val startedElapsed:Long,val deadlineElapsed:Long,
    val bootCount:Int,val exact:Boolean,val notificationEnabled:Boolean
){
    init {
        require(validLocalId(id)&&durationMs in AgentTimerIntent.MIN_MS..AgentTimerIntent.MAX_MS)
        require(bootCount>=0&&startedElapsed>=0&&startedElapsed<=Long.MAX_VALUE-durationMs&&deadlineElapsed==startedElapsed+durationMs)
    }
    /** Exact occurrence identity survives Android moving an existing timer
     * between exact/inexact delivery on permission or package changes. These
     * two capability snapshots are not part of the timer's identity. */
    internal fun sameOccurrence(other:SparkTimerReceipt):Boolean=id==other.id&&durationMs==other.durationMs&&
        startedElapsed==other.startedElapsed&&deadlineElapsed==other.deadlineElapsed&&bootCount==other.bootCount
    fun toJson():JSONObject=JSONObject().put("id",id).put("durationMs",durationMs)
        .put("startedElapsed",startedElapsed).put("deadlineElapsed",deadlineElapsed).put("bootCount",bootCount)
        .put("exact",exact).put("notificationEnabled",notificationEnabled)
    companion object{
        fun fromJson(json:JSONObject):SparkTimerReceipt?=runCatching{
            require(json.keys().asSequence().toSet()==setOf("id","durationMs","startedElapsed","deadlineElapsed","bootCount","exact","notificationEnabled"))
            fun number(k:String):Long=when(val value=json.get(k)){is Int->value.toLong();is Long->value;else->error("invalid number")}
            val boot=number("bootCount");require(boot in 0..Int.MAX_VALUE)
            SparkTimerReceipt(json.get("id") as String,number("durationMs"),number("startedElapsed"),number("deadlineElapsed"),boot.toInt(),
                json.get("exact") as Boolean,json.get("notificationEnabled") as Boolean)
        }.getOrNull()
    }
}
