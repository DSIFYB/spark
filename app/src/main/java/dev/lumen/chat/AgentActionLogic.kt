package dev.lumen.chat

import java.util.Locale

/** Local commands have an explicit user-turn authorization and an actual result.
 * No model, hidden search, fresh location lookup on lists, or arbitrary evaluation. */
internal data class AgentActionResult(val text:String,val successful:Boolean=true,val resolvedCity:WeatherCity?=null,val weatherCard:WeatherChatCard?=null,
                                      val weatherScheduleChoices:List<WeatherScheduleChoice>?=null)

/** The pure action seam makes schedule resolution, permission handling and
 * actual durable mutation testable without Android or a live provider. */
internal object AgentActionLogic {
    internal val secret=Regex("""(?iu)\bbearer\s+\S+|\b(?:sk|tvly|gsk|ghp|hf|rk|github_pat)[-_][A-Z0-9_-]{8,}|(?:api[_ -]?key|access[_ -]?token|password|passwd|secret|пароль|токен|ключ\s+api)\s*[:=]\s*\S+""")
    fun time(hour:Int,minute:Int)=String.format(Locale.ROOT,"%02d:%02d",hour,minute)
    fun weatherLabel(value:WeatherSchedule)=value.city.label+" · "+WeatherRecurrence.label(value.weekdaysMask)+" в "+time(value.hour,value.minute)
    fun note(command:AgentActionIntent.Remember,old:AgentMemorySnapshot,id:String,now:Long,save:(AgentMemorySnapshot)->Boolean):AgentActionResult {
        val text=command.text
        if(text.isBlank()||!AgentMemorySnapshot.validText(text,AgentMemorySnapshot.MAX_ENTRY_CHARS))
            return AgentActionResult("Напиши после «Запомни:» заметку длиной до 2000 символов.",false)
        if(secret.containsMatchIn(text))return AgentActionResult("Заметка не сохранена: не помещай пароли, токены и API-ключи в память Agent.",false)
        if(old.entries.any{it.id==id&&it.text==text}||
            (!text.startsWith(ChatRememberPolicy.CITY_PREFIX)&&old.entries.any{it.text==text})||
            (text.startsWith(ChatRememberPolicy.CITY_PREFIX)&&old.entries.firstOrNull{it.text.startsWith(ChatRememberPolicy.CITY_PREFIX)}?.text==text))
            return AgentActionResult("Эта заметка уже сохранена в памяти Agent.")
        val kept=if(text.startsWith(ChatRememberPolicy.CITY_PREFIX))old.entries.filterNot{it.text.startsWith(ChatRememberPolicy.CITY_PREFIX)}else old.entries
        if(!validLocalId(id)||kept.size>=AgentMemorySnapshot.MAX_ENTRIES||
            kept.sumOf{it.text.length}+text.length>AgentMemorySnapshot.MAX_NEW_CHARS)
            return AgentActionResult("Не сохранил заметку: достигнут лимит памяти. Удали ненужную запись в памяти Agent.",false)
        val next=old.copy(entries=listOf(AgentMemoryEntry(id,text,now,now))+kept)
        return if(save(next))AgentActionResult("Сохранил заметку в памяти Agent.")
            else AgentActionResult("Заметки или подключение изменились. Не сохранил новую запись; повтори команду.",false)
    }
    fun memoryText(data:AgentMemorySnapshot):String {
        val count=data.entries.size
        val notes=data.entries.joinToString("\n\n"){ "• "+it.text }
        // Keep the durable older manual note intact, but do not overrun the
        // normal chat result bound or clip it invisibly.
        return if(count==0&&data.legacy.isBlank())"В памяти Agent пока нет сохранённых заметок."
        else buildString{
            append("Сохранённые заметки Agent ($count):")
            if(notes.isNotBlank())append("\n\n").append(notes)
            if(data.legacy.isNotBlank()){
                val available=(15000-length).coerceAtLeast(0)
                val old=data.legacy.take(available).let{if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1)else it}
                append("\n\nПрежняя ручная заметка:\n").append(old)
                if(old.length<data.legacy.length)append("\n\nПолный текст прежней заметки доступен в памяти Agent.")
            }
        }
    }
    fun weatherText(existing:WeatherSchedule?,pending:Boolean,notifications:Boolean):String {
        if(existing==null)return "Регулярный прогноз ещё не назначен."
        return "Расписание прогноза: "+weatherLabel(existing)+".\n"+
            (if(pending)"Запуск назначен Android. Возможна задержка." else "Android сейчас не подтверждает следующий запуск.")+
            (if(notifications)"" else "\nУведомления отключены Android; прогноз может остаться только в приложении.")
    }
    fun schedule(
        command:AgentActionIntent.ScheduleWeather,
        existing:WeatherSchedule?,pending:Boolean,selected:WeatherCity?,notifications:Boolean,
        search:(String)->List<WeatherCity>,check:()->Unit,progress:(String)->Unit,
        enable:(WeatherCity,Int,Int)->Boolean
    ):AgentActionResult {
        val p=command.prefill?:return AgentActionResult("Укажи город, день недели и время прогноза, например: «Присылай погоду в Москве по воскресеньям в 08:00».",false)
        val hour=p.hour?:return AgentActionResult("Во сколько присылать прогноз?",false)
        val minute=p.minute?:return AgentActionResult("Во сколько присылать прогноз?",false)
        if(!WeatherRecurrence.valid(p.weekdaysMask))return AgentActionResult("Уточни дни недели для прогноза.",false)
        if(command.confirmedCityId?.let{it<=0L||p.city==null}==true)return AgentActionResult("Не удалось подтвердить город расписания.",false)
        if(!notifications&&!command.currentWeather)return AgentActionResult("Прогноз не назначен: Android не разрешает уведомления Spark. Включи их в системных настройках и повтори команду. Прежнее расписание не изменено.",false)
        val city=if(p.city==null) selected?:return AgentActionResult("Для какого города нужен регулярный прогноз ${WeatherRecurrence.label(p.weekdaysMask)} в ${time(hour,minute)}? Напиши только название города.",false,weatherScheduleChoices=emptyList()) else {
            if(safePublicSearchText("weather "+p.city,1000)==null)
                return AgentActionResult("Укажи только публичное название города и регион.",false)
            val (name,qualifiers)=WeatherIntent.cityParts(p.city)?:return AgentActionResult("Уточни название города и регион.",false)
            check();progress("Ищу город")
            val raw=search(name)
            check()
            val safe=raw.groupBy{it.id}.values.mapNotNull{it.distinct().singleOrNull()}
            val ranked=WeatherCityRanking.rank(name,qualifiers,safe)
            val exact=command.confirmedCityId?.let{WeatherCityRanking.exactIdentity(name,qualifiers,it,raw)}
            val city=if(command.confirmedCityId!=null)exact else ranked.selected
            city?:run{
                // The exact ID from a verified card/explicit choice must not
                // silently change to another locality if the service changed.
                val alternatives=(if(command.confirmedCityId!=null)listOfNotNull(ranked.selected)+ranked.suggestions else ranked.suggestions)
                    .mapNotNull(WeatherScheduleFlow::choice).distinctBy{it.id}.take(3)
                val choices=alternatives.filter{c->alternatives.count{WeatherIntent.normalized(it.label)==WeatherIntent.normalized(c.label)}==1}
                val description=when{
                    command.confirmedCityId!=null->"Не удалось подтвердить прежний город. Выбери место явно."
                    ranked.qualifierMismatch->"Не нашёл город «$name» в указанном регионе или стране."
                    ranked.unresolvedSameLabel->"Найдены разные места с одинаковым названием. Уточни район или ближайший город."
                    choices.isNotEmpty()->"Уточни город для регулярного прогноза."
                    else->"Не нашёл город «$name». Уточни название."
                }
                val ask=if(choices.isEmpty())"Напиши только название города и регион." else
                    "Напиши номер варианта или название города:\n"+choices.mapIndexed{i,c->"${i+1}. ${c.label}"}.joinToString("\n")
                return AgentActionResult("$description Время сохраняю: ${WeatherRecurrence.label(p.weekdaysMask)} в ${time(hour,minute)} (время телефона).\n$ask",false,weatherScheduleChoices=choices)
            }
        }
        check()
        if(!notifications)return AgentActionResult("Расписание не изменено: Android не разрешает уведомления Spark. Включи их в системных настройках и повтори команду.",false,city)
        val same=existing!=null&&existing.city.id==city.id&&existing.hour==hour&&existing.minute==minute&&existing.weekdaysMask==p.weekdaysMask
        if(same&&pending)return AgentActionResult("Такой прогноз уже назначен: "+weatherLabel(existing!!)+". Android может немного задержать обновление.",resolvedCity=city)
        if(existing!=null&&!same&&!command.replace)return AgentActionResult(
            "Уже назначен прогноз: "+weatherLabel(existing)+".\nЧтобы заменить его, напиши «Замени погоду в ${city.label} ${WeatherRecurrence.label(p.weekdaysMask)} в ${time(hour,minute)}».",false,city)
        // No post-mutation cancellation check: once the side effect has committed,
        // its true receipt must be retained, even if Stop arrives at this boundary.
        progress("Назначаю регулярный прогноз")
        check()
        val enabled=enable(city,hour,minute)
        return if(enabled){
            progress("Прогноз назначен")
            AgentActionResult("Прогноз назначен: ${city.label}, ${WeatherRecurrence.label(p.weekdaysMask)} в ${time(hour,minute)}. Время телефона, Android может задержать запуск. Данные Open-Meteo, без запросов к модели.",resolvedCity=city)
        }else AgentActionResult("Не удалось подтвердить расписание Android. Проверь расписание Agent перед повтором.",false,city)
    }
}

