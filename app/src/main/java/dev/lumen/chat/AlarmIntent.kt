package dev.lumen.chat

import java.util.Calendar
import java.util.Locale

/** Explicit, local, single alarm command. Never parse model or attachment content. */
internal object AgentAlarmIntent {
    data class Request(val hour:Int,val minute:Int,val days:List<Int>,val dateOffset:Int?=null){
        init{require(hour in 0..23&&minute in 0..59&&days.all{it in Calendar.SUNDAY..Calendar.SATURDAY}&&days.distinct()==days&&
            (dateOffset==null||days.isEmpty()&&dateOffset in 0..1))}
        fun summary():String=summary(false)
        fun summary(english:Boolean):String {
            val time=String.format(Locale.ROOT,"%02d:%02d",hour,minute)
            if(english){
                val names=mapOf(Calendar.SUNDAY to "Sun",Calendar.MONDAY to "Mon",Calendar.TUESDAY to "Tue",Calendar.WEDNESDAY to "Wed",Calendar.THURSDAY to "Thu",Calendar.FRIDAY to "Fri",Calendar.SATURDAY to "Sat")
                val repeat=when{dateOffset==0->"today";dateOffset==1->"tomorrow";days.isEmpty()->"one time";days.size==7->"daily";else->days.joinToString(", "){names.getValue(it)}}
                return "$time · $repeat · phone time"
            }
            val names=mapOf(Calendar.MONDAY to "пн",Calendar.TUESDAY to "вт",Calendar.WEDNESDAY to "ср",Calendar.THURSDAY to "чт",Calendar.FRIDAY to "пт",Calendar.SATURDAY to "сб",Calendar.SUNDAY to "вс")
            val repeat=when{dateOffset==0->"сегодня";dateOffset==1->"завтра";days.isEmpty()->"без повтора";days.size==7->"ежедневно";else->days.joinToString(", "){names.getValue(it)}}
            return "$time · $repeat · местное время телефона"
        }
    }
    sealed interface Command {
        data class Create(val request:Request):Command
        data object ListAlarms:Command
        data object CancelAll:Command
        data object CancelOnly:Command
        data class CancelTime(val hour:Int,val minute:Int):Command
        data class CancelReceipt(val receipt:SparkAlarmReceipt,val registrationTurnId:String):Command
        data object NeedsCancelTarget:Command
        data object StopRinging:Command
        data object NeedsClarification:Command
    }
    private val weekday=linkedMapOf("понедельникам" to Calendar.MONDAY,"вторникам" to Calendar.TUESDAY,"средам" to Calendar.WEDNESDAY,"четвергам" to Calendar.THURSDAY,"пятницам" to Calendar.FRIDAY,"субботам" to Calendar.SATURDAY,"воскресеньям" to Calendar.SUNDAY)
    private val dayNames=weekday.keys.joinToString("|")
    private val repeatedDays=Regex("(?<![\\p{L}\\p{N}])по\\s+($dayNames)(?:(?:\\s*,\\s*|\\s+и\\s+)(?:по\\s+)?(?:$dayNames))*(?![\\p{L}\\p{N}])")
    private val singular=linkedMapOf("каждый понедельник" to Calendar.MONDAY,"каждый вторник" to Calendar.TUESDAY,"каждую среду" to Calendar.WEDNESDAY,"каждый четверг" to Calendar.THURSDAY,"каждую пятницу" to Calendar.FRIDAY,"каждую субботу" to Calendar.SATURDAY,"каждое воскресенье" to Calendar.SUNDAY)
    private val singularRepeat=Regex("(?<![\\p{L}\\p{N}])(?:"+singular.keys.joinToString("|")+")(?![\\p{L}\\p{N}])")
    private val repeatPhrases=Regex("(?<![\\p{L}\\p{N}])(?:каждый день|ежедневно|по будням|по выходным)(?![\\p{L}\\p{N}])")
    private val timePattern=Regex("(?<![\\p{L}\\p{N}])(?:в|на)\\s+(\\d{1,2})(?::(\\d{2}))?(?:\\s+(утра|дня|вечера|ночи))?(?![\\p{L}\\p{N}])")
    private val words=Regex("(?<![\\p{L}\\p{N}])(?:пожалуйста|поставь|установи|создай|заведи|включи|мне|будильник)(?![\\p{L}\\p{N}])")
    private val englishDay=linkedMapOf("monday" to Calendar.MONDAY,"tuesday" to Calendar.TUESDAY,"wednesday" to Calendar.WEDNESDAY,
        "thursday" to Calendar.THURSDAY,"friday" to Calendar.FRIDAY,"saturday" to Calendar.SATURDAY,"sunday" to Calendar.SUNDAY)
    /** Conservative English equivalent of the explicit Russian grammar. Only
     * one alarm, one time and an unambiguous day pattern are accepted. */
    private fun parseEnglish(text:String):Request?{
        if(Regex("\\balarm\\b").findAll(text).count()!=1)return null
        val daysPattern=englishDay.keys.joinToString("|")
        // "on Monday" is a one-off date, not permission to repeat weekly.
        // Until that relative-date grammar is supported, leave it unresolved.
        val every=Regex("\\bevery (?:${daysPattern})(?:(?:, ?| and )(?:every )?(?:${daysPattern}))*\\b")
        val plural=Regex("\\bon (?:${daysPattern})s(?:(?:, ?| and )(?:on )?(?:${daysPattern})s)*\\b")
        val repeatedCommon=Regex("\\b(?:every day|daily|on weekdays|weekdays|on weekends|weekends)\\b")
        var rest=text
        val repeats=every.findAll(rest).toList()+plural.findAll(rest).toList()+repeatedCommon.findAll(rest).toList()
        if(repeats.size>1)return null
        val repeat=repeats.singleOrNull()
        val days=when(repeat?.value){
            null->emptyList()
            "every day","daily"->englishDay.values.toList()
            "on weekdays","weekdays"->englishDay.values.take(5)
            "on weekends","weekends"->listOf(Calendar.SATURDAY,Calendar.SUNDAY)
            else->englishDay.filterKeys{word->Regex("\\b${word}s?\\b").containsMatchIn(repeat.value)}.values.toList()
        }
        if(repeat!=null)rest=rest.replaceRange(repeat.range," ")
        val dates=Regex("\\b(?:today|tomorrow)\\b").findAll(rest).toList()
        if(dates.size>1||dates.isNotEmpty()&&days.isNotEmpty())return null
        val dateOffset=dates.singleOrNull()?.let{if(it.value=="today")0 else 1}
        dates.singleOrNull()?.let{rest=rest.replaceRange(it.range," ")}
        val times=Regex("\\b(?:at|for) (\\d{1,2})(?::(\\d{2}))?(?: ?(am|pm))?(?![\\p{L}\\p{N}:])").findAll(rest).toList()
        if(times.size!=1)return null
        val time=times.single();var h=time.groupValues[1].toIntOrNull()?:return null
        val m=time.groupValues[2].ifBlank{"0"}.toIntOrNull()?:return null
        when(time.groupValues[3]){
            "am"->{if(h !in 1..12)return null;h%=12}
            "pm"->{if(h !in 1..12)return null;h=h%12+12}
        }
        if(h !in 0..23||m !in 0..59)return null
        rest=rest.replaceRange(time.range," ")
        if(Regex("\\b(?:please|set|create|schedule|alarm|me|my|a|an|the)\\b").replace(rest," ").any{!it.isWhitespace()&&it!=','})return null
        return Request(h,m,days,dateOffset)
    }
    fun parse(raw:String):Request? {
        if(raw.length !in 10..240||raw.any{it.isISOControl()}||raw.any{it in "`\"'«»“”‘’"})return null
        var text=raw.lowercase(Locale.ROOT).replace('ё','е').trim().trimEnd('.','!').replace(Regex("\\s+")," ")
        if(Regex("\\balarm\\b").containsMatchIn(text))return parseEnglish(text)
        if(Regex("(?<![\\p{L}\\p{N}])будильник(?![\\p{L}\\p{N}])").findAll(text).count()!=1)return null
        val repeats=repeatPhrases.findAll(text).toList()+repeatedDays.findAll(text).toList()+singularRepeat.findAll(text).toList()
        if(repeats.size>1)return null
        val repeat=repeats.singleOrNull()
        val days=when(repeat?.value){
            null->emptyList()
            "каждый день","ежедневно"->weekday.values.toList()
            "по будням"->weekday.values.take(5)
            "по выходным"->listOf(Calendar.SATURDAY,Calendar.SUNDAY)
            else->singular[repeat.value]?.let{listOf(it)}?:weekday.filterKeys{word->Regex("(?<!\\p{L})$word(?!\\p{L})").containsMatchIn(repeat.value)}.values.toList()
        }
        if(repeat!=null)text=text.replaceRange(repeat.range," ")
        val dates=Regex("(?<![\\p{L}\\p{N}])(?:сегодня|завтра)(?![\\p{L}\\p{N}])").findAll(text).toList()
        if(dates.size>1||dates.isNotEmpty()&&days.isNotEmpty())return null
        val dateOffset=dates.singleOrNull()?.let{if(it.value=="сегодня")0 else 1}
        dates.singleOrNull()?.let{text=text.replaceRange(it.range," ")}
        val times=timePattern.findAll(text).toList();if(times.size!=1)return null
        val time=times.single();var hour=time.groupValues[1].toIntOrNull()?:return null
        val minute=time.groupValues[2].ifBlank{"0"}.toIntOrNull()?:return null
        when(time.groupValues[3]){
            "утра"->{if(hour !in 1..11)return null}
            "дня","вечера"->{if(hour !in 1..12)return null;if(hour!=12)hour+=12}
            "ночи"->{if(hour !in 0..5)return null}
        }
        if(hour !in 0..23||minute !in 0..59)return null
        text=text.replaceRange(time.range," ")
        // Every remaining token must belong to the single, explicit command.
        if(words.replace(text," ").any{!it.isWhitespace()&&it!=','})return null
        return Request(hour,minute,days,dateOffset)
    }

