package dev.lumen.chat

/** Small deterministic direct-tool router. Only complete, supported requests match.
 * No model intent-classification call, arbitrary evaluation or automatic broad web search. */
internal sealed class DirectToolIntent {
    data class Weather(val intent:WeatherIntent):DirectToolIntent()
    data class Calculate(val expression:String):DirectToolIntent()
    data class CalculateSequence(val request:CalculatorSequence.Request):DirectToolIntent()
    data class Route(val intent:RouteIntent):DirectToolIntent()
    companion object {
        /** Only an immediately preceding actual local weather clarification may
         * interpret a bare city as a continuation. Do not infer this from model text. */
        fun parse(messages:List<ChatMessage>):DirectToolIntent? {
            val latest=messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()}?:return null
            val priorAssistant=messages.getOrNull(messages.lastIndex-1)?.takeIf{it.role=="assistant"}
            val priorUser=messages.getOrNull(messages.lastIndex-2)?.takeIf{priorAssistant!=null&&it.role=="user"&&it.attachments.isEmpty()}
            val exactValue=validatedCalculatorChatValue(priorAssistant?.calculatorValue)
            CalculatorSequence.resolve(latest.text,priorUser?.text,exactValue)?.let{
                if(it!=CalculatorSequence.Request.Clarify||!CalculatorModelPlan.shouldPlan(latest.text))return CalculateSequence(it)
            }
            parse(latest.text)?.let{return it}
            if(messages.size<3||CalculatorIntent.toolsForbidden(latest.text))return null
            val prior=messages[messages.size-2]
            val antecedent=messages[messages.size-3]
            if(prior.role!="assistant"||(prior.answerPassport!=null&&!prior.awaitingWeatherCity)||prior.attachments.isNotEmpty()||
                prior.weatherCard!=null||prior.routeCard!=null||prior.hasGeneratedChatArtifacts()||prior.awaitingArtifactFormat!=null||prior.awaitingArtifactFormats.isNotEmpty()||prior.calculatorValue!=null||
                prior.webSources.isNotEmpty()||prior.researchPlan.isNotBlank()||
                antecedent.role!="user"||antecedent.attachments.isNotEmpty())return null
            val explicit=WeatherIntent.parse(antecedent.text)
            val trusted=if(prior.awaitingWeatherCity){
                // Typed metadata introduced in 1.0.2. A second clarification may
                // immediately follow a previous bare-city continuation.
                explicit?.unsupportedReason==null&&(explicit!=null||WeatherIntent.followup(weatherFollowupText(antecedent.text))!=null||prior.answerPassport!=null)
            }else{
                // One-time compatibility for app-owned 1.0.1 local tool answers.
                // Exact historical progress metadata AND exact textual grammar are
                // required. A model's prose alone never establishes this state.
                explicit!=null&&explicit.unsupportedReason==null&&legacyWeatherClarification(prior,explicit)
            }
            if(!trusted)return null
            return WeatherIntent.followup(weatherFollowupText(latest.text))?.let{Weather(it)}
        }
        private fun weatherFollowupText(raw:String):String {
            var v=raw.trim()
            val quote=Regex("(?iu)^Цитата из сообщения:\\r?\\n> ([^\\r\\n]+)$").matchEntire(v)
            if(quote!=null)v=quote.groupValues[1].trim()
            return if(v.length>=2&&(v.first() to v.last()) in setOf('«' to '»','"' to '"','“' to '”'))v.substring(1,v.length-1).trim()else v
        }
        private fun legacyWeatherClarification(prior:ChatMessage,intent:WeatherIntent):Boolean {
            val progress=prior.generationProgress
            val labels=progress.map{it.label}
            val base=listOf("Проверяю состояние чата","Выполняю запрос к инструменту")
            val missing=base+"Сохраняю ответ"
            val searched=base+listOf("Ищу город в Open-Meteo…","Сохраняю ответ")
            if(progress.any{it.at<=0L}||progress.zipWithNext().any{(a,b)->a.at>b.at})return false
            val raw=prior.text
            if(raw.length !in 1..3500)return false
            val query=intent.cityQuery
            if(query==null)return labels==missing&&raw=="Для какого города нужен прогноз? Напиши, например: «Погода в Москве»."
            if(labels!=searched)return false
            if(raw=="Не нашёл город «$query» с указанными параметрами. Уточни название города и регион.")return true
            val lines=raw.split('\n')
            if(lines.size !in 2..9)return false
            val places=lines.drop(1).map{line->
                if(!line.startsWith("• "))return false
                val value=line.removePrefix("• ")
                if(value.length !in 2..405||value.trim()!=value||
                    !Regex("^[\\p{L}\\p{M}\\p{N} .,'’()&–—-]+$").matches(value))return false
                value
            }
            return when(lines.first()){
                "Найдено несколько городов. Ответь следующим запросом «Погода в город, регион, страна» с данными одного варианта:" ->
                    places.size in 2..8 && places.all{WeatherIntent.normalized(it.substringBefore(','))==WeatherIntent.normalized(query)}
                "Уточни город, например «Погода в город, регион, страна»:" -> places.size in 2..8
                else -> places.size==1&&lines.first()=="Найден похожий город. Напиши его точное название, например «Погода в ${places.single()}»:"
            }
        }
        fun parse(raw:String):DirectToolIntent? {
            if(CalculatorIntent.toolsForbidden(raw))return null
            WeatherIntent.parse(raw)?.let{return Weather(it)}
            CalculatorSequence.parse(raw)?.let{
                if(it!=CalculatorSequence.Request.Clarify||!CalculatorModelPlan.shouldPlan(raw))return CalculateSequence(it)
            }
            CalculatorIntent.parse(raw)?.let{return Calculate(it)}
            RouteIntent.parse(raw)?.let{return Route(it)}
            if(CalculatorModelPlan.explicit(raw)&&!CalculatorModelPlan.shouldPlan(raw))
                return CalculateSequence(CalculatorSequence.Request.Clarify)
            return null
        }
    }
}


