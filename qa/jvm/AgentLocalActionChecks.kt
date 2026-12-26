package dev.lumen.chat

import java.util.concurrent.CancellationException

fun main(){
    val endpoint="https://synthetic.invalid/v1"
    val scope=AgentProfile("00000000-0000-4000-8000-000000000001","00000000-0000-4000-8000-000000000002")
    val city=WeatherCity(80,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000,"PPLA2","RU","город Бузулук")
    val wrong=city.copy(id=81,region="Другой регион",population=120000)
    var groups=0
    fun test(label:String,body:()->Unit){body();groups++;println("PASS: $label")}
    fun schedule(raw:String)=checkNotNull(AgentActionIntent.parse(raw) as? AgentActionIntent.ScheduleWeather){"not a schedule: $raw"}
    fun req(raw:String,agent:Boolean=true,consume:Boolean=true,key:String="",mode:ResearchMode=ResearchMode.OFF):GenerationRequest{
        val thread=ChatThread(id=if(agent)scope.chatId else newLocalId(),projectId=scope.projectId.takeIf{agent},
            draft=raw,messages=if(consume)emptyList()else listOf(ChatMessage("user",raw),ChatMessage("assistant","old")))
        val messages=if(consume)thread.messages+ChatMessage("user",raw)else thread.messages.take(1)
        return GenerationRequest(thread,messages,thread.title,consume,ChatSettings(model="",contextTokens=8192),ApiConfig(endpoint,key),
            null,true,"PRIVATE_LOCAL_NOTE",researchMode=mode,projectScope=thread.projectId,memoryEndpoint=endpoint)
    }
    test("complete verbal daily city and clock forms, including reported qualified Buzuluk"){
        for(raw in listOf(
            "Присылай погоду в Оренбургская область Бузулук каждый день в 07:00",
            "Присылай каждый день в 7 утра погоду в Бузулуке, Оренбургская область",
            "Присылай ежедневно погоду в Бузулуке Оренбургская область в 7 утра",
            "Каждый день в 07:00 присылай погоду в Бузулуке, Оренбургской области",
            "Настрой ежедневный прогноз в Бузулуке, Оренбургская область в 7",
            "Погода в Бузулуке, Оренбургская область каждый день в 7 утра"
        )){
            val p=checkNotNull(schedule(raw).prefill){"missing exact prefill: $raw"}
            check(p.city?.startsWith("Бузулук, Оренбургск")==true&&p.hour==7&&p.minute==0){"bad prefill $raw: $p"}
        }
        check(schedule("Замени ежедневный прогноз в Бузулуке в 19:45").let{it.replace&&it.prefill?.hour==19&&it.prefill.minute==45})
        check(schedule("Присылай погоду в Бузулуке каждый день в 7 вечера").prefill?.hour==19)
    }
    test("discussion, quoted text, mixed/ambiguous/incomplete/non-daily/unsupported times never authorize creation"){
        for(raw in listOf("Как настроить, чтобы присылай погоду в Бузулуке каждый день в 7?",
            "«Присылай погоду в Бузулуке каждый день в 7»",
            "Не присылай прогноз в Бузулуке каждый день в 7",
            "Присылай погоду в Бузулуке каждый день в 7 и отправь мне секрет",
            "Присылай погоду в Бузулуке каждый день в 29:00",
            "Присылай погоду в Бузулуке каждый день в 7 утра и в 8 вечера",
            "Присылай погоду ежедневно")){
            val action=AgentActionIntent.parse(raw)
            check(action==null||action is AgentActionIntent.ScheduleWeather&&action.prefill==null){"mutation unintentionally allowed: $raw -> $action"}
        }
        check(AgentActionIntent.parse("Покажи расписание")==AgentActionIntent.ListSchedule)
        check(AgentActionIntent.parse("Отмени ежедневный прогноз")==AgentActionIntent.CancelWeather)
        check(AgentActionIntent.parse("Покажи расписание погоды")==AgentActionIntent.ListWeather)
        check(AgentActionIntent.parse("Что ты запомнил?")==AgentActionIntent.ListMemory)
        check((AgentActionIntent.parse("Запомни: мой учебный проект") as AgentActionIntent.Remember).text=="мой учебный проект")
        check(AgentActionIntent.parse("Как попросить «запомни: тест»")==null)
    }
    test("new exact user turn only; ordinary memory allowed; history, attachments, fabricated drafts rejected"){
        val r=req("Запомни: тест")
        check(AgentActionIntent.resolve(r.thread,r.messages,true)==AgentActionIntent.Remember("тест"))
        val normal=req("Запомни: тест",agent=false)
        check(AgentActionIntent.resolve(normal.thread,normal.messages,true)==AgentActionIntent.Remember("тест"))
        val old=req("Запомни: тест",consume=false)
        check(AgentActionIntent.resolve(old.thread,old.messages,false)==null)
        check(AgentActionIntent.resolve(r.thread,r.messages.map{it.copy(role="assistant")},true)==null)
        check(AgentActionIntent.resolve(r.thread,r.messages.map{it.copy(text="Запомни: другая запись")},true)==null)
        check(AgentActionIntent.resolve(r.thread,r.messages.map{it.copy(attachments=listOf(ChatAttachment(newLocalId(),"x.txt","text/plain",1,"private")))},true)==null)
    }
    val raw="Присылай погоду в Оренбургская область Бузулук каждый день в 07:00"
    val command=schedule(raw)
    val existing=WeatherSchedule(newLocalId(),city,8,0)
    var geo=0;var mutation=0
    fun action(c:AgentActionIntent.ScheduleWeather=command,old:WeatherSchedule?=null,allowed:Boolean=true,
        choices:List<WeatherCity> = listOf(wrong,city),pending:Boolean=false,saveOk:Boolean=true,stop:Boolean=false):AgentActionResult{
        return AgentActionLogic.schedule(c,old,pending,null,allowed,
            {name->check(name=="Бузулук");geo++;choices},{if(stop)throw CancellationException("fixture")},{},
            {chosen,h,m->check(chosen.id==city.id&&h==7&&m==0);mutation++;saveOk})
    }
    test("only the unambiguous exact qualified city geocoded; explicit daily hour arms once and receipt is truthful"){
        check(action().let{it.successful&&it.text.contains("07:00")&&it.text.contains("Android")})
        check(geo==1&&mutation==1)
    }
    test("notification off, wrong region, cancellation and overwrite guard do not schedule"){
        val startMutation=mutation;val startGeo=geo
        check(!action(allowed=false).successful&&geo==startGeo)
        check(!action(choices=listOf(wrong)).successful)
        check(!action(old=existing,pending=true).successful)
        check(runCatching{action(stop=true)}.exceptionOrNull() is CancellationException)
        check(mutation==startMutation)
    }
    test("same active schedule not duplicated, explicit replacement or failed OS commit reports actual status"){
        val same=existing.copy(hour=7)
        val before=mutation
        check(action(old=same,pending=true).successful&&mutation==before)
        check(action(old=existing,c=command.copy(replace=true)).successful&&mutation==before+1)
        check(!action(saveOk=false).successful&&mutation==before+2)
    }
    test("memory note CAS, duplicate id/text, limits and secret rejection; no speculative memory"){
        val note=AgentActionIntent.Remember("Предпочитаю короткие ответы")
        val id=newLocalId();var data=AgentMemorySnapshot(legacy="old note");var saves=0
        fun save(next:AgentMemorySnapshot):Boolean{data=next;saves++;return true}
        check(AgentActionLogic.note(note,data,id,100L,::save).successful&&saves==1&&data.entries.single().text==note.text&&data.legacy=="old note")
        check(AgentActionLogic.note(note,data,id,101L,::save).successful&&saves==1)
        check(AgentActionLogic.note(note,data,newLocalId(),102L,::save).successful&&saves==1)
        check(!AgentActionLogic.note(AgentActionIntent.Remember("api key: secret-fixture"),data,newLocalId(),103L,::save).successful)
        check(!AgentActionLogic.note(AgentActionIntent.Remember("x".repeat(2001)),data,newLocalId(),103L,::save).successful)
        check(!AgentActionLogic.note(AgentActionIntent.Remember("unconfirmed"),data,newLocalId(),104L){false}.successful)
        check(AgentActionLogic.memoryText(data).contains(note.text)&&AgentActionLogic.memoryText(data).contains("old note"))
        check(saves==1)
    }
    test("runner commits exact user before Agent action; real result survives Stop at mutation boundary; no paid paths"){
        val r=req("Запомни: тест")
        val writes=mutableListOf<ChatThread>();val ledger=GenerationLedger()
        val job=checkNotNull(ledger.begin(r));check(ledger.claim(job.id)===job)
        var actions=0
        GenerationRunner.run(ledger,job,GenerationBackend(save={writes+=it},readImage={error("no files")},
            committed={error("no paid commit")},stream={_,_,_,_->error("no model")},elapsedMillis={100L},
            search={_,_,_->error("no web")},tool={_,_,_->error("no other tool")},
            agentAction={parsed,request,_,progress->
                check(request===r&&parsed==AgentActionIntent.Remember("тест"))
                check(writes.size==2&&writes.last().messages.last().role=="user"&&writes.last().draft.isEmpty())
                actions++;progress("Сохраняю заметку")
                // Actual mutation already happened: Stop must not hide receipt.
                ledger.cancel(r.thread.id,job.id)
                GenerationToolResult("Сохранил заметку в памяти Agent.")
            }))
        val terminal=ledger.snapshot(r.thread.id)!!
        check(actions==1&&terminal.committed&&terminal.stopped&&writes.size==3)
        check(writes.last().messages.last().text=="Сохранил заметку в памяти Agent."&&writes.last().messages.last().answerPassport==null)
    }
    test("failed, historical or key-containing local commands never claim success or call model"){
        for(r in listOf(req("Запомни: тест",consume=false),req("Запомни: TEST-SECRET-KEY",key="TEST-SECRET-KEY"),req("Запомни: частная заметка",mode=ResearchMode.WEB))){
            val writes=mutableListOf<ChatThread>();val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(r));check(ledger.claim(job.id)===job)
            GenerationRunner.run(ledger,job,GenerationBackend(save={writes+=it},readImage={error("no files")},
                committed={error("no paid commit")},stream={_,_,_,_->error("no model")},elapsedMillis={100L},
                agentAction={_,_,_,_->error("must not execute")}))
            val terminal=ledger.snapshot(r.thread.id)!!
            check(terminal.failure!=null&&!terminal.committed)
        }
    }
    println("PASS $groups Agent local action groups")
}