    fun parseCommand(raw:String):Command? {
        parse(raw)?.let{return Command.Create(it)}
        if(raw.length !in 3..240||raw.any{it.isISOControl()||it in "`\"'«»“”‘’"})return null
        val text=raw.lowercase(Locale.ROOT).replace('ё','е').trim().trimEnd('.','!').replace(Regex("\\s+")," ")
        if(text in setOf("будильники","покажи будильники","покажи мои будильники","список будильников","какие будильники установлены?","какие будильники установлены","alarms","show alarms","show my alarms","list alarms","what alarms are set?","what alarms are set"))
            return Command.ListAlarms
        if(text.matches(Regex("(?:(?:отмени|отключи|удали|выключи) все будильники|(?:cancel|disable|delete) all (?:my )?alarms)")))return Command.CancelAll
        if(text.matches(Regex("(?:останови|выключи) (?:звук будильника|звонок будильника|будильник сейчас)"))||text in setOf("останови будильник","выключи будильник","stop ringing","stop the alarm sound","stop the ringing alarm"))return Command.StopRinging
        val cancel=Regex("^(?:отмени|отключи|удали|выключи) будильник(?: (.+))?$").matchEntire(text)
        if(cancel!=null){
            val tail=cancel.groupValues[1]
            if(tail.isBlank())return Command.CancelOnly
            val target=parse("будильник "+tail)?.takeIf{it.days.isEmpty()&&it.dateOffset==null}?:return Command.NeedsClarification
            return Command.CancelTime(target.hour,target.minute)
        }
        val englishCancel=Regex("^(?:cancel|disable|turn off|delete) (?:my |the )?alarm(?: (.+))?$").matchEntire(text)
        if(englishCancel!=null){
            val tail=englishCancel.groupValues[1];if(tail.isBlank())return Command.CancelOnly
            val target=parse("alarm "+tail)?.takeIf{it.days.isEmpty()&&it.dateOffset==null}?:return Command.NeedsClarification
            return Command.CancelTime(target.hour,target.minute)
        }
        // An unmistakably imperative yet unsupported alarm request must not
        // be sent to a language model that may falsely claim a side effect.
        if(text.matches(Regex("^(?:пожалуйста[, ]+)?(?:поставь|установи|создай|заведи|включи) (?:мне )?будильник(?: .*)?$")))
            return Command.NeedsClarification
        if(text.matches(Regex("^(?:please[, ]+)?(?:set|create|schedule) (?:(?:me|my) )?(?:(?:an|a|the) )?alarm(?: .*)?$")))return Command.NeedsClarification
        return null
    }
}