/** An explicit, complete user instruction to search the public web. No inference
 * from general questions; only the extracted search terms leave the app.
 * Private-looking data or a prohibition produce a local failure, not a search. */
internal data class ExplicitWebIntent(val query:String?,val failure:String?=null) {
    companion object {
        private val opener=Regex("""(?iu)^(?:(?:пожалуйста|please)\s*[, ]\s*)?(?:(?:найди|поищи|проверь|посмотри|узнай|поищи-ка|почитай)\s+(?:в\s+интернете|в\s+сети|в\s+вебе)|(?:погугли|загугли)|search\s+(?:the\s+)?(?:web|internet)(?:\s+for)?|look\s+up\s+online)(?=\s|[:,]|$)\s*[:,]?\s*""")
        private val suffix=Regex("""(?iu)^(?:(?:пожалуйста|please)\s*[, ]\s*)?(?:(?:найди|поищи|проверь|посмотри|узнай|почитай)\s+|look\s+up\s+)([^\r\n`«»“”]{1,1000}?)\s+(?:в\s+интернете|в\s+сети|в\s+вебе|online)\s*[.!?]?$""")
        private val privateData=Regex("""(?iu)(?:[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}|\b(?:sk|tvly|gsk|ghp|hf|rk|github_pat)[-_][A-Z0-9_-]{8,}|\bbearer\s+\S+|(?:api[_ -]?key|access[_ -]?token|password|passwd|secret|пароль|токен|ключ\s+api)\s*[:=]\s*\S+|(?<!\d)(?:\+?\d[ .()-]?){10,15}(?!\d)|(?<![\p{L}\p{M}\p{N}_])(?:паспорт\p{L}*|снилс|инн|номер\s+(?:карты|телефона)|мой\s+адрес|мои\s+данные|мой\s+телефон|my\s+(?:address|phone|password|card))(?![\p{L}\p{M}\p{N}_]))""")
        private val unsafe=Regex("""[\p{Cc}\p{Cf}]|(?i:https?://|\b(?:file|content|data|javascript):)""")
        fun parse(raw:String):ExplicitWebIntent? {
            val text=raw.trim()
            val m=opener.find(text)
            val q=if(m!=null)text.substring(m.range.last+1).trim()
                else suffix.matchEntire(text)?.groupValues?.get(1)?.trim()?:return null
            if(CalculatorIntent.toolsForbidden(text))
                return ExplicitWebIntent(null,"Вопрос запрещает использование инструментов или интернета. Поиск не запущен.")
            if(q.isBlank()||q.codePointCount(0,q.length)>1000)
                return ExplicitWebIntent(null,"Укажи публичный поисковый запрос длиной до 1000 символов.")
            if(unsafe.containsMatchIn(q)||privateData.containsMatchIn(q))
                return ExplicitWebIntent(null,"Автоматический поиск не отправляет похожие на личные данные, секреты, адреса ссылок или скрытые символы. Уточни публичный запрос.")
            return ExplicitWebIntent(q)
        }
    }
}

