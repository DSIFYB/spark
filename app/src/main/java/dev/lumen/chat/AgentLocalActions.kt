package dev.lumen.chat

import android.app.NotificationManager
import android.content.Context
import java.util.concurrent.CancellationException

internal object AgentLocalActions {
    fun notifications(context:Context):Boolean=runCatching{
        val manager=context.getSystemService(NotificationManager::class.java)
        manager.areNotificationsEnabled()&&(manager.getNotificationChannel("spark_weather")?.importance?:NotificationManager.IMPORTANCE_DEFAULT)!=NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

    fun execute(context:Context,store:ChatStore,request:GenerationRequest,command:AgentActionIntent,call:ApiCall,progress:(String)->Unit):AgentActionResult {
        // Defense in depth: the exact durable task owner, latest user text and
        // frozen subscription/endpoint are matched again in the actual adapter.
        val expected=AgentActionIntent.resolve(request.thread,request.messages,request.consumeDraft)
        val isAgent=isPermanentAgent(request.thread)
        val isMemory=command is AgentActionIntent.Remember||command==AgentActionIntent.ListMemory
        val stored=store.getChat(request.thread.id)
        val latest=request.messages.last()
        require(expected==command&&!request.thread.temporary&&stored!=null&&stored.projectId==request.thread.projectId&&
            sameChatLineage(stored.messages,request.messages)&&stored.messages.lastOrNull()?.id==latest.id&&stored.messages.last().text==latest.text&&
            (if(isAgent)store.getAgentProfile()?.chatId==request.thread.id else isMemory)&&
            (request.researchMode==ResearchMode.OFF||(request.researchMode==ResearchMode.WEB&&command is AgentActionIntent.ScheduleWeather)))
        call.check()
        return try{
            when(command){
                is AgentActionIntent.Remember->{
                    val endpoint=request.config.baseUrl
                    val memoryEnabled=store.settings().memoryEnabled
                    progress("Сохраняю заметку")
                    call.check()
                    val result=if(command.text.isBlank())AgentActionResult("Уточни, что запомнить, например: «Запомни город Бузулук, Оренбургская область, Россия».",false)
                    else if(request.config.apiKey.isNotBlank()&&command.text.contains(request.config.apiKey)||AgentActionLogic.secret.containsMatchIn(command.text))
                        AgentActionResult("Заметка не сохранена: не помещай пароли, токены и API-ключи в память.",false)
                    else if(isAgent){
                        val snapshot=store.agentMemoryFor(endpoint)
                        AgentActionLogic.note(command,snapshot,request.messages.last().id,System.currentTimeMillis()){next->
                            call.check();store.saveAgentMemoryFor(endpoint,snapshot,next)
                        }
                    }else{
                        val snapshot=store.chatContextMemoryFor(endpoint,request.thread.id)
                        val next=ChatRememberPolicy.append(snapshot,command.text)
                        if(next==null)AgentActionResult("Заметка не сохранена: превышен лимит памяти чата.",false)
                        else if(store.saveChatContextMemoryFor(endpoint,request.thread.id,snapshot,next))
                            AgentActionResult("Сохранил заметку в памяти этого чата.")
                        else AgentActionResult("Память чата изменилась. Повтори команду.",false)
                    }
                    if(result.successful)progress("Заметка сохранена")
                    // Explicitly note the existing opt-in policy, no change to it.
                    if(result.successful)result.copy(text=result.text+
                        (if(command.text.startsWith(ChatRememberPolicy.CITY_PREFIX))" "+command.text+"." else "")+
                        (if(!memoryEnabled)" Передача заметок модели выключена в настройках." else ""))else result
                }
                AgentActionIntent.ListMemory->{
                    progress("Читаю сохранённые заметки")
                    if(isAgent)AgentActionResult(AgentActionLogic.memoryText(store.agentMemoryFor(request.config.baseUrl)))
                    else AgentActionResult(store.chatContextMemoryFor(request.config.baseUrl,request.thread.id).take(15000).let{
                        if(it.isBlank())"В памяти этого чата нет сохранённых заметок." else "Заметки этого чата:\n\n"+it
                    })
                }
                AgentActionIntent.ListWeather->{
                    progress("Проверяю расписание")
                    AgentActionResult(AgentActionLogic.weatherText(AgentWeatherStore.schedule(context),AgentWeatherStore.pending(context),notifications(context)))
                }
                AgentActionIntent.ListSchedule->{
                    progress("Проверяю расписание")
                    val weather=AgentActionLogic.weatherText(AgentWeatherStore.schedule(context),AgentWeatherStore.pending(context),notifications(context))
                    val alarms=SparkAlarms.execute(context,AgentAlarmIntent.Command.ListAlarms,request.messages.last().id)
                    val timers=SparkTimers.execute(context,AgentTimerIntent.Command.ListTimers,request.messages.last().id)
                    AgentActionResult(weather+"\n\n"+alarms.text+"\n\n"+timers.text,alarms.success&&timers.success)
                }
                AgentActionIntent.CancelWeather->{
                    progress("Отменяю регулярный прогноз")
                    call.check()
                    when(AgentWeatherStore.cancelForTurn(context,latest.id)){
                        AgentWeatherStore.Cancellation.CANCELLED->{
                            progress("Прогноз отменён");AgentActionResult("Регулярный прогноз отменён.")
                        }
                        AgentWeatherStore.Cancellation.ABSENT->AgentActionResult("Регулярного прогноза нет; отменять нечего.")
                        AgentWeatherStore.Cancellation.PREVIOUSLY_CANCELLED->AgentActionResult("Этой командой прогноз уже отменён. С тех пор она не меняла расписание.")
                        AgentWeatherStore.Cancellation.PREVIOUSLY_ABSENT->AgentActionResult("Когда эта команда была выполнена, регулярного прогноза не было. Текущее расписание не изменено.")
                        AgentWeatherStore.Cancellation.UNCONFIRMED->AgentActionResult("Не удалось подтвердить отмену. Проверь расписание Agent.",false)
                    }
                }
                is AgentActionIntent.ScheduleWeather->{
                    progress("Проверяю расписание")
                    call.check()
                    when(AgentWeatherStore.claimScheduleTurn(context,latest.id)){
                        AgentWeatherStore.ScheduleClaim.READY->Unit
                        AgentWeatherStore.ScheduleClaim.REPLAY->return AgentActionResult("Этот запрос прогноза уже был обработан. Расписание не изменено; для нового прогноза напиши новый запрос.",false)
                        AgentWeatherStore.ScheduleClaim.UNCONFIRMED->return AgentActionResult("Не удалось подтвердить команду прогноза. Расписание не изменено.",false)
                    }
                    val existing=AgentWeatherStore.schedule(context)
                    val resolvedCommand=if(store.settings().memoryEnabled&&command.confirmedCityId==null){
                        val p=command.prefill
                        val prior=p?.city?.let(WeatherIntent::cityParts)
                        val currentIntent=WeatherIntent(prior?.first,qualifiers=prior?.second.orEmpty())
                        val resolved=ChatRememberPolicy.weather(currentIntent,store.agentMemoryFor(request.config.baseUrl).contextText(),request.config.apiKey)
                        if(p!=null&&resolved.cityQuery!=null&&resolved!=currentIntent)command.copy(prefill=p.copy(city=(listOf(resolved.cityQuery)+resolved.qualifiers).joinToString(", "))) else command
                    }else command
                    val scheduled=AgentActionLogic.schedule(resolvedCommand,existing,AgentWeatherStore.pending(context),AgentWeatherStore.city(context),notifications(context),
                        {name->AgentWeather.parseCities(WeatherChatTool.get(AgentWeather.searchUrl(name,20),call),deduplicate=false)},
                        call::check,progress
                    ){city,h,m->
                        // Check current interactive schedule before touching a
                        // different one; stale responses cannot overwrite edits.
                        call.check()
                        if(AgentWeatherStore.schedule(context)!=existing||!notifications(context)||
                            store.getAgentProfile()?.chatId!=request.thread.id||store.getChat(request.thread.id)?.let{
                                isPermanentAgent(it)&&sameChatLineage(it.messages,request.messages)
                            }!=true)false
                        else AgentWeatherStore.enableIfCurrent(context,existing,city,h,m,request.messages.last().id,command.prefill?.weekdaysMask?:WeatherRecurrence.DAILY)
                    }
                    if(!command.currentWeather||scheduled.resolvedCity==null)scheduled else {
                        // Both actions have independent truthful receipts. The exact
                        // resolved city is reused; no second geocode or guessed region.
                        // Never lose a committed schedule because Stop/network failure
                        // arrives during the subsequent read-only current forecast.
                        val forecast=try{WeatherChatTool.lookup(WeatherIntent(null),scheduled.resolvedCity,call,progress)}
                            catch(_:CancellationException){null}
                        if(forecast==null)scheduled.copy(text=scheduled.text+"\n\nТекущий прогноз остановлен.",successful=false)
                        else scheduled.copy(text=scheduled.text+"\n\n"+forecast.text,
                            successful=scheduled.successful&&forecast is WeatherChatResult.Forecast,weatherCard=forecast.card)
                    }
                }
            }
        }catch(e:CancellationException){throw e}
        catch(e:WeatherProviderFailure){call.check();AgentActionResult(e.safeMessage+" Расписание не изменено.",false)}
        catch(_:Exception){call.check();AgentActionResult("Не удалось подтвердить действие. Проверь память или расписание Agent перед повтором.",false)}
    }
}
