package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private object NoDirectResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private const val WEATHER="скажи какая погода в Москве"
private const val NORMAL="Напиши краткое объяснение биологии клетки"
private const val ENDPOINT="https://direct-fixture.invalid/v1"
private val CARD=WeatherChatCard(location="Москва, Россия",temperatureC=-4.5,condition="Снег",feelsLikeC=-8.0,
    windKmh=12.0,observedAt="2026-12-23T12:15",timeZone="Europe/Moscow")
private fun req(
    c:ChatThread=ChatThread(title="Fixture",draft=WEATHER),
    key:String="",model:String="",mode:ResearchMode=ResearchMode.OFF,consume:Boolean=true,
    messages:List<ChatMessage> = c.messages+ChatMessage("user",c.draft,attachments=c.draftAttachments)
)=GenerationRequest(c,messages,c.title,consume,ChatSettings(model=model,contextTokens=8192),ApiConfig(ENDPOINT,key),
    null,true,"",researchMode=mode,projectScope=c.projectId,
    memoryEndpoint=if(c.projectId==null)null else ENDPOINT)
private fun await(l:CountDownLatch)=check(l.await(10,TimeUnit.SECONDS)){"fixture overlap timeout"}

fun main(){
    var groups=0
    fun test(label:String, action:()->Unit){action();groups++;println("PASS: $label")}
    fun run(
        request:GenerationRequest, writes:MutableList<ChatThread>,
        tool:(DirectToolIntent,ApiCall,(String)->Unit)->GenerationToolResult,
        stream:(GenerationRequest,List<RequestMessage>,ApiCall,(String)->Unit)->ApiUsage?={_,_,_,_->error("unexpected paid model")},
        search:(String,Int,ApiCall)->List<WebSource> = {_,_,_->error("unexpected web search")},
        plan:(GenerationRequest,List<RequestMessage>,String?,ApiCall,(String)->Unit)->ApiUsage?={_,_,_,_,_->error("unexpected planner call")}
    ): Pair<GenerationSnapshot,Int> {
        val ledger=GenerationLedger(); val job=ledger.begin(request)!!;check(ledger.claim(job.id)===job)
        var providerCommits=0
        GenerationRunner.run(ledger,job,GenerationBackend(
            save={writes+=it},readImage={error("unexpected attachment")},committed={providerCommits++},
            stream=stream,elapsedMillis={System.nanoTime()/1_000_000L},search=search,tool=tool,streamEffort=plan
        ))
        return checkNotNull(ledger.snapshot(request.thread.id)) to providerCommits
    }
    test("exact Russian user request and English current weather route recognized; absent key/model still direct; success card and actual action stages persisted without model/passport/provider-scope write"){
        val r=req()
        check((DirectToolIntent.parse(WEATHER) as DirectToolIntent.Weather).intent.cityQuery=="Москва")
        check(DirectToolIntent.parse("What's the weather in Moscow?") is DirectToolIntent.Weather)
        val writes=mutableListOf<ChatThread>();var tools=0
        val (out,commits)=run(r,writes,tool={intent,call,progress->
            tools++;check(writes.size==1&&writes.first().draft==WEATHER)
            check((intent as DirectToolIntent.Weather).intent.cityQuery=="Москва")
            call.check();progress("Ищу город в Open-Meteo…");progress("Получаю прогноз Open-Meteo…")
            GenerationToolResult("Свежая погода −4,5 °C",CARD)
        })
        check(tools==1&&commits==0&&out.committed&&!out.busy&&out.failure==null&&out.usage==null)
        val answer=out.thread.messages.last()
        check(answer.role=="assistant"&&answer.text=="Свежая погода −4,5 °C"&&answer.weatherCard==CARD&&answer.answerPassport==null)
        check(writes.size==3&&writes[1].messages.last().role=="user"&&writes[1].draft.isEmpty()&&writes.last()==out.thread)
        val labels=answer.generationProgress.map{it.label}
        check(labels.indexOf("Ищу город в Open-Meteo…")>=0&&labels.indexOf("Получаю прогноз Open-Meteo…")>labels.indexOf("Ищу город в Open-Meteo…"))
        check(labels.none{it.contains("модел",ignoreCase=true)&&it.contains("отправ",ignoreCase=true)})
        check(answer.generationProgress==out.progress&&visibleGenerationProgress(out.progress).map{it.label}==listOf("Ищу город","Получаю прогноз погоды")&&out.progress.zipWithNext().all{(x,y)->x.at<=y.at})
    }
    test("missing/ambiguous city clarification commits one tool assistant message with no forecast card or paid fallback; failed weather preserves draft and shows actual error"){
        val missing=req(ChatThread(draft="Какая погода?"))
        check(DirectToolIntent.parse(missing.thread.draft) is DirectToolIntent.Weather)
        val clarifyWrites=mutableListOf<ChatThread>()
        val (clarified,providerCommits)=run(missing,clarifyWrites,tool={intent,_,_->
            check((intent as DirectToolIntent.Weather).intent.cityQuery==null)
            GenerationToolResult("Уточни, какой город нужен.")
        })
        check(providerCommits==0&&clarified.committed&&clarified.failure==null&&clarified.thread.messages.last().weatherCard==null)
        check(clarified.thread.messages.last().text=="Уточни, какой город нужен.")
        val errorWrites=mutableListOf<ChatThread>();val r=req()
        val (failed,commits)=run(r,errorWrites,tool={_,_,progress->
            progress("Ищу город в Open-Meteo…")
            GenerationToolResult("Сервис погоды недоступен. Повтори запрос.",failed=true)
        })
        check(commits==0&&!failed.committed&&failed.thread.draft==WEATHER&&failed.thread.messages.isEmpty())
        check(errorWrites.size==1&&failed.failure?.contains("недоступен")==true)
        check(failed.progress.any{it.label=="Ищу город в Open-Meteo…"}&&failed.progress.none{it.label=="Получаю прогноз Open-Meteo…"})
    }
    test("weather clarification marker allows only immediately following city-only continuation in same thread, without paid model; old/unrelated/forbidden context does not trigger tool"){
        val initial=req(ChatThread(draft="Какая погода?"))
        val (asking,providerCommits)=run(initial,mutableListOf(),tool={_,_,_->GenerationToolResult("Укажи город.",awaitingWeatherCity=true)})
        check(providerCommits==0&&asking.committed&&asking.thread.messages.last().awaitingWeatherCity)
        check(asking.thread.messages.last().weatherCard==null&&asking.thread.messages.last().answerPassport==null)
        val c=asking.thread.copy(draft="Москва, Россия")
        val next=req(c)
        val recognized=DirectToolIntent.parse(next.messages) as DirectToolIntent.Weather
        check(recognized.intent.cityQuery=="Москва"&&recognized.intent.qualifiers==listOf("Россия"))
        check(DirectToolIntent.parse("Москва, Россия")==null)
        val (answer,commits)=run(next,mutableListOf(),tool={intent,_,progress->
            check(intent==recognized);progress("Ищу город в Open-Meteo…");GenerationToolResult("Погода в выбранном городе",CARD,awaitingWeatherCity=true)
        })
        check(answer.committed&&commits==0&&answer.thread.messages.last().weatherCard==CARD&&!answer.thread.messages.last().awaitingWeatherCity)
        val bare=ChatMessage("user","Москва, Россия")
        check(DirectToolIntent.parse(listOf(bare))==null)
        val oldUser=asking.thread.messages.first();val marker=asking.thread.messages.last()
        check(DirectToolIntent.parse(listOf(oldUser,marker,ChatMessage("user","другая тема"),ChatMessage("assistant","Обычный ответ"),bare))==null)
        check(DirectToolIntent.parse(listOf(oldUser,marker.copy(answerPassport=AnswerPassport("model")),bare))==null)
        check(DirectToolIntent.parse(listOf(ChatMessage("user","Привет"),marker,bare))==null)
        check(DirectToolIntent.parse(listOf(oldUser,marker,ChatMessage("user","спасибо большое")))==null)
        check(DirectToolIntent.parse(listOf(oldUser,marker,ChatMessage("user","Москва без интернета")))==null)
        check(DirectToolIntent.parse(listOf(oldUser,marker,bare.copy(attachments=listOf(ChatAttachment(newLocalId(),"x.txt","text/plain",1,text="x")))))==null)
        check(ContextBuilder.build(asking.thread.messages,ChatSettings(model="fixture",contextTokens=8192)).messages.none{it.awaitingWeatherCity})
    }
    test("1.0.1 persisted Moscow clarification migration: screenshot continuation uses actual current weather tool, never generic model"){
        val now=System.currentTimeMillis()
        val user=ChatMessage("user","скажи погоду в Москве",createdAt=now-300)
        val oldText="Найдено несколько городов. Ответь следующим запросом «Погода в город, регион, страна» с данными одного варианта:\n"+
            "• Москва, Россия\n• Москва, Айдахо, США\n• Москва, Пенсильвания, США\n• Москва, Таджикистан\n• Москва, Туркменистан\n• Москва, Туркменистан\n• Москва, Тверская область, Россия"
        val labels=listOf("Проверяю состояние чата","Выполняю запрос к инструменту","Ищу город в Open-Meteo…","Сохраняю ответ")
        val old=ChatMessage("assistant",oldText,createdAt=now-200,generationProgress=labels.mapIndexed{i,label->GenerationProgress(label,now-200+i)})
        val pending=ChatMessage("user","Москва, Россия",createdAt=now-100)
        check(!old.awaitingWeatherCity&&old.answerPassport==null)
        // Recreate an actual 1.0.1 app-private history record without the new marker;
        // reopening must read it without destructive migration or paid model fallback.
        val legacyHome=Files.createTempDirectory("spark-legacy-weather-").toFile()
        val legacyCtx=Context(File(legacyHome,"nb").apply{mkdirs()},File(legacyHome,"cache").apply{mkdirs()},NoDirectResolver)
        val thread=try{
            val legacyStore=ChatStore(legacyCtx)
            val initial=legacyStore.newChat().copy(messages=listOf(user,old),draft=pending.text)
            legacyStore.saveChat(initial)
            val path=File(File(File(legacyCtx.noBackupFilesDir,"lumen_local_v1"),"chats"),"${initial.id}.json")
            val legacy=org.json.JSONObject(path.readText());val messages=legacy.getJSONArray("messages")
            for(i in 0 until messages.length())messages.getJSONObject(i).remove("awaitingWeatherCity")
            path.writeText(legacy.toString());val bytes=path.readBytes()
            val reloaded=ChatStore(legacyCtx).getChat(initial.id)!!
            check(!reloaded.messages.last().awaitingWeatherCity&&reloaded.messages.last().generationProgress==old.generationProgress)
            check(reloaded.messages.last().text==oldText&&reloaded.draft==pending.text&&path.readBytes().contentEquals(bytes))
            reloaded
        }finally{legacyHome.deleteRecursively()}
        val request=req(thread,messages=thread.messages+pending)
        val recognized=DirectToolIntent.parse(request.messages) as DirectToolIntent.Weather
        check(recognized.intent.cityQuery=="Москва"&&recognized.intent.qualifiers==listOf("Россия"))
        var actual=0
        val (out,commits)=run(request,mutableListOf(),tool={intent,_,_->actual++;check(intent==recognized);GenerationToolResult("Актуальная погода в Москве, 23 декабря",CARD)})
        check(actual==1&&commits==0&&out.committed&&out.thread.messages.last().weatherCard==CARD&&out.thread.messages.last().answerPassport==null)
        val (failed,failedCommits)=run(request,mutableListOf(),tool={_,_,_->GenerationToolResult("Сервис погоды недоступен",failed=true)})
        check(failedCommits==0&&!failed.committed&&failed.thread.draft==pending.text&&failed.failure?.contains("недоступен")==true)
        val counterfeits=listOf(
            old.copy(generationProgress=emptyList()),old.copy(generationProgress=old.generationProgress.drop(1)),
            old.copy(generationProgress=old.generationProgress.reversed()),
            old.copy(text=oldText+"\nОбычная подсказка модели"),
            old.copy(text=oldText.replace("• Москва, Россия","• Париж, Франция")),
            old.copy(answerPassport=AnswerPassport("model"))
        )
        counterfeits.forEach{check(DirectToolIntent.parse(listOf(user,it,pending))==null){"counterfeit legacy clarification accepted"}}
        check(DirectToolIntent.parse(listOf(ChatMessage("user","расскажи о Франции"),old,pending))==null)
        check(DirectToolIntent.parse(listOf(user.copy(attachments=listOf(ChatAttachment(newLocalId(),"x.txt","text/plain",1,text="x"))),old,pending))==null)
        check(DirectToolIntent.parse(listOf(user,old,pending.copy(text="Москва без интернета")))==null)
        check(DirectToolIntent.parse(listOf(user,old,pending.copy(text="спасибо")))==null)
        val noCity=ChatMessage("user","Какая погода?")
        val missing=old.copy(text="Для какого города нужен прогноз? Напиши, например: «Погода в Москве».",generationProgress=old.generationProgress.filter{it.label!="Ищу город в Open-Meteo…"})
        check(DirectToolIntent.parse(listOf(noCity,missing,pending)) is DirectToolIntent.Weather)
        check(DirectToolIntent.parse(listOf(user,missing,pending))==null)
        listOf("погода в Москве прямо сейчас","что с погодой в Москве?","как там с погодой в Москве?","какая температура на улице в Москве").forEach {
            check((DirectToolIntent.parse(it) as? DirectToolIntent.Weather)?.intent?.cityQuery=="Москва"){it}
        }
        check((DirectToolIntent.parse("какая погода будет завтра в Москве") as? DirectToolIntent.Weather)?.intent?.unsupportedReason!=null)
        check(DirectToolIntent.parse("что с погодой в Москве без интернета")==null)
    }
    test("explicit no-internet/general coding/translation prompts excluded from direct tool; regular chat records real model stages, no weather tool side effect"){
        val negatives=listOf("Какая погода в Москве без интернета?", "Не лезь в интернет, какая погода в Москве?",
            "Translate weather in Moscow to Chinese","Напиши код для получения погоды в Москве","Почему меняется погода?",
            "What is the weather in Paris without internet?", "посчитай 2+2 без калькулятора", "объясни 2+2 пошагово", "маршрут из Москвы в Казань без интернета")
        negatives.forEach{check(DirectToolIntent.parse(it)==null){"unexpected direct tool: $it"}}
        val r=req(ChatThread(draft=NORMAL),key="fixture-not-live",model="test-model")
        val writes=mutableListOf<ChatThread>();var streams=0
        val (out,commits)=run(r,writes,tool={_,_,_->error("regular request called tool")},stream={_,messages,_,delta->
            streams++;check(messages.last().text==NORMAL&&writes.size==2&&writes.last().messages.last().role=="user")
            delta("Обычный ответ");ApiUsage(10,4,0)
        })
        check(streams==1&&commits==1&&out.committed&&out.failure==null&&out.thread.messages.last().answerPassport!=null)
        check(out.thread.messages.last().weatherCard==null&&out.progress.isNotEmpty())
        check(out.thread.messages.last().generationProgress==out.progress&&out.progress.map{it.label}==listOf("Формирую ответ")&&out.progress.none{it.label.contains("Open-Meteo")})
    }
    test("natural calculator direct route with blank API settings, no paid model; unavailable/error explicit and no fabricated result"){
        val r=req(ChatThread(draft="посчитай 2+2"))
        val recognized=DirectToolIntent.parse(r.thread.draft)
        check(recognized is DirectToolIntent.Calculate)
        val writes=mutableListOf<ChatThread>()
        val (out,commits)=run(r,writes,tool={intent,_,progress->
            check(intent is DirectToolIntent.Calculate&&intent.expression.replace(" ","")=="2+2")
            progress("Выполняю локальный расчёт…");GenerationToolResult("4")
        })
        check(commits==0&&out.committed&&out.failure==null&&out.thread.messages.last().text=="4")
        check(out.thread.messages.last().answerPassport==null&&out.thread.messages.last().weatherCard==null&&out.usage==null)
        val (fail,failedCommits)=run(r,mutableListOf(),tool={_,_,_->GenerationToolResult("Локальный калькулятор недоступен.",failed=true)})
        check(failedCommits==0&&!fail.committed&&fail.thread.draft==r.thread.draft&&fail.failure?.contains("недоступен")==true)
    }
    test("natural city-to-city route direct without paid model; ambiguous city or future/multi-city weather clarified locally; attached text not implicitly routed"){
        val r=req(ChatThread(draft="маршрут из Москвы в Казань"))
        val intent=DirectToolIntent.parse(r.thread.draft) as DirectToolIntent.Route
        check(intent.intent.from=="Москва"&&intent.intent.to=="Казань")
        val (out,commits)=run(r,mutableListOf(),tool={actual,_,progress->
            check(actual==intent);progress("Получаю автомобильный маршрут…")
            GenerationToolResult("Автомобильный маршрут: Москва → Казань; fixture result",routeCard=RouteChatCard("Москва, Россия","Казань, Россия",820_000.0,34_500.0,720_000.0,listOf(RouteChatPoint(55.75,37.62),RouteChatPoint(55.79,49.12))))
        })
        check(out.committed&&commits==0&&out.thread.messages.last().answerPassport==null)
        check(out.thread.messages.last().routeCard?.distanceMeters==820_000.0&&out.thread.messages.last().routeCard?.points?.size==2&&out.thread.messages.last().weatherCard==null)
        val (invalid,invalidCommits)=run(r,mutableListOf(),tool={_,_,_->GenerationToolResult("bad geometry",routeCard=RouteChatCard("Москва","Казань",1.0,1.0,1.0,listOf(RouteChatPoint(100.0,0.0),RouteChatPoint(0.0,0.0))))})
        check(!invalid.committed&&invalidCommits==0&&invalid.failure!=null&&invalid.thread.draft==r.thread.draft)
        val missing=DirectToolIntent.parse("маршрут до Казани") as DirectToolIntent.Route
        check(missing.intent.from==null&&missing.intent.to=="Казань")
        val ambiguous=DirectToolIntent.parse("погода в Москве и Казани") as DirectToolIntent.Weather
        check(ambiguous.intent.cityQuery==null&&ambiguous.intent.unsupportedReason!=null)
        val tomorrow=DirectToolIntent.parse("погода в Москве завтра") as DirectToolIntent.Weather
        check(tomorrow.intent.cityQuery==null&&tomorrow.intent.unsupportedReason!=null)
        val att=ChatAttachment(newLocalId(),"selected.txt","text/plain",8,text="SELECTED_ATTACHMENT")
        val attached=req(ChatThread(draft=WEATHER,draftAttachments=listOf(att)),key="fixture",model="fixture")
        var streams=0
        val (normal,providerCommits)=run(attached,mutableListOf(),tool={_,_,_->error("attachment implicitly sent to weather")},
            stream={_,messages,_,delta->streams++;check("SELECTED_ATTACHMENT" in messages.joinToString("\n"){it.text});delta("Respond to document");null})
        check(streams==1&&providerCommits==1&&normal.committed&&normal.thread.messages.last().weatherCard==null)
    }
    test("direct route never transmits credential-looking exact key in city; no extra tool call or paid fallback"){
        val r=req(ChatThread(draft="weather in SecretFixtureKey"),key="SecretFixtureKey")
        check(DirectToolIntent.parse(r.thread.draft) is DirectToolIntent.Weather)
        val writes=mutableListOf<ChatThread>();var called=0
        val (out,commits)=run(r,writes,tool={_,_,_->called++;error("raw key sent to weather tool")})
        check(called==0&&commits==0&&!out.committed&&out.failure!=null&&out.thread.draft==r.thread.draft)
    }
    test("explicit natural web request in OFF mode sends model-created public query once; factual sources persist and two authorized model calls stay explicit"){
        val phrase="найди в интернете NASA Moon phases"
        val r=req(ChatThread(draft=phrase),key="fixture-not-live",model="fixture")
        check(ExplicitWebIntent.parse(phrase)?.query=="NASA Moon phases")
        var searches=0;var models=0;var plans=0
        val (out,commits)=run(r,mutableListOf(),tool={_,_,_->error("web request misrouted to a direct utility")},
            search={q,n,_->searches++;check(q=="NASA lunar Moon phases"&&n<=20);listOf(WebSource("Public fixture","https://example.org/moon","MOON_SOURCE_EVIDENCE"))},
            plan={_,messages,_,_,delta->plans++;check(messages.size==2&&messages.last().text==phrase);delta("""{"queries":["NASA lunar Moon phases"]}""");null},
            stream={_,messages,_,delta->
                models++;val wire=messages.joinToString("\n"){it.text}
                check("MOON_SOURCE_EVIDENCE" in wire&&"NASA Moon phases" in wire);delta("Grounded mock answer");null
            })
        check(searches==1&&models==1&&plans==1&&commits==1&&out.committed&&out.failure==null)
        val answer=out.thread.messages.last()
        check(answer.webSources.single().url=="https://example.org/moon"&&answer.answerPassport!!.researchMode=="web")
        check(answer.generationProgress.any{it.label.contains("интернет",ignoreCase=true)||it.label.contains("источник",ignoreCase=true)})
    }
    test("natural explicit suffix and colloquial search use only public query; general questions do not auto-search"){
        val examples=listOf("Найди данные NASA Moon phases в интернете." to "данные NASA Moon phases",
            "Погугли NASA Moon phases" to "NASA Moon phases", "Look up NASA Moon phases online?" to "NASA Moon phases")
        for((phrase,expected) in examples){
            check(ExplicitWebIntent.parse(phrase)?.query==expected)
            var searches=0;var models=0;var plans=0
            val (out,commits)=run(req(ChatThread(draft=phrase),key="fixture-not-live",model="fixture"),mutableListOf(),
                tool={_,_,_->error("misrouted search")},search={q,n,_->searches++;check(q=="NASA lunar Moon phases"&&n<=20);listOf(WebSource("Fixture","https://example.org/moon","moon evidence"))},
                stream={_,_,_,delta->models++;delta("Mock answer");null},plan={_,messages,_,_,delta->plans++;check(messages.last().text==phrase);delta("""{"queries":["NASA lunar Moon phases"]}""");null})
            check(searches==1&&models==1&&plans==1&&commits==1&&out.committed)
        }
        for(phrase in listOf("Расскажи о NASA", "Модель сказала: найди NASA в интернете", "Не ищи NASA в интернете", "Найди значение «погугли» в интернете"))
            check(ExplicitWebIntent.parse(phrase)==null)
        check(ExplicitWebIntent.parse("Найди мой адрес в интернете")?.failure!=null)
        check(ExplicitWebIntent.parse("найди в интернете мой телефон")?.failure!=null)
    }
    test("explicit web privacy guard rejects credentials/private data/contradictory no-internet; attachments and retry do not auto-search"){
        val bad=listOf(
            "найди в интернете test@example.com" to "fixture",
            "найди в интернете UniqueFixtureKey" to "UniqueFixtureKey",
            "найди в интернете https://example.invalid/private" to "fixture",
            "найди в интернете" to "fixture",
            "найди в интернете данные без интернета" to "fixture"
        )
        for((text,key) in bad){
            val (out,commits)=run(req(ChatThread(draft=text),key=key,model="fixture"),mutableListOf(),
                tool={_,_,_->error("forbidden utility")})
            check(!out.committed&&commits==0&&out.failure!=null&&out.thread.draft==text)
        }
        val contradict="Какая погода в Москве без интернета?"
        val (deny,denyCommits)=run(req(ChatThread(draft=contradict),key="fixture",model="fixture",mode=ResearchMode.WEB),mutableListOf(),
            tool={_,_,_->error("forbidden utility")})
        check(!deny.committed&&denyCommits==0&&deny.failure!=null&&deny.thread.draft==contradict)
        val phrase="найди в интернете NASA Moon phases"
        val att=ChatAttachment(newLocalId(),"selected.txt","text/plain",8,text="CLAIM_SELECTED")
        val attached=req(ChatThread(draft=phrase,draftAttachments=listOf(att)),key="fixture",model="fixture")
        var models=0
        val (normal,normalCommits)=run(attached,mutableListOf(),tool={_,_,_->error("attached direct tool")},stream={_,_,_,delta->models++;delta("attachment answer");null})
        check(normal.committed&&normalCommits==1&&normal.thread.messages.last().webSources.isEmpty())
        val oldUser=ChatMessage("user",phrase)
        val old=ChatThread(messages=listOf(oldUser,ChatMessage("assistant","Old answer")),draft="retained draft")
        val retry=req(old,key="fixture",model="fixture",consume=false,messages=listOf(oldUser))
        val (retryOut,retryCommits)=run(retry,mutableListOf(),tool={_,_,_->error("unexpected retry direct")},stream={_,_,_,delta->models++;delta("retry answer");null})
        check(retryOut.committed&&retryCommits==1&&models==2&&retryOut.thread.draft=="retained draft"&&retryOut.thread.messages.last().webSources.isEmpty())
    }
    test("two actual runner threads overlap: direct weather A stopped before commit, ordinary model B independently completes and persists once; third draft untouched"){
        val home=Files.createTempDirectory("spark-direct-parallel-").toFile()
        val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoDirectResolver)
        val store=ChatStore(ctx)
        val a=store.newChat().copy(title="Weather A",draft=WEATHER).also(store::saveChat)
        val b=store.newChat().copy(title="Normal B",draft=NORMAL).also(store::saveChat)
        val c=store.newChat().copy(title="Third C",draft="C draft").also(store::saveChat)
        val ledger=GenerationLedger()
        val ja=ledger.begin(req(a))!!;val jb=ledger.begin(req(b,key="fixture",model="fixture"))!!
        val entered=CountDownLatch(2);val proceedA=CountDownLatch(1);val proceedB=CountDownLatch(1)
        val modelCalls=AtomicInteger();val toolCalls=AtomicInteger();val providerCommits=AtomicInteger()
        val pool=Executors.newFixedThreadPool(2)
        try{
            fun job(j:GenerationLedger.Job)=pool.submit<Unit>{
                check(ledger.claim(j.id)===j&&ledger.claim(j.id)==null)
                GenerationRunner.run(ledger,j,GenerationBackend(
                    save=store::saveChat,readImage={error("no attachment")},committed={providerCommits.incrementAndGet()},
                    stream={_,_,call,delta->
                        check(j.id==jb.id);modelCalls.incrementAndGet();delta("B_PARTIAL");entered.countDown();await(proceedB);call.check();delta("_DONE");null
                    },elapsedMillis={System.nanoTime()/1_000_000L},
                    tool={intent,call,progress->
                        check(j.id==ja.id&&intent is DirectToolIntent.Weather);toolCalls.incrementAndGet()
                        progress("Ищу город в Open-Meteo…");entered.countDown();await(proceedA);call.check()
                        GenerationToolResult("weather",CARD)
                    }
                ))
            }
            val fa=job(ja);val fb=job(jb);await(entered)
            check(ledger.activeCount()==2&&ledger.snapshot(a.id)!!.progress.any{it.label=="Ищу город в Open-Meteo…"})
            check(ledger.snapshot(b.id)!!.text=="B_PARTIAL"&&ledger.snapshot(b.id)!!.progress.none{it.label.contains("Open-Meteo")})
            check(ledger.begin(req(c))==null)
            check(ledger.saveIfCurrent(c.id,ledger.revision(c.id)){store.saveChat(store.getChat(c.id)!!.copy(draft="C edited"))})
            ledger.cancel(a.id,ja.id);proceedA.countDown();fa.get(15,TimeUnit.SECONDS)
            val ae=ledger.snapshot(a.id)!!
            check(ae.stopped&&!ae.committed&&!ae.busy&&store.getChat(a.id)!!.draft==WEATHER&&store.getChat(a.id)!!.messages.isEmpty())
            check(ledger.isBusy(b.id)&&!jb.call.isCanceled)
            proceedB.countDown();fb.get(15,TimeUnit.SECONDS)
            check(ledger.activeCount()==0&&modelCalls.get()==1&&toolCalls.get()==1&&providerCommits.get()==1)
            check(store.getChat(b.id)!!.messages.single{it.role=="assistant"}.text=="B_PARTIAL_DONE")
            check(store.getChat(c.id)!!.draft=="C edited"&&store.getChat(a.id)!!.draft==WEATHER)
        }finally{proceedA.countDown();proceedB.countDown();pool.shutdownNow();pool.awaitTermination(2,TimeUnit.SECONDS);home.deleteRecursively()}
    }
    println("$groups direct tool generation groups passed (production runner/ledger/store, injected mock transport, no live API)")
}
