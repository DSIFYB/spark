package dev.lumen.chat

import java.time.ZonedDateTime
import java.time.ZoneId

fun main(){
    val ask="можешь запомнить по воскресеньям в 8 утра писать погоду в Бузулуке Оренбургская область и скажи погоду сейчас"
    val command=checkNotNull(AgentActionIntent.parse(ask) as? AgentActionIntent.ScheduleWeather)
    val p=checkNotNull(command.prefill)
    check(command.currentWeather&&p.city=="Бузулук, Оренбургская область"&&p.hour==8&&p.minute==0&&p.weekdaysMask==64){command.toString()}
    check((AgentActionIntent.parse("Присылай погоду в Москве по понедельникам в 7") as? AgentActionIntent.ScheduleWeather)?.prefill?.weekdaysMask==1)
    check((AgentActionIntent.parse("Присылай погоду в Москве по будням в 07:30") as? AgentActionIntent.ScheduleWeather)?.prefill?.weekdaysMask==31)
    check((AgentActionIntent.parse("Присылай погоду в Москве каждый день в 07:30") as? AgentActionIntent.ScheduleWeather)?.prefill?.weekdaysMask==127)
    check((AgentActionIntent.parse("Автоматически присылай погоду в Бузулуке по воскресеньям в 08:00") as? AgentActionIntent.ScheduleWeather)?.prefill?.weekdaysMask==64)
    check(AgentActionIntent.parse("Не присылай автоматически погоду в Бузулуке по воскресеньям в 08:00") !is AgentActionIntent.ScheduleWeather)
    check(AgentActionIntent.parse("не присылай погоду в Москве по воскресеньям в 8") !is AgentActionIntent.ScheduleWeather)
    check(AgentActionIntent.parse("«$ask»") !is AgentActionIntent.ScheduleWeather)
    check(AgentActionIntent.parse("$ask и сохрани пароль") !is AgentActionIntent.ScheduleWeather)
    val city=WeatherCity(80,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000,"PPLA2","RU")
    val wrong=city.copy(id=81,region="Волгоградская область",population=2000000)
    val zone=ZoneId.of("Asia/Yekaterinburg")
    val now=ZonedDateTime.of(2026,12,24,1,0,0,0,zone)
    val next=AgentWeatherStore.nextRun(now,p.hour!!,p.minute!!,p.weekdaysMask)
    check(next.toString().startsWith("2026-12-27T08:00"))
    val s=WeatherSchedule(newLocalId(),city,8,0,64)
    check(!AgentWeatherStore.dueOn(now.withHour(10),s)&&!AgentWeatherStore.dueOn(next.minusMinutes(1),s)&&AgentWeatherStore.dueOn(next,s))
    check(AgentWeatherStore.nextRun(next,8,0,64).toString().startsWith("2027-01-03T08:00"))
    check(AgentWeatherStore.nextRun(now,8,0).toString().startsWith("2026-12-24T08:00"))
    println("PASS exact screenshot compound wording, Sunday/weekday/daily mask, next local occurrence, no wrong-day execution or unsafe inferred schedule")
    var geocodes=0;var schedules=0
    fun schedule(allowed:Boolean,existing:WeatherSchedule?=null,pending:Boolean=false):AgentActionResult=AgentActionLogic.schedule(command,existing,pending,null,allowed,
        {name->check(name=="Бузулук");geocodes++;listOf(wrong,city)},{},{}){chosen,h,m->check(chosen==city&&h==8&&m==0);schedules++;true}
    val approved=schedule(true);check(approved.successful&&approved.resolvedCity==city&&approved.text.contains("по воскресеньям в 08:00")&&schedules==1)
    val denied=schedule(false);check(!denied.successful&&denied.resolvedCity==city&&schedules==1) // still allows immediate forecast
    val same=schedule(true,s,true);check(same.successful&&same.resolvedCity==city&&schedules==1)
    val oldDaily=schedule(true,s.copy(weekdaysMask=127),true);check(!oldDaily.successful&&oldDaily.resolvedCity==city&&schedules==1)
    check(geocodes==4)
    println("PASS one qualified city lookup per request, actual weekly receipt, unavailable notifications/conflicting existing schedule do not block independently authorized immediate forecast or overwrite")
    val endpoint="https://qa.invalid/v1"
    val t=ChatThread(id="00000000-0000-4000-8000-000000000002",projectId="00000000-0000-4000-8000-000000000001",draft=ask)
    val r=GenerationRequest(t,listOf(ChatMessage("user",ask)),t.title,true,ChatSettings(model="qa-model",contextTokens=8192),ApiConfig(endpoint,"fixture-key"),null,true,"",researchMode=ResearchMode.WEB,projectScope=t.projectId,memoryEndpoint=endpoint,modelDirectedTools=true)
    val writes=mutableListOf<ChatThread>();val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(r));check(ledger.claim(job.id)===job)
    var selections=0;var execution=0
    val card=WeatherChatCard(city.label,-14.0,"Ясно",-16.0,5.0,"2026-12-24T01:00","Asia/Yekaterinburg")
    GenerationRunner.run(ledger,job,GenerationBackend(save={writes+=it},readImage={error("no files")},committed={},stream={_,_,_,_->error("ordinary stream")},elapsedMillis={100L},
        search={_,_,_->error("unrelated web search")},tool={_,_,_->error("unrelated tool")},
        planInfo={_,_,_,_,_,_->selections++;error("explicit local schedule cannot contact model")},
        agentAction={actual,_,_,_->check(actual==command&&writes.last().messages.last().text==ask&&writes.last().draft.isEmpty());execution++;GenerationToolResult(approved.text+"\n\nТекущая погода: -14 °C",card)}))
    val outcome=checkNotNull(ledger.snapshot(t.id));check(selections==0&&execution==1&&outcome.committed&&outcome.failure==null){outcome.toString()}
    check(writes.last().messages.last().weatherCard==card&&writes.last().messages.last().text.contains("по воскресеньям")&&writes.last().messages.last().text.contains("-14"))
    println("PASS real GenerationRunner with globe enabled: no model echo, one explicitly authorized compound action, one durable user turn and actual separate forecast card plus schedule receipt")
}