/** The sole model-assisted calculator route: the user explicitly requests a
 * calculator and gives substantive arithmetic that the local parser could not
 * extract. No attachment/history/model answer is ever executed as a command. */
internal sealed class CalculatorPlanReply {
    data class Expression(val value:String):CalculatorPlanReply()
    data class Question(val text:String):CalculatorPlanReply()
    data object Invalid:CalculatorPlanReply()
}
internal object CalculatorModelPlan {
    const val MAX_RESPONSE_CHARS=8192
    const val SYSTEM="Extract exactly one arithmetic expression for the user's explicit calculator request. Return ONLY a strict JSON object with one field: {\"expression\":\"(25/7)*5\"}. Use only numbers, decimal/scientific notation, + - * / ^ and parentheses; no code, functions, variables, paths or tool calls. Do not calculate or claim a result. If the task is ambiguous, unsupported, or would require dropping a requested rounding or operation, return ONLY {\"question\":\"One concise clarification in the user's language?\"}. The app validates and computes the expression locally."
    private val noun=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:калькулятор\p{L}*|calculator)(?![\p{L}\p{M}\p{N}_])""")
    private val action=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:использу\p{L}*|воспользу\p{L}*|проверь|проверить|посчитай|вычисли|рассчитай|реши|use|check|calculate|compute|evaluate)(?![\p{L}\p{M}\p{N}_])""")
    private val math=Regex("""(?iu)[+*/×÷^=−%]|(?<![\p{L}\p{M}\p{N}_])(?:минус|плюс|раздел\p{L}*|делени\p{L}*|дел[её]н\p{L}*|подел\p{L}*|умнож\p{L}*|произведен\p{L}*|сумм\p{L}*|разност\p{L}*|частн\p{L}*|процент\p{L}*|степен\p{L}*|дроб\p{L}*|divide|divided|multiply|minus|plus|percent|sum|product|quotient|power|fraction)(?![\p{L}\p{M}\p{N}_])""")
    private val sequence=Regex("""(?iu)(?:округл\p{L}*|после\s+этого|потом|затем|последовательно|round\p{L}*|then|next\s+step|afterwards)""")
    private val requestStart=Regex("""(?iu)^\s*(?:(?:пожалуйста|please)\s*[,]?\s*)?(?:использу\p{L}*|воспользу\p{L}*|проверь|проверить|посчитай|вычисли|рассчитай|реши|найди|сколько\s+будет|чему\s+равно|use|check|calculate|compute|evaluate|how\s+much)(?![\p{L}\p{M}\p{N}_])""")
    private val mixed=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:код\p{L}*|программ\p{L}*|скрипт\p{L}*|файл\p{L}*|документ\p{L}*|сайт\p{L}*|напиш\p{L}*|созда\p{L}*|перевед\p{L}*|объясн\p{L}*|python|javascript|bash|shell|code|program\p{L}*|script\p{L}*|file\p{L}*|document\p{L}*|website|write|create|translate|explain|докаж\p{L}*|расскаж\p{L}*|погод\p{L}*|прогноз\p{L}*|маршрут\p{L}*|новост\p{L}*|отправ\p{L}*|пошл\p{L}*|поиск\p{L}*|prove|tell|function|send|weather|route|story|news|search|browse)(?![\p{L}\p{M}\p{N}_])|https?://""")
    private val naturalStart=Regex("""(?iu)^\s*(?:(?:пожалуйста|please)\s*[,]?\s*)?(?:(?:можешь|можете|can\s+you|could\s+you)\s+)?(?:посчитай(?:те)?|посчитать|вычисли(?:те)?|вычислить|рассчитай(?:те)?|рассчитать|сколько\s+будет|чему\s+равно|calculate|compute|evaluate|how\s+much)(?![\p{L}\p{M}\p{N}_])""")
    // A reference to other messages needs the normal chat context; do not
    // misclassify it as an isolated, fully self-contained numeric question.
    private val contextual=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:предыдущ\p{L}*|прошл\p{L}*\s+(?:ответ|расч[её]т)|из\s+ответа|из\s+чата|выше|ниже|этот\s+результат|его\s+результат|previous|earlier|above|below|last\s+answer)(?![\p{L}\p{M}\p{N}_])""")
    private fun standalone(raw:String):Boolean=raw.length in 3..1200&&raw.none{it.isISOControl()||it in "`\"«»“”"}&&
        !CalculatorIntent.toolsForbidden(raw)&&!mixed.containsMatchIn(raw)&&!contextual.containsMatchIn(raw)
    fun explicit(raw:String):Boolean=standalone(raw)&&noun.containsMatchIn(raw)&&
        requestStart.containsMatchIn(raw)&&action.containsMatchIn(raw)
    // Explicit natural maths does not require the word "calculator". The
    // local full-expression parser is still tried first; the one bounded model
    // tool loop is only used for remaining substantive arithmetic requests.
    private val spokenNumber=Regex("""(?iu)(?<![\p{L}\p{M}\p{N}_])(?:ноль|нуль|один|одна|два|две|три|четыре|пять|шесть|семь|восемь|девять|десять|\p{L}+надцать|двадцать|тридцать|сорок|пятьдесят|шестьдесят|семьдесят|восемьдесят|девяносто|сто|двести|тысяч\p{L}*|миллион\p{L}*|zero|one|two|three|four|five|six|seven|eight|nine|ten|twenty|thirty|hundred|thousand|million)(?![\p{L}\p{M}\p{N}_])""")
    fun shouldPlan(raw:String):Boolean=(explicit(raw)||(standalone(raw)&&naturalStart.containsMatchIn(raw)))&&
        (raw.any{it in '0'..'9'}||spokenNumber.containsMatchIn(raw))&&math.containsMatchIn(raw)&&!sequence.containsMatchIn(raw)

    // Strict exactly-one-property JSON, unique by construction; bounded before parsing.
    private val envelope=Regex("""^\s*\{\s*"(expression|question)"\s*:\s*("(?:[^"\\\u0000-\u001f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*")\s*\}\s*$""")
    fun parse(raw:String):CalculatorPlanReply{
        if(raw.length>MAX_RESPONSE_CHARS)return CalculatorPlanReply.Invalid
        val match=runCatching{envelope.matchEntire(raw)}.getOrNull()?:return CalculatorPlanReply.Invalid
        val key=match.groupValues[1]
        val value=runCatching{org.json.JSONObject(raw).opt(key) as? String}.getOrNull()?.trim()?:return CalculatorPlanReply.Invalid
        if(!validChatArtifactSource(value))return CalculatorPlanReply.Invalid
        if(key=="expression"){
            if(value.length>512||value.toByteArray(Charsets.UTF_8).size>4096)return CalculatorPlanReply.Invalid
            // Revalidate all syntax with the same full-expression arithmetic router.
            val safe=CalculatorIntent.parse("посчитай $value")
            return if(safe==value)CalculatorPlanReply.Expression(value)else CalculatorPlanReply.Invalid
        }
        if(value.length !in 3..400||value.any{it in "<>{}"}||value.contains("://")||!value.endsWith('?'))
            return CalculatorPlanReply.Invalid
        return CalculatorPlanReply.Question(value)
    }
}

