package dev.lumen.chat

import java.util.Locale

/** Explicit timer commands and verified local receipts, never model or code instructions. */
internal object AgentTimerIntent {
    const val MIN_MS=1_000L
    const val MAX_MS=86_400_000L
    sealed interface Command {
        data class Create(val durationMs:Long):Command{init{require(durationMs in MIN_MS..MAX_MS)}}
        data object ListTimers:Command
        data object CancelOnly:Command
        data object CancelAll:Command
        data class CancelId(val id:String):Command
        data class CancelDuration(val durationMs:Long):Command
        data class CancelReceipt(val receipt:SparkTimerReceipt):Command
        data object NeedsCancelTarget:Command
        data object NeedsClarification:Command
    }
    private val values=mapOf("одну" to 1,"один" to 1,"одна" to 1,"две" to 2,"два" to 2,"три" to 3,"четыре" to 4,"пять" to 5,"шесть" to 6,"семь" to 7,"восемь" to 8,"девять" to 9,"десять" to 10,"пятнадцать" to 15,"двадцать" to 20,"тридцать" to 30,
        "one" to 1,"two" to 2,"three" to 3,"four" to 4,"five" to 5,"six" to 6,"seven" to 7,"eight" to 8,"nine" to 9,"ten" to 10,"fifteen" to 15,"twenty" to 20,"thirty" to 30)
    private val n="(?:[0-9]{1,6}|"+values.keys.joinToString("|")+")"
    private val unit="(?:час(?:а|ов)?|ч|hours?|hrs?|h|минут(?:а|у|ы)?|мин|minutes?|mins?|m|секунд(?:а|у|ы)?|сек|seconds?|secs?|s)"
    private val piece=Regex("($n)\\s*($unit)(?![\\p{L}\\p{N}])")
    private fun duration(raw:String):Long?{
        val matches=piece.findAll(raw).toList()
        if(matches.isEmpty()||matches.size>3)return null
        var cursor=0;var total=0L;val used=hashSetOf<Long>()
        for(m in matches){
            val gap=raw.substring(cursor,m.range.first).trim()
            if(gap !in setOf("",",","и","and",", и",", and"))return null
            val v=m.groupValues[1].toLongOrNull()?:values[m.groupValues[1]]?.toLong()?:return null
            val u=m.groupValues[2]
            val factor=when{
                u.startsWith("ч")||u.startsWith("h")->3_600_000L
                u.startsWith("м")||u.startsWith("m")->60_000L
                else->1_000L
            }
            if(v<=0||!used.add(factor))return null
            total+=v*factor;cursor=m.range.last+1
        }
        if(raw.substring(cursor).isNotBlank()||total !in MIN_MS..MAX_MS)return null
        return total
    }
    private fun normalize(text:String):String?{
        if(text.length !in 3..240||text.any{it.isISOControl()||it in "`\"'«»“”‘’"})return null
        return text.lowercase(Locale.ROOT).replace('ё','е').trim().trimEnd('.','!').replace(Regex("\\s+")," ")
            .replace(Regex("^(?:пожалуйста|please)[, ]+"),"").replace(Regex("[, ]+(?:пожалуйста|please)$"),"")
    }

    private val contextualCancel=Regex("^(?:(?:отмени(?:ть)?|останови(?:ть)?|выключи(?:ть)?|отключи(?:ть)?)(?: его| этот таймер| таймер)?|отключи(?:ть)? таймер|(?:cancel|stop|turn off) (?:it|this timer|the timer|my timer|timer))$")
    private fun contextual(text:String)=normalize(text)?.takeIf{contextualCancel.matches(it)}

