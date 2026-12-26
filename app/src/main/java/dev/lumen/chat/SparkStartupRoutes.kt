package dev.lumen.chat

/** Validated navigation only: no Intent object, credentials, or task actions
 * cross the Activity's disk/UI or saved-state boundary. */
@ConsistentCopyVisibility
internal data class SparkLaunchRoute private constructor(val mode:Mode?,val chatId:String?,val taskId:String?){
    enum class Mode(val id:String){WORK("work"),AGENT("agent"),CHAT("chat"),HISTORY("history")}
    companion object{
        fun parse(mode:String?,chatId:String?,taskId:String?):SparkLaunchRoute?{
            val known=Mode.entries.firstOrNull{it.id==mode}
            val chat=chatId?.takeIf(::validLocalId)
            if(known==null&&chat==null)return null
            return SparkLaunchRoute(known,chat,taskId?.takeIf{known==Mode.WORK&&validLocalId(it)})
        }
    }
}

/** Main-looper handoff: a newer explicit destination supersedes an older
 * one while storage loads; an ordinary launcher refresh must not erase it. */
internal class SparkStartupRoutes {
    var pending:SparkLaunchRoute?=null
        private set
    private var ready=false

    fun arrive(route:SparkLaunchRoute?):SparkLaunchRoute?{
        if(ready||route==null)return route
        pending=route
        return null
    }
    fun finish():SparkLaunchRoute?{
        ready=true
        return pending.also{pending=null}
    }
}