/** Side-effect commands from a new, explicit user turn in the one permanent
 * Agent only. They are never inferred from assistant output, files or history. */
internal sealed class AgentActionIntent {
    data class Remember(val text:String):AgentActionIntent()
    data object ListMemory:AgentActionIntent()
    data object ListSchedule:AgentActionIntent()
    data object ListWeather:AgentActionIntent()
    data object CancelWeather:AgentActionIntent()
    data class ScheduleWeather(val prefill:WeatherSchedulePrefill?,val replace:Boolean=false,val currentWeather:Boolean=false,val confirmedCityId:Long?=null):AgentActionIntent()

    companion object {
        private val remember=Regex("""(?ius)^\s*(?:пожалуйста[, ]+)?(?:запомни|сохрани в памяти|remember)\s*(?::\s*|,\s*что\s+|\s+that\s+)(.*?)\s*$""")
        private val memoryList=Regex("""(?iu)^(?:что ты запомнил(?:а)?|что ты помнишь обо мне|(?:покажи|перечисли) (?:мою память|заметки (?:агента|agent)|сохран[её]нные заметки)|список (?:моих |сохран[её]нных )?заметок|show (?:my )?saved notes|list memory)$""")
        private val scheduleList=Regex("""(?iu)^(?:(?:покажи|перечисли) (?:мо[её] |все )?(?:расписание|запланированные задачи)|(?:какие|что) у меня (?:запланировано|запланированные задачи)|(?:мо[её] )?расписание агента|list scheduled tasks|show (?:my )?schedule)$""")
        private val weatherList=Regex("""(?iu)^(?:(?:покажи|проверь|скажи) (?:мой |мо[её] )?(?:расписание прогноза(?: погоды)?|ежедневный прогноз(?: погоды)?|расписание погоды)|(?:когда|во сколько) (?:ты )?присылаешь (?:мне )?(?:погоду|прогноз(?: погоды)?)|show weather schedule|list weather schedule)$""")
        private val weatherCancel=Regex("""(?iu)^(?:(?:отмени|отключи|удали|выключи|прекрати) (?:мой |мою |мне )?(?:(?:ежедневн|регулярн)(?:ый|ую) (?:прогноз(?: погоды)?|сводку погоды|погоду)|(?:рассылку|расписание|напоминания) (?:о )?(?:погоды|погоде|прогноза(?: погоды)?)|ежедневные (?:напоминания|уведомления) о погоде)|(?:больше )?не присылай(?: мне)? (?:ежедневно |каждый день )?(?:погоду|прогноз(?: погоды)?)(?: ежедневно| каждый день)?|cancel (?:the )?(?:daily weather|weather schedule)|stop (?:sending )?daily weather)$""")
        private const val ACTION="(?:присылай(?: мне)?|присылайте(?: мне)?|отправляй(?: мне)?|напоминай(?: мне)?|настрой(?: мне)?|установи(?: мне)?|включи(?: мне)?|замени(?: мне)?|перенеси(?: мне)?|send me|remind me|set up|schedule|replace)"
        private const val DAILY="(?:каждый день|каждое утро|каждый вечер|ежедневно|every day|every morning|every evening|daily)"
        private const val CLOCK="(?:(?:в|at)\\s+\\d{1,2}(?::\\d{2})?(?:\\s+(?:утра|вечера|дня|ночи|am|pm))?)"
        private const val WEATHER="(?:(?:ежедневный|daily)\\s+)?(?:погод(?:а|у)|прогноз(?: погоды)?|weather(?: forecast)?|forecast)"
        private const val PLACE="(?:\\s+(?:(?:в|во|для|in|for)\\s+)?(.{2,130}?))?"
        private val patterns=listOf(
            Regex("(?iu)^($ACTION)\\s+$WEATHER$PLACE\\s+$DAILY\\s+($CLOCK)$"),
            Regex("(?iu)^($ACTION)\\s+$DAILY\\s+($CLOCK)\\s+$WEATHER$PLACE$"),
            Regex("(?iu)^($ACTION)\\s+$DAILY\\s+$WEATHER$PLACE\\s+($CLOCK)$"),
            Regex("(?iu)^$DAILY\\s+($CLOCK)[ ,]+($ACTION)\\s+$WEATHER$PLACE$"),
            Regex("(?iu)^($ACTION)\\s+(?:ежедневный|daily)\\s+(?:прогноз(?: погоды)?|weather(?: forecast)?|forecast)$PLACE\\s+($CLOCK)$"),
            Regex("(?iu)^$WEATHER$PLACE\\s+$DAILY\\s+($CLOCK)$")
        )
        private val clockValue=Regex("""(?iu)^(?:в|at)\s+(\d{1,2})(?::(\d{2}))?(?:\s+(утра|вечера|дня|ночи|am|pm))?$""")
        private fun prefill(place:String?,clock:String?):WeatherSchedulePrefill? {
            val m=clockValue.matchEntire(clock.orEmpty())?:return null
            var hour=m.groupValues[1].toIntOrNull()?:return null
            val minute=m.groups[2]?.value?.toIntOrNull()?:0
            val suffix=m.groups[3]?.value?.lowercase(java.util.Locale.ROOT).orEmpty()
            if(suffix.isNotEmpty()){
                if(hour !in 1..12)return null
                if(suffix in setOf("вечера","дня","pm")&&hour in 1..11)hour+=12
                if(suffix in setOf("утра","ночи","am")&&hour==12)hour=0
            }
            if(hour !in 0..23||minute !in 0..59)return null
            // Explicitly named location only. No raw user instructions, time,
            // previous context or private attachment is ever sent to geocode.
            val city=place?.trim()?.takeIf{it.isNotBlank()}?.let{
                val parts=WeatherIntent.cityParts(it)?:return null
                (listOf(parts.first)+parts.second).joinToString(", ")
            }
            return WeatherSchedulePrefill(city,hour,minute)
        }
        fun parse(raw:String):AgentActionIntent? {
            if(raw.length !in 2..2400)return null
            WeatherRecurrence.parse(raw)?.let{return ScheduleWeather(it.prefill,it.replace,it.now)}
            val (base,now)=WeatherRecurrence.splitNow(raw)
            if(now){val schedule=parse(base) as? ScheduleWeather; if(schedule?.prefill!=null)return schedule.copy(currentWeather=true)}
            remember.matchEntire(raw)?.let{return Remember(ChatRememberPolicy.canonical(it.groupValues[1].trim()))}
            ChatRememberPolicy.explicit(raw)?.let{return Remember(it)}
            if(raw.any{it.isISOControl()||it in "`\"«»“”"})return null
            val clean=raw.trim().trimEnd('!','?','.').replace(Regex("\\s+")," ")
                .replace(Regex("(?iu)^(?:пожалуйста|please)[ ,]+"),"")
            if(memoryList.matches(clean))return ListMemory
            if(scheduleList.matches(clean))return ListSchedule
            if(weatherList.matches(clean))return ListWeather
            if(weatherCancel.matches(clean))return CancelWeather
            if(CalculatorIntent.toolsForbidden(clean)||clean.length>180)return null
            for((i,pattern) in patterns.withIndex()){
                val m=pattern.matchEntire(clean)?:continue
                val g=m.groupValues
                val (action,place,clock)=when(i){
                    0,2,4->Triple(g[1],g[2],g[3])
                    1->Triple(g[1],g[3],g[2])
                    3->Triple(g[2],g[3],g[1])
                    else->Triple("",g[1],g[2])
                }
                val replace=action.lowercase(java.util.Locale.ROOT).let{it.startsWith("замени")||it.startsWith("перенеси")||it=="replace"}
                return ScheduleWeather(prefill(place,clock),replace)
            }
            // Existing recognized schedule requests without a complete exact
            // daily time remain a clarification, never silently a scheduled job.
            if(WeatherIntent.isScheduleRequest(clean))return ScheduleWeather(null)
            return null
        }
        fun resolve(thread:ChatThread,messages:List<ChatMessage>,consumeDraft:Boolean):AgentActionIntent?{
            if(!consumeDraft||thread.temporary)return null
            val latest=messages.lastOrNull()?.takeIf{it.role=="user"&&it.attachments.isEmpty()&&it.text==thread.draft.trim()}?:return null
            if(messages.dropLast(1)!=thread.messages)return null
            val parsed=parse(latest.text)?:if(isPermanentAgent(thread))WeatherScheduleFlow.followup(thread.messages,latest) else null
            parsed?:return null
            if(!isPermanentAgent(thread)&&parsed !is Remember&&parsed!=ListMemory)return null
            return when(parsed){
                is Remember->Remember(ChatRememberPolicy.resolve(parsed.text,thread.messages))
                is ScheduleWeather->WeatherScheduleFlow.withRecent(parsed,thread.messages)
                else->parsed
            }
        }
    }
}

