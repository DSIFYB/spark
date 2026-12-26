package dev.lumen.chat

private const val ENDPOINT="https://fixture.invalid/v1"
private const val ALARM="поставь будильник на 15:00 сегодня"
private const val WEATHER="еще раз погоду в Бузулуке скажи"
private const val QUOTE="Цитата из сообщения:\n> Бузулук, Оренбургская область, Россия"

fun main(){
    val base=ChatThread(id="00000000-0000-4000-8000-000000000002",
        projectId="00000000-0000-4000-8000-000000000001")
    val card=WeatherChatCard("Бузулук, Оренбургская область, Россия",-8.0,"Снег",-10.0,12.0,"2026-12-24T11:00","Asia/Yekaterinburg")
    val armed=SparkAlarmReceipt("11111111-1111-4111-8111-111111111111",15,0,emptyList(),1798092000000L,"Asia/Yekaterinburg")
    var paid=0
    var actions=0
    var alarms=0
    var reads=0
    var auth=0
    var unavailable=false
    var failAlarm=false
    var cancelAtReceipt=false
    var permitModelText=false
    var lastIntent:DirectToolIntent?=null
    fun run(thread:ChatThread,text:String,consume:Boolean=true,mode:ResearchMode=ResearchMode.OFF,native:Boolean=false):Pair<GenerationSnapshot,List<ChatThread>>{
        val t=if(consume)thread.copy(draft=text) else thread
        val msgs=if(consume)t.messages+ChatMessage("user",text) else t.messages.takeWhile{it.role!="assistant"}
        val req=GenerationRequest(t,msgs,t.title,consume,ChatSettings(model="fixture",contextTokens=8192),ApiConfig(ENDPOINT,""),null,true,"",
            projectScope=t.projectId,memoryEndpoint=if(t.projectId!=null)ENDPOINT else null,
            researchMode=mode,modelDirectedTools=true,supportsNativeTools=native)
        val writes=mutableListOf<ChatThread>();val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        fun refusal(delta:(String)->Unit):ApiUsage? {
            paid++;check(permitModelText){"Explicit local request reached paid API"}
            delta("Не могу выполнить.");return null
        }
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={writes+=it},readImage={error("no files")},committed={},
            stream={_,_,_,delta->refusal(delta)},elapsedMillis={100L},
            planInfo={_,_,_,_,_,delta->refusal(delta)},
            nativeStream={_,_,_,_,_,_,_,delta->refusal(delta)},
            localActionAuthorization={request->
                auth++
                if(request.consumeDraft&&isPermanentAgent(request.thread)&&AgentAlarmIntent.parseCommand(request.messages.last().text)!=null)"alarm" else null
            },
            localAuthorizedAction={name,request,call,_->
                check(name=="alarm"&&request.consumeDraft&&isPermanentAgent(request.thread))
                check(writes.last().draft.isEmpty()&&writes.last().messages.last().text==ALARM)
                val parsed=AgentAlarmIntent.parseCommand(request.messages.last().text) as AgentAlarmIntent.Command.Create
                check(parsed.request.hour==15&&parsed.request.minute==0&&parsed.request.dateOffset==0)
                alarms++
                if(cancelAtReceipt)call.cancel()
                GenerationToolResult(if(failAlarm)"Android не разрешил будильник." else "Android подтвердил будильник.",failed=failAlarm,alarmReceipt=if(failAlarm)null else armed)
            },
            agentAction={command,request,_,_->
                check(request.consumeDraft&&writes.last().draft.isEmpty())
                check(command is AgentActionIntent.Remember||command is AgentActionIntent.ScheduleWeather)
                actions++; GenerationToolResult("Получена квитанция локальной команды.")
            },
            tool={intent,_,_->
                reads++;lastIntent=intent
                if(intent is DirectToolIntent.Weather){
                    check(intent.intent.unsupportedReason==null)
                    if(unavailable)GenerationToolResult("Уточни город по реальным результатам.",awaitingWeatherCity=true)
                    else GenerationToolResult("Фактический результат.",card)
                }else{check(intent is DirectToolIntent.Route);GenerationToolResult("Фактический маршрут.")}
            }))
        return checkNotNull(ledger.snapshot(t.id)) to writes
    }
    val (alarm,writes)=run(base,ALARM,native=true)
    check(alarms==1&&paid==0&&alarm.committed&&alarm.failure==null)
    check(alarm.thread.messages.last().text=="Android подтвердил будильник."&&alarm.thread.messages.last().answerPassport==null&&alarm.thread.messages.last().alarmReceipt==armed)
    check(writes.size==3&&writes[1].messages.size==1&&writes[2].messages.size==2)
    val beforeAuth=auth
    val (retry,retryWrites)=run(alarm.thread,ALARM,consume=false)
    check(alarms==1&&paid==0&&auth==beforeAuth&&retryWrites.isEmpty()&&retry.failure?.contains("отдельное сообщение")==true)
    failAlarm=true
    val (denied,_)=run(base,ALARM)
    check(denied.failure!=null&&denied.thread.messages.last().text=="Android не разрешил будильник."&&denied.thread.messages.last().alarmReceipt==null)
    failAlarm=false;cancelAtReceipt=true
    val (stopped,_)=run(base,ALARM)
    check(stopped.stopped&&stopped.thread.messages.last().text=="Android подтвердил будильник."&&stopped.thread.messages.last().alarmReceipt==armed)
    cancelAtReceipt=false
    run(base,"Запомни: тест")
    run(base,"Присылай погоду в Бузулуке по воскресеньям в 8",mode=ResearchMode.WEB)
    check(actions==2&&paid==0)
    println("PASS 1 — actual GenerationRunner exact alarm/memory/schedule with unavailable model, durable receipt, permission denial, Stop boundary, historical replay blocked")

    val (weather,_)=run(base,WEATHER,native=true)
    check(reads==1&&paid==0&&weather.failure==null&&weather.thread.messages.last().weatherCard==card)
    check((lastIntent as DirectToolIntent.Weather).intent==WeatherIntent("Бузулук"))
    check(WeatherIntent.parse("еще раз в бузулуке погода")==WeatherIntent("Бузулук"))
    unavailable=true
    val (clarify,_)=run(base,WEATHER)
    check(clarify.thread.messages.last().awaitingWeatherCity)
    unavailable=false
    val (chosen,_)=run(clarify.thread,QUOTE)
    check(chosen.thread.messages.last().weatherCard==card&&paid==0&&reads==3)
    check((lastIntent as DirectToolIntent.Weather).intent==WeatherIntent("Бузулук",qualifiers=listOf("Оренбургская область","Россия")))
    run(base,"Маршрут из Бузулука в Самару",mode=ResearchMode.WEB)
    check(reads==4&&paid==0&&lastIntent is DirectToolIntent.Route)
    permitModelText=true
    run(base,QUOTE)
    check(reads==4&&paid==1)
    println("PASS 2 — standalone weather/route no API despite refused model, current Russian phrasing, verified local quote follow-up only")
}
