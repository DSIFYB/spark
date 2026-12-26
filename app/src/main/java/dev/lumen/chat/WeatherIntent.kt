package dev.lumen.chat

import java.util.Locale

/** Conservative direct tool routing: no LLM, attachments, chat history or unstructured extraction. */
internal data class WeatherSchedulePrefill(val city:String?,val hour:Int?,val minute:Int?,val weekdaysMask:Int=127)

/** A schedule uses the phone's local day and time. Monday is bit zero. */
internal object WeatherRecurrence {
    const val DAILY=127
    private val words=listOf("понедельникам|понедельник|monday|mondays","вторникам|вторник|tuesday|tuesdays","средам|среду|wednesday|wednesdays","четвергам|четверг|thursday|thursdays","пятницам|пятницу|friday|fridays","субботам|субботу|saturday|saturdays","воскресеньям|воскресенье|sunday|sundays")
    private val ruLabels=listOf("понедельникам","вторникам","средам","четвергам","пятницам","субботам","воскресеньям")
    private val enLabels=listOf("Mondays","Tuesdays","Wednesdays","Thursdays","Fridays","Saturdays","Sundays")
    fun valid(mask:Int)=mask in 1..DAILY
    fun includes(mask:Int,day:java.time.DayOfWeek)=valid(mask)&&mask and (1 shl(day.value-1))!=0
    fun label(mask:Int,english:Boolean=false):String=when(mask){DAILY->if(english)"every day" else "каждый день";31->if(english)"weekdays" else "по будням";96->if(english)"weekends" else "по выходным";else->(if(english)"on " else "по ")+(0..6).filter{mask and (1 shl it)!=0}.joinToString(", "){if(english)enLabels[it]else ruLabels[it]}}
    private val freq="(?:каждый день|каждое утро|каждый вечер|ежедневно|every day|every morning|every evening|daily|по будням|по выходным|weekdays|weekends|(?:по|каждый|каждую|каждое|every|on)\\s+(?:"+words.joinToString("|")+")s?)"
    private val clock="(?:в|at)\\s+\\d{1,2}(?::\\d{2})?(?:\\s+(?:утра|вечера|дня|ночи|am|pm))?"
    private val verb="(?:присылай|присылайте|отправляй|пиши|писать|напоминай|напоминать|настрой|поставь|установи|включи|замени|перенеси|send|send me|remind me|schedule|replace)(?:\\s+мне)?"
    private val weather="(?:погоду|погода|прогноз(?: погоды)?|weather(?: forecast)?|forecast)"
    private val intro="(?:(?:пожалуйста|please)[ ,]+)?(?:(?:можешь|можно|could you|can you)\\s+)?(?:(?:запомни|запомнить|remember)(?:[ :,]+(?:что\\s+|that\\s+)?|\\s+))?"
    private val place="(?:\\s+(?:(?:в|во|для|in|for)\\s+)?(.{2,130}?))?"
    private val patterns=listOf(
        Regex("(?iu)^$intro($freq)\\s+($clock)[ ,]+($verb)\\s+$weather$place$"),
        Regex("(?iu)^$intro($verb)\\s+($freq)\\s+($clock)\\s+$weather$place$"),
        Regex("(?iu)^$intro($verb)\\s+$weather$place\\s+($freq)\\s+($clock)$"),
        Regex("(?iu)^$intro($verb)\\s+($freq)\\s+$weather$place\\s+($clock)$")
    )
    private val nowTail=Regex("""(?iu)[ ,]+(?:и|and)\s+(?:скажи(?: мне)?|подскажи(?: мне)?|покажи(?: мне)?|узнай|проверь|tell me|show me|check)\s+(?:(?:погоду|прогноз(?: погоды)?|weather(?: forecast)?)\s+(?:сейчас|сегодня|now|today)|(?:сейчас|сегодня|now|today)\s+(?:погоду|прогноз(?: погоды)?|weather(?: forecast)?))$""")
    data class Parsed(val prefill:WeatherSchedulePrefill,val replace:Boolean,val now:Boolean)
    fun splitNow(raw:String):Pair<String,Boolean>{
        val clean=raw.trim().trimEnd('!','?','.');val tail=nowTail.find(clean)?:return clean to false
        return clean.substring(0,tail.range.first).trimEnd(',', ' ') to true
    }
    fun parse(raw:String):Parsed?{
        if(raw.length !in 3..240||raw.any{it.isISOControl()||it in "`\"«»“”"})return null
        if(Regex("(?iu)(?:без\\s+(?:интернет|поиск|сети)|не\\s+(?:надо|нужно|присылай|пиши|отправляй|запоминай)|do not|don't|offline|гипотетич|выдум|представь|fictional)").containsMatchIn(raw))return null
        if(Regex("(?iu)(?:api[ _-]?(?:key|ключ)|access[ _-]?token|password|passphrase|парол|секрет|токен|https?://|bearer\\s+)").containsMatchIn(raw))return null
        val spoken=raw.replace(Regex("(?iu)(?<![\\p{L}\\p{N}])автоматически(?![\\p{L}\\p{N}])")," ").replace(Regex("\\s+")," ").trim()
        val (clean,now)=splitNow(spoken)
        for((i,pattern) in patterns.withIndex()){
            val m=pattern.matchEntire(clean)?:continue;val g=m.groupValues
            val (frequency,time,action,city)=when(i){0->listOf(g[1],g[2],g[3],g[4]);1->listOf(g[2],g[3],g[1],g[4]);2->listOf(g[3],g[4],g[1],g[2]);else->listOf(g[2],g[4],g[1],g[3])}
            val f=WeatherIntent.normalized(frequency)
            val mask=when{f in setOf("по будням","weekdays")->31;f in setOf("по выходным","weekends")->96;f in setOf("каждый день","каждое утро","каждый вечер","ежедневно","every day","every morning","every evening","daily")->DAILY;else->words.indexOfFirst{Regex("(?iu)(?:^|\\s)(?:$it)$").containsMatchIn(f)}.takeIf{it>=0}?.let{1 shl it}?:return null}
            val t=Regex("""(?iu)^(?:в|at)\s+(\d{1,2})(?::(\d{2}))?(?:\s+(утра|вечера|дня|ночи|am|pm))?$""").matchEntire(time)?:return null
            var hour=t.groupValues[1].toIntOrNull()?:return null;val minute=t.groups[2]?.value?.toIntOrNull()?:0
            val suffix=t.groups[3]?.value?.lowercase(Locale.ROOT).orEmpty()
            if(suffix.isNotEmpty()){if(hour !in 1..12)return null;if(suffix in setOf("вечера","дня","pm")&&hour<12)hour+=12;if(suffix in setOf("утра","ночи","am")&&hour==12)hour=0}
            if(hour !in 0..23||minute !in 0..59)return null
            val named=city.trim().takeIf{it.isNotBlank()}?.let{val p=WeatherIntent.cityParts(it)?:return null;(listOf(p.first)+p.second).joinToString(", ")}
            val replace=action.lowercase(Locale.ROOT).let{it.startsWith("замени")||it.startsWith("перенеси")||it=="replace"}
            return Parsed(WeatherSchedulePrefill(named,hour,minute,mask),replace,now)
        }
        return null
    }
}