/** Explicit durable notes are scoped to this conversation; a stored city can
 * disambiguate only an omitted/matching weather city, never replace a new place.
 * Contextual commands use actual card metadata and the user's own exact location
 * requests, NOT claims made by a language model. No model invocation is needed. */
internal object ChatRememberPolicy {
    const val CITY_PREFIX="Город по умолчанию для погоды: "
    private const val CITY_REFERENCE="город"
    private val request=Regex("""(?iu)^ *(?:пожалуйста[, ]+)?(?:запомни|сохрани в памяти|remember)(?:[ :,]+)([^
]+)$""")
    private val named=Regex("""(?iu)^(?:мой город|город(?: для погоды)?|my city|city)(?: *[:—-]+ *| +)(.+)$""")
    private val reference=Regex("""(?iu)^(?:город|мой город|этот город|город для погоды|city|my city|this city)[.!]?$""")
    private val genericReference=Regex("""(?iu)^(?:это|этот факт|это всё|то, что я сказал|то, что я сказала|this|that|it)[.!]?$""")
    private val question=Regex("""[?]""")
    fun explicit(raw:String):String? {
        if(raw.length !in 3..2400||raw.any{it.isISOControl()}||question.containsMatchIn(raw))return null
        val match=request.matchEntire(raw.trim())?:return null
        val text=match.groupValues[1].trim().removePrefix("что ").removePrefix("that ")
        if(text.isBlank())return null
        return canonical(text)
    }
    fun canonical(text:String):String {
        if(reference.matches(text.trim()))return CITY_REFERENCE
        val safe=text.trim()
        val candidate=named.matchEntire(safe)?.groupValues?.get(1)?:return safe
        val city=label(candidate.trimEnd('.','!'))?:return safe
        return CITY_PREFIX+city
    }
    private fun label(raw:String):String? {
        if(safePublicSearchText("weather $raw",1000)==null)return null
        val parts=WeatherIntent.cityParts(raw)?:return null
        // Explicit named city can be stored even without region; geocoding still
        // requires clarification if genuinely ambiguous.
        return (listOf(parts.first)+parts.second).joinToString(", ")
    }
    fun resolve(text:String,history:List<ChatMessage>):String {
        if(genericReference.matches(text.trim())){
            val last=history.lastOrNull{it.role=="user"&&it.attachments.isEmpty()}?:return ""
            // A plain contextual “remember this” can only persist exact previous
            // user text, and never an arbitrary model response/attachment.
            return last.text.takeIf{it.length<=AgentMemorySnapshot.MAX_ENTRY_CHARS&&
                it.isNotBlank()&&!it.contains('?')&&explicit(it)==null}?: ""
        }
        if(text!=CITY_REFERENCE)return text
        for(i in history.indices.reversed().take(12)){
            val msg=history[i]
            if(msg.role=="assistant"){
                val card=validatedWeatherCard(msg.weatherCard)?:continue
                label(card.location)?.let{return CITY_PREFIX+it}
            }else if(msg.role=="user"&&msg.attachments.isEmpty()){
                val intent=(DirectToolIntent.parse(history.take(i+1)) as? DirectToolIntent.Weather)?.intent
                    ?: WeatherIntent.followup(msg.text)?.takeIf{it.qualifiers.any{q->WeatherIntent.regionQualificationKey(q)!=null}}
                if(intent?.unsupportedReason==null&&intent?.cityQuery!=null&&intent.qualifiers.isNotEmpty()){
                    label((listOf(intent.cityQuery)+intent.qualifiers).joinToString(", "))?.let{return CITY_PREFIX+it}
                }
            }
        }
        // No real confirmed city in the current dialogue: clarify, don't pretend.
        return ""
    }
    fun rememberedCity(notes:String):Pair<String,List<String>>? {
        return notes.lineSequence().filter{it.startsWith(CITY_PREFIX)}.mapNotNull{line->
            label(line.removePrefix(CITY_PREFIX))?.let(WeatherIntent::cityParts)
        }.firstOrNull()
    }
    fun weather(intent:WeatherIntent,notes:String,apiKey:String=""):WeatherIntent {
        if(intent.unsupportedReason!=null||intent.qualifiers.isNotEmpty())return intent
        val place=rememberedCity(notes)?:return intent
        if(intent.cityQuery!=null&&WeatherIntent.placeNameKey(intent.cityQuery)!=WeatherIntent.placeNameKey(place.first))return intent
        if(safePublicSearchText("weather "+(listOf(place.first)+place.second).joinToString(", "),1000,apiKey)==null)return intent
        return intent.copy(cityQuery=place.first,qualifiers=place.second)
    }
    fun weatherFromHistory(intent:WeatherIntent,notes:String,history:List<ChatMessage>,apiKey:String=""):WeatherIntent {
        val saved=weather(intent,notes,apiKey)
        if(saved!=intent||intent.unsupportedReason!=null||intent.qualifiers.isNotEmpty()||rememberedCity(notes)!=null)return saved
        // Previous stable builds may have displayed an assistant promise but
        // not written the note. Use a real same-chat weather card, read-only,
        // never infer from the assistant's claim nor persist a historical turn.
        val last=history.asReversed().take(24).firstNotNullOfOrNull{msg->
            if(msg.role=="assistant")validatedWeatherCard(msg.weatherCard)?.location?.let(::label) else null
        }?:return intent
        return weather(intent,CITY_PREFIX+last,apiKey)
    }
    fun append(old:String,text:String):String? {
        if(text.isBlank()||!AgentMemorySnapshot.validText(text,AgentMemorySnapshot.MAX_ENTRY_CHARS))return null
        if(old.lineSequence().firstOrNull()==text||(!text.startsWith(CITY_PREFIX)&&old.split("\n\n").any{it==text}))return old
        val remaining=if(text.startsWith(CITY_PREFIX))
            old.replace(Regex("(?m)^"+Regex.escape(CITY_PREFIX)+"[^\r\n]+(?:\r?\n\r?\n|$)"),"")
            else old
        val result=if(remaining.isBlank())text else text+"\n\n"+remaining
        return result.takeIf{AgentMemorySnapshot.validText(it,AgentMemorySnapshot.MAX_LEGACY_CHARS)}
    }
}
