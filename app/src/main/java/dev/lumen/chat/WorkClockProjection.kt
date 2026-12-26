package dev.lumen.chat

/** Rendering projection only: no inferred work, network or completion events. */
internal enum class WorkClockSignal { NOT_EXPECTED, WAITING, RECEIVED }
internal data class WorkClockProjection(val elapsed:String,val signal:WorkClockSignal,val quiet:String?)

internal fun projectWorkClock(elapsedSeconds:Long,stageSeconds:Long,secondsSinceSignal:Long?,
                             awaitingProvider:Boolean):WorkClockProjection {
    fun time(value:Long):String {
        val duration=value.coerceAtLeast(0L)
        val sec=(duration%60).toString().padStart(2,'0')
        return if(duration<3600) "${duration/60}:$sec"
        else "${duration/3600}:${((duration/60)%60).toString().padStart(2,'0')}:$sec"
    }
    val elapsed=time(elapsedSeconds)
    if(!awaitingProvider)return WorkClockProjection(elapsed,WorkClockSignal.NOT_EXPECTED,null)
    return if(secondsSinceSignal==null) WorkClockProjection(elapsed,WorkClockSignal.WAITING,time(stageSeconds))
    else WorkClockProjection(elapsed,WorkClockSignal.RECEIVED,time(secondsSinceSignal))
}