    /**
     * The only implicit target is the immediately preceding registration receipt:
     * its assistant turn must follow a matching app-owned user request. A single
     * intervening short cancellation is allowed for conversations from versions
     * that answered it with model prose. Do not scan for any other active timer.
     * Execution still checks the exact durable registration and a fresh user ID.
     */
    fun resolve(thread:ChatThread,messages:List<ChatMessage>):Command?{
        if(thread.temporary||!isPermanentAgent(thread))return null
        val latest=messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}?:return null
        val explicit=parse(latest.text)
        // A bare explicit timer cancellation can refer to the immediately
        // preceding verified receipt even while a sibling timer is running.
        if(explicit!=null&&explicit!=Command.CancelOnly)return explicit
        val followup=contextual(latest.text)?:return explicit
        val prior=messages.getOrNull(messages.size-2)?.takeIf{it.role=="assistant"}
        val priorUser=messages.getOrNull(messages.size-3)?.takeIf{it.role=="user"&&it.attachments.isEmpty()}
        fun receipt(user:ChatMessage?,answer:ChatMessage?):SparkTimerReceipt?{
            val r=answer?.timerReceipt?:return null
            val create=user?.let{parse(it.text) as? Command.Create}?:return null
            return r.takeIf{user.id==r.id&&create.durationMs==r.durationMs&&
                user.attachments.isEmpty()&&answer.attachments.isEmpty()&&
                user.id!=latest.id}
        }
        receipt(priorUser,prior)?.let{return Command.CancelReceipt(it)}
        if(priorUser!=null&&prior!=null&&prior.timerReceipt==null&&contextual(priorUser.text)!=null){
            val previousAnswer=messages.getOrNull(messages.size-4)?.takeIf{it.role=="assistant"}
            val previousUser=messages.getOrNull(messages.size-5)?.takeIf{it.role=="user"}
            receipt(previousUser,previousAnswer)?.let{return Command.CancelReceipt(it)}
        }
        // A preceding list or unverified receipt provides a timer topic, not
        // permission to pick a target. Outside it, unrelated "stop" stays chat.
        if(explicit==Command.CancelOnly&&prior?.timerReceipt==null&&(priorUser==null||parse(priorUser.text)==null))return explicit
        return if(followup.endsWith(" таймер")||followup.endsWith(" timer")||
            (priorUser!=null&&parse(priorUser.text)!=null)||prior?.timerReceipt!=null)
            Command.NeedsCancelTarget else null
    }

    fun parse(text:String):Command?{
        val normalized=normalize(text)?:return null
        if(normalized in setOf("таймеры","покажи таймеры","покажи мои таймеры","список таймеров","какие таймеры запущены","какие таймеры запущены?","сколько осталось на таймере","сколько осталось на таймере?","list timers","show timers","show my timers","active timers","how much time is left on the timer?","how much time is left on the timer"))return Command.ListTimers
        if(normalized.matches(Regex("^(?:(?:отмени|останови|выключи|удали) все таймеры|(?:cancel|stop) all timers)$")))return Command.CancelAll
        val cancel=Regex("^(?:(?:отмени|останови|выключи|удали) (?:мне )?таймер|(?:cancel|stop) (?:the |my )?timer)(?: (.+))?$").matchEntire(normalized)
        if(cancel!=null){
            val tail=cancel.groupValues[1].removePrefix("на ").removePrefix("for ")
            if(tail.isBlank())return Command.CancelOnly
            if(tail.matches(Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")))return Command.CancelId(tail)
            duration(tail)?.let{return Command.CancelDuration(it)}
            return Command.NeedsClarification
        }
        val prefixes=Regex("^(?:(?:поставь|установи|запусти|включи|создай|заведи|начни) (?:мне )?таймер|таймер|засеки(?: мне)?(?: время)?|(?:set|start|create|run) (?:me )?(?:a |the )?timer)(?: (?:на|for))?(?: (.*))?$")
        val phrased=normalized.replace(Regex("^(засеки(?: мне)?(?: время)?), +"),"$1 ")
        val match=prefixes.matchEntire(phrased)?:return null
        val parsed=duration(match.groupValues[1].trim())?.let{Command.Create(it)}
        if(parsed==null&&normalized.startsWith("таймер ")&&normalized.endsWith("?"))return null
        return parsed?:Command.NeedsClarification
    }
}

/** Monotonic time arithmetic, independent of wall clock changes and network. */
internal object TimerClock {
    fun remaining(started:Long,deadline:Long,recordBoot:Int,currentBoot:Int,now:Long):Long? {
        if(recordBoot<0||recordBoot!=currentBoot||started<0||deadline<started||now<started)return null
        val duration=deadline-started
        if(duration !in AgentTimerIntent.MIN_MS..AgentTimerIntent.MAX_MS)return null
        return (deadline-now).coerceIn(0,duration)
    }
}