internal data class WeatherIntent(val cityQuery:String?, val unsupportedReason:String?=null, val qualifiers:List<String> = emptyList()) {
    companion object {
        private val ru=Regex("^(?:(?:скажи(?: мне)?|подскажи(?: мне)?|покажи(?: мне)?|узнай|проверь|найди|расскажи(?: мне)?)\\s+)?(?:(?:какая|какая же|какую)\\s+)?(?:(?:прямо сейчас|на данный момент|сейчас|сегодня)\\s+)?(?:погод(?:а|у|е)|прогноз(?: погоды)?|температура на улице)(?:\\s+(?:прямо сейчас|на данный момент|сейчас|сегодня|на сегодня))?(?:\\s+(?:в|во|для|по)\\s+(.+?))?(?:\\s+(?:прямо сейчас|на данный момент|сейчас|сегодня|на сегодня))?$",RegexOption.IGNORE_CASE)
        private val en=Regex("^(?:(?:tell me|show me|check|find|what(?:'s| is)|how(?:'s| is))\\s+)?(?:the\\s+)?(?:(?:current|today's)\\s+)?(?:weather|weather forecast|forecast)(?:\\s+(?:now|today))?(?:\\s+(?:in|for|at)\\s+(.+?))?(?:\\s+(?:now|today))?$",RegexOption.IGNORE_CASE)
        private val noWeb=Regex("(?:без\\s+(?:интернет|поиск|сети)|не\\s+(?:запрашивай|ищи|проверяй|используй|смотри|подключай)|не\\s+надо\\s+(?:искать|проверять)|офлайн|offline|without\\s+(?:internet|web|search)|don't\\s+(?:search|browse|look|use)|do not\\s+(?:search|browse|look|use)|no\\s+(?:internet|web|search)|гипотетич|выдум|представь|fictional|hypothetical|imagine|pretend|вчера|позавчера|прошл[а-я]+|yesterday|last\\s+(?:week|month|year)|(?:19|20)[0-9]{2})",RegexOption.IGNORE_CASE)
        private const val DAILY="каждый день|каждое утро|каждый вечер|ежедневно|регулярно|every day|every morning|every evening|daily|regularly"
        private const val SCHEDULE_ACTION="напоминай|напомни|присылай|присылай мне|присылайте|рассылай|настрой|установи|включи|remind me|send me|set up|schedule"
        private val scheduleWords=Regex("(?iu)(?:^|\\s)(?:$DAILY|ежедневн(?:ый|ую|ое|ые)|каждые|напоминай|напомни|присылай|рассылай|remind me|send me)(?=$|\\s|[,.;!?])")
        private val weatherWords=Regex("(?iu)(?:^|\\s)(?:погод[а-я]*|прогноз(?: погоды)?|weather|forecast)(?=$|\\s|[,.;!?])")
        private val scheduleAction=Regex("(?iu)^(?:(?:пожалуйста|please)[ ,]+)?(?:автоматически\\s+)?(?:$SCHEDULE_ACTION)(?=\\s|[:,]|$)")
        private val schedulePrefixedAction=Regex("(?iu)^(?:$DAILY)(?:\\s+(?:в|at)\\s+\\d{1,2}(?::\\d{2})?(?:\\s+(?:утра|вечера|дня|ночи|am|pm))?)?[ ,]+(?:$SCHEDULE_ACTION)(?=\\s|[:,]|$)")
        private val scheduleShort=Regex("(?iu)^(?:погод[ау]|прогноз(?: погоды)?|weather|forecast)(?:\\s+(?:в|во|для|in|for)\\s+([^?!:;]+?))?\\s+(?:$DAILY)(?:\\s+(?:в|at)\\s+\\d{1,2}(?::\\d{2})?(?:\\s+(?:утра|вечера|дня|ночи|am|pm))?)?$")
        private val noSchedule=Regex("(?iu)(?:^|\\s)(?:не\\s+(?:(?:надо|нужно)\\s+)?(?:присыла\\p{L}*|рассыла\\p{L}*|напомина\\p{L}*|настро\\p{L}*|устанавлива\\p{L}*|включа\\p{L}*)|отмен\\p{L}*|(?:do not|don't)\\s+(?:send|remind|schedule)|cancel)(?=$|\\s|[,.;!?])")
        private val nonDaily=Regex("(?iu)(?<!\\S)(?:только сегодня|один раз|однократно|раз в (?:неделю|месяц)|завтра|по (?:будням|выходным|понедельникам|вторникам|средам|четвергам|пятницам|субботам|воскресеньям)|(?:каждый|каждую|каждое) (?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье|неделю|месяц)|каждые\\s+\\d+|once|tomorrow|weekdays|weekends|weekly|monthly|(?:every|on) (?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?)(?=\\s|[,.;!?]|$)")
        private val clockTime=Regex("(?iu)(?:^|\\s)(?:в|at)\\s+(\\d{1,2})(?::(\\d{2}))?(?:\\s+(утра|вечера|дня|ночи|am|pm))?(?=$|\\s|[,.;])")
        private val clockMention=Regex("(?iu)(?:^|\\s)(?:в|at)\\s+\\d")
        private val later=Regex("(?<!\\S)(?:на завтра|на послезавтра|завтра|послезавтра|сегодня вечером|сегодня ночью|вечером|утром|на неделю|на месяц|на выходные|через\\s+\\d+|tomorrow|next\\s+(?:week|month)|this weekend)(?!\\S)",RegexOption.IGNORE_CASE)
        private val cityShape=Regex("^[\\p{L}][\\p{L}\\p{M}'’.-]*(?:\\s+[\\p{L}][\\p{L}\\p{M}'’.-]*){0,3}$")
        private val badCityWords=Regex("(?iu)(?:^|\\s)(?:и|или|а|но|если|когда|где|что|как|тебе|тебя|мне|меня|котор[а-я]*|вроде|без|интернет[а-я]*|сеть|поиск[а-я]*|городе|стране|всюду|везде|скажи|покажи|сделай|что-то|что-нибудь|напиши|создай|реши|объясни|отправь|погода|прогноз|and|or|but|if|when|where|why|you|me|my|without|search|internet|weather|forecast|city|country)(?:$|\\s)")
        private val generic=Regex("^(?:у меня|здесь|там|в моём городе|в моем городе|рядом|here|near me|my city)$",RegexOption.IGNORE_CASE)
        // Administrative markers disambiguate a region from a multiword city.
        // Only explicitly named administrative phrases are split, not guessed
        // from arbitrary adjacent words or a model's inferred location.
        private const val REGION_FEM="[\\p{L}\\p{M}-]+(?:ая|яя|ой|ей|ую|юю|ою|ею)"
        private const val REGION_MASC="[\\p{L}\\p{M}-]+(?:ый|ий|ой|ого|его|ому|ему|ом|ем|ым|им)"
        private const val OBLAST="област(?:ь|и|ью)|обл\\.?"
        private const val KRAI="кра(?:й|я|ю|ем|е)"
        private const val AUTONOMOUS="автономн(?:ая|ой|ую|ый|ого|ом|ым)"
        private const val OKRUG="округ(?:а|у|ом|е)?"
        private val oblastPhrase=Regex("(?iu)(?<!\\S)($REGION_FEM)(?:\\s+$AUTONOMOUS)?\\s+(?:$OBLAST)(?=\\s|$)")
        private val kraiPhrase=Regex("(?iu)(?<!\\S)($REGION_MASC)\\s+(?:$KRAI)(?=\\s|$)")
        private val okrugPhrase=Regex("(?iu)(?<!\\S)($REGION_MASC)\\s+$AUTONOMOUS\\s+(?:$OKRUG)(?=\\s|$)")
        private val regionPatterns=listOf(oblastPhrase,kraiPhrase,okrugPhrase)
        private val russiaPhrase=Regex("(?iu)(?<!\\S)(?:россия|россии|россию|российская федерация|российской федерации|рф)(?=\\s|$)")
        private val cityPrefix=Regex("(?iu)^(?:г\\.\\s*|г\\s+|(?:город|городе|города)\\s+)")
        private val preposition=Regex("(?iu)^(?:в|во)\\s+|\\s+(?:в|во)$")
        private val aliases=mapOf(
            "москве" to "Москва","москвы" to "Москва","москву" to "Москва","москва" to "Москва","moscow" to "Москва",
            "санкт-петербурге" to "Санкт-Петербург","санкт-петербурга" to "Санкт-Петербург","петербурге" to "Санкт-Петербург","saint petersburg" to "Санкт-Петербург","st. petersburg" to "Санкт-Петербург","st petersburg" to "Санкт-Петербург","питере" to "Санкт-Петербург","питер" to "Санкт-Петербург",
            "бузулук" to "Бузулук","бузулуке" to "Бузулук","бузулука" to "Бузулук","buzuluk" to "Бузулук","оренбурге" to "Оренбург","оренбурга" to "Оренбург","екатеринбурге" to "Екатеринбург","самаре" to "Самара","самары" to "Самара",
            "казани" to "Казань","уфе" to "Уфа","сочи" to "Сочи","новосибирске" to "Новосибирск","краснодаре" to "Краснодар","красноярске" to "Красноярск","владивостоке" to "Владивосток","минске" to "Минск",
            "лондоне" to "Лондон","london" to "Лондон","париже" to "Париж","paris" to "Париж","берлине" to "Берлин","шанхае" to "Шанхай","пекине" to "Пекин","нью-йорке" to "Нью-Йорк","токио" to "Токио"
        )
        fun normalized(s:String)=s.trim().replace(Regex("\\s+")," ").lowercase(Locale.ROOT).replace('ё','е')
        fun cityName(raw:String):String? {
            val city=raw.trim().replace(cityPrefix,"").trim()
            if(city.length !in 2..70||!cityShape.matches(city)||badCityWords.containsMatchIn(city)||noWeb.containsMatchIn(city)||scheduleWords.containsMatchIn(city))return null
            return aliases[normalized(city)] ?: city
        }
        /** The provider may return the English/native form when a localized
         * name is unavailable. Compare only the explicitly known aliases. */
        fun placeNameKey(raw:String)=normalized(aliases[normalized(raw)]?:raw)
        /** Equivalent oblique Russian region labels compare locally, including
         * common abbreviations. City names and unrelated district tags never
         * use this morphological match. */
        fun regionQualificationKey(raw:String):String? {
            val value=normalized(raw)
            // Some GeoNames records may retain their alternate English label
            // even when geocoding uses language=ru; this exact equivalence is
            // safe for the reported Orenburg region (not arbitrary transliteration).
            if(value in setOf("orenburg oblast","orenburgskaya oblast","orenburg region"))return "region:0:false:оренбургск"
            for((i,pattern) in regionPatterns.withIndex()){
                val match=pattern.matchEntire(value)?:continue
                val stem=match.groupValues[1].replace(Regex(if(i==0)"(?:ая|яя|ой|ей|ую|юю|ою|ею)$" else "(?:ый|ий|ой|ого|его|ому|ему|ом|ем|ым|им)$"),"")
                val autonomous=i==0&&value.contains(Regex("\\s+автономн"))
                return "region:$i:$autonomous:$stem"
            }
            return null
        }
        private data class PlacePart(val text:String,val isQualifier:Boolean)
        private fun placeTokens(segment:String):List<PlacePart>? {
            val regions=regionPatterns.flatMap{it.findAll(segment).toList()}.distinctBy{it.range}
            if(regions.size>1)return null
            val countries=russiaPhrase.findAll(segment).toList()
            if(countries.size>1)return null
            val fixed=(regions.map{it to it.value}+countries.map{it to "Россия"}).sortedBy{it.first.range.first}
            if(fixed.isEmpty())return listOf(PlacePart(segment,false))
            val out=ArrayList<PlacePart>();var cursor=0
            fun addRest(raw:String){
                val rest=raw.trim().replace(preposition,"").trim()
                if(rest.isNotBlank()&&normalized(rest) !in setOf("в","во"))out.add(PlacePart(rest,false))
            }
            for((match,label) in fixed){
                if(match.range.first<cursor)return null
                addRest(segment.substring(cursor,match.range.first));out.add(PlacePart(label,true));cursor=match.range.last+1
            }
            addRest(segment.substring(cursor))
            // Text on both sides of the administrative marker is not a single
            // unambiguous city, e.g. «Бузулук Оренбургская область Самара».
            if(out.count{!it.isQualifier}>1)return null
            return out
        }
        fun cityParts(raw:String):Pair<String,List<String>>? {
            if(raw.length !in 2..300||raw.any{it.isISOControl()||it in "\"«»`“”"})return null
            val parts=raw.split(',').map{it.trim().replace(Regex("\\s+")," ")}
            if(parts.size !in 1..4||parts.any{it.isBlank()})return null
            val parsed=parts.flatMap{placeTokens(it)?:return null}
            val cityIndex=parsed.indexOfFirst{!it.isQualifier}
            if(cityIndex<0||parsed.size>4)return null
            val city=cityName(parsed[cityIndex].text)?:return null
            val qualifiers=parsed.filterIndexed{i,_->i!=cityIndex}.map{it.text}
            if(qualifiers.count{regionQualificationKey(it)!=null}>1)return null
            if(qualifiers.any{it.length !in 2..70||!cityShape.matches(it)||badCityWords.containsMatchIn(it)||noWeb.containsMatchIn(it)||scheduleWords.containsMatchIn(it)})return null
            return city to qualifiers
        }
        private fun scheduleText(raw:String):String? {
            if(raw.length !in 3..180||raw.any{it.isISOControl()||it in "\"«»`“”"}||noWeb.containsMatchIn(raw)||noSchedule.containsMatchIn(raw))return null
            val clean=raw.trim().trimEnd('?','!','.').replace(Regex("\\s+")," ")
            if(!weatherWords.containsMatchIn(clean))return null
            if(schedulePrefixedAction.containsMatchIn(clean))return clean
            if(scheduleAction.containsMatchIn(clean)&&(scheduleWords.containsMatchIn(clean)||nonDaily.containsMatchIn(clean)))return clean
            val short=scheduleShort.matchEntire(clean)?:return null
            val city=short.groups[1]?.value
            return clean.takeIf{city==null||cityParts(city)!=null}
        }
        fun isScheduleRequest(raw:String):Boolean= WeatherRecurrence.parse(raw)!=null || scheduleText(raw)!=null
        fun schedulePrefill(raw:String):WeatherSchedulePrefill? {
            WeatherRecurrence.parse(raw)?.let{return it.prefill}
            val clean=scheduleText(raw)?:return null
            if(nonDaily.containsMatchIn(clean))return null
            val times=clockTime.findAll(clean).toList()
            if(times.size>1||clockMention.findAll(clean).count()!=times.size)return null
            val time=times.singleOrNull()
            var hour=time?.groupValues?.getOrNull(1)?.toIntOrNull()
            val minute=time?.groupValues?.getOrNull(2)?.toIntOrNull()?:if(hour!=null)0 else null
            val part=time?.groupValues?.getOrNull(3)?.lowercase(Locale.ROOT).orEmpty()
            if(hour!=null){
                if(part.isNotBlank()&&hour !in 1..12)return null
                if(part in setOf("вечера","дня","pm")&&hour in 1..11)hour+=12
                if(part in setOf("утра","ночи","am")&&hour==12)hour=0
                if(hour !in 0..23||minute==null||minute !in 0..59)return null
            }
            val weather=Regex("(?iu)(?:^|\\s)(?:прогноз(?: погоды)?|погод[а-я]*|weather forecast|weather|forecast)(?=\\s|[,.;!?]|$)").find(clean)
            val city=weather?.let{match->
                var text=clean.substring(match.range.last+1).trimStart(' ',',')
                scheduleWords.find(text)?.let{text=text.substring(0,it.range.first).trim()}
                clockMention.find(text)?.let{text=text.substring(0,it.range.first).trim()}
                text=text.replace(Regex("(?iu)^(?:в|во|для|in|for)\\s+"),"").trim().trimEnd(',')
                if(text.isBlank())null else {
                    val (name,qualifiers)=cityParts(text)?:return null
                    (listOf(name)+qualifiers).joinToString(", ")
                }
            }
            return WeatherSchedulePrefill(city,hour,minute?.takeIf{hour!=null})
        }
        private fun normalizeShortWeather(raw:String):String {
            // A repeat is a new, one-shot forecast only when this very message
            // names its place. Do not recover a city from old conversation or
            // interpret "ещё раз" as a recurring schedule.
            val repeat=Regex("""(?iu)^ещ[её]\s+раз(?:\s*,\s*|\s+)""")
            val text=raw.replace(repeat,"").replace(
                Regex("""(?iu)(?:\s*,\s*|\s+)(?:скажи|подскажи|покажи|расскажи)(?:\s+мне)?$"""),"")
            val placeFirst=Regex("""(?iu)^(?:в|во)\s+(.+?)\s*,?\s+(?:(?:какая|какая же)\s+)?(?:погод[ау]|прогноз(?: погоды)?)(?:\s+(?:сейчас|сегодня))?$""").matchEntire(text)
            // Canonicalize city-first phrasing, but run the same city/region,
            // multiple-city and future-date checks below; do not guess a city.
            if(placeFirst!=null)return "Погода в ${placeFirst.groupValues[1].trim()}"
            val standard=ru.matchEntire(text)?:en.matchEntire(text)
            if(standard!=null)return if(text==raw||!standard.groups[1]?.value.isNullOrBlank())text else raw
            val short=Regex("""(?iu)^(?:(?:скажи(?: мне)?|подскажи(?: мне)?|покажи(?: мне)?|узнай|проверь|найди)\s+)?(?:(?:какая|какая же|какую)\s+)?(?:погод[ау]|прогноз(?: погоды)?)[ ,]+(.+)$""").matchEntire(text)?:return raw
            val city=short.groupValues[1].trimStart(',',' ')
            return if(cityParts(city)!=null)"Погода в $city" else raw
        }
        /** Caller must verify this is a reply to this chat's actual local weather clarification. */
        fun followup(raw:String):WeatherIntent?{
            if(raw.length !in 2..180||raw.contains('\n')||raw.contains('\r')||noWeb.containsMatchIn(raw)||scheduleWords.containsMatchIn(raw)||later.containsMatchIn(raw))return null
            if(Regex("(?iu)^(?:спасибо(?: большое)?|пожалуйста|ладно|не надо|отмена|забудь|не хочу|нет|да|ок|окей|хорошо|привет|до свидания|понимаю|ясно|потом|неважно|сегодня|сейчас|позже|thanks|thank you|hello|hi|bye|cancel|no|yes|okay|ok|later)[.!?]*$").matches(raw.trim()))return null
            val parts=cityParts(raw.trim().trimEnd('?','!','.'))?:return null
            return WeatherIntent(parts.first,qualifiers=parts.second)
        }
        fun parse(raw:String):WeatherIntent? {
            if(raw.length !in 3..180||raw.contains('\n')||raw.contains('\r')||noWeb.containsMatchIn(raw))return null
            var clean=raw.trim().trimEnd('?','!','.').replace(Regex("\\s+")," ").replace(Regex("(?i)^(скажи|подскажи|покажи),\\s*"),"$1 ").let { it.replace(Regex("(?i),?\\s+пожалуйста$"),"") }
            if(clean.contains('"')||clean.contains('«')||clean.contains('»'))return null
            val futureVerb=Regex("(?iu)^(?:какая )?погода будет(?=\\s|$)").containsMatchIn(clean)
            clean=clean.replace(Regex("(?iu)^(?:какая )?на улице погода(?=\\s|$)"),"погода")
                .replace(Regex("(?iu)^сколько градусов(?: на улице)?(?=\\s|$)"),"погода")
                .replace(Regex("(?iu)^температура воздуха(?=\\s|$)"),"погода")
                .replace(Regex("(?iu)^как (?:там )?погода(?=\\s|$)"),"погода")
                .replace(Regex("(?iu)^что (?:там )?с погодой(?=\\s|$)"),"погода")
                .replace(Regex("(?iu)^как там с погодой(?=\\s|$)"),"погода")
                .replace(Regex("(?iu)^(?:какая )?погода будет(?=\\s|$)"),"погода")
            if(isScheduleRequest(raw)){
                if(schedulePrefill(raw)==null)return WeatherIntent(null,"Настраивается один прогноз: один город, день недели или ежедневно и время. Например: «Присылай погоду в Москве по воскресеньям в 07:30».")
                return WeatherIntent(null,"Для регулярного прогноза нужно подтвердить город и время. Открой настройку этого прогноза и подтверди выбранный город и время. Для разовой проверки напиши «Погода в Москве».")
            }
            // A direct future forecast is not current weather. Do not fetch today's data as tomorrow's.
            val future=later.find(clean)
            if(future!=null){
                val rest=normalizeShortWeather(clean.removeRange(future.range).trim().replace(Regex("\\s+")," "))
                if(ru.matches(rest)||en.matches(rest))return WeatherIntent(null,"Сейчас встроенный инструмент показывает текущую погоду и прогноз на сегодня. Прогноз на другие даты пока не поддерживается.")
                return null
            }
            if(futureVerb&&ru.matches(clean))return WeatherIntent(null,"Уточни дату прогноза. Сейчас встроенный инструмент показывает текущую погоду и прогноз на сегодня.")
            val genericTail=Regex("(?iu)\\s+(?:у меня|здесь|рядом|в мо[её]м городе|here|near me|in my city)$").find(clean)
            if(genericTail!=null){val rest=clean.removeRange(genericTail.range).trim();if(ru.matches(rest)||en.matches(rest))return WeatherIntent(null)}
            clean=normalizeShortWeather(clean)
            val match=ru.matchEntire(clean)?:en.matchEntire(clean)?:return null
            val city=match.groups[1]?.value?.trim().orEmpty()
            if(city.isBlank()||generic.matches(city))return WeatherIntent(null)
            if(Regex("(?iu)\\s+(?:и|или|and|or)\\s+").containsMatchIn(city)){
                val parts=city.split(Regex("(?iu)\\s+(?:и|или|and|or)\\s+"))
                if(parts.size in 2..3&&parts.all{cityParts(it)!=null})return WeatherIntent(null,"Встроенный прогноз проверяет один город за запрос. Укажи один город.")
                return null
            }
            val parts=cityParts(city)?:return null
            return WeatherIntent(parts.first,qualifiers=parts.second)
        }
    }
}
