package dev.lumen.chat

/** Independent synthetic regression for the user's reported Samsung lookup.
 * Real extraction/router/ranking/runner; controlled weather transport, no network. */
fun main(){
    val city=WeatherCity(80,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000,"PPLA2","RU","город Бузулук")
    val wrong=city.copy(id=81,region="Другой регион",latitude=55.0,longitude=50.0,population=120000)
    val sample=WeatherForecast(city,1000L,"2026-12-23T12:15",1.0,-2.0,3,80.0,10.0,-3.0,2.0,10.0,"Asia/Yekaterinburg")
    val publicGeoCalls=mutableListOf<String>()
    val forecasts=mutableListOf<Long>()
    fun resolve(intent:WeatherIntent,choices:List<WeatherCity> = listOf(wrong,city)):WeatherChatResult =
        WeatherChatTool.resolve(intent,null,{name->
            check(name=="Бузулук"){"Region leaked into geocode request: $name"};publicGeoCalls+=name;choices
        },{place->forecasts+=place.id;sample.copy(city=place)})

    val reported="Оренбургская область Бузулук"
    val forms=listOf(reported,"Оренбургская область, Бузулук","Бузулук Оренбургская область","Бузулук, Оренбургская область")
    for(raw in forms){
        val intent=checkNotNull(WeatherIntent.followup(raw)){"followup failed for $raw"}
        check(intent.cityQuery=="Бузулук"&&intent.qualifiers==listOf("Оренбургская область")){"wrong parsed scope: $intent for $raw"}
        check(resolve(intent) is WeatherChatResult.Forecast&&forecasts.last()==city.id)
    }
    for(raw in forms){
        val intent=checkNotNull(WeatherIntent.parse("Погода в $raw")){"full prompt failed for $raw"}
        check(intent.cityQuery=="Бузулук"&&intent.qualifiers==listOf("Оренбургская область"))
        check(resolve(intent) is WeatherChatResult.Forecast&&forecasts.last()==city.id)
    }
    for(raw in listOf("г. Бузулук, Оренбургская обл.", "Бузулук в Оренбургской области", "Оренбургской области Бузулуке")){
        val intent=checkNotNull(WeatherIntent.followup(raw)){"inflected/abbreviated form failed for $raw"}
        check(intent.cityQuery=="Бузулук"&&intent.qualifiers.isNotEmpty())
        check(resolve(intent) is WeatherChatResult.Forecast&&forecasts.last()==city.id)
    }
    println("PASS exact Samsung phrase and equivalent qualified followup/full forms: only extracted city geocoded, region checked locally")

    val wanted=WeatherIntent.followup(reported)!!
    val n=forecasts.size
    val missing=resolve(wanted,listOf(wrong))
    check(missing is WeatherChatResult.Clarify&&missing.card==null&&forecasts.size==n)
    check(resolve(wanted,emptyList()) is WeatherChatResult.Clarify&&forecasts.size==n)
    println("PASS absent/wrong-region result cannot produce a forecast for the wrong town")

    val genuine=ChatMessage("assistant","Для какого города нужен прогноз?",awaitingWeatherCity=true)
    val antecedent=ChatMessage("user","Какая погода?")
    val latest=ChatMessage("user",reported)
    check(DirectToolIntent.parse(listOf(antecedent,genuine.copy(awaitingWeatherCity=false),latest))==null)
    check(DirectToolIntent.parse(listOf(latest))==null)
    check(DirectToolIntent.parse(listOf(antecedent,genuine,latest.copy(attachments=listOf(ChatAttachment(newLocalId(),"x.txt","text/plain",1,"SENSITIVE")))))==null)
    // Authentic typed continuation in permanent Agent can execute without a provider key/model.
    val fakeScope=AgentProfile("00000000-0000-4000-8000-000000000001","00000000-0000-4000-8000-000000000002")
    val thread=ChatThread(id=fakeScope.chatId,projectId=fakeScope.projectId,draft=reported,
        messages=listOf(antecedent,genuine))
    val endpoint="https://qa-synthetic.invalid/v1"
    val req=GenerationRequest(thread,thread.messages+latest,thread.title,true,ChatSettings(model="",contextTokens=8192),ApiConfig(endpoint,""),
        null,true,"PRIVATE_AGENT_MEMORY_NEVER_GEOCODED",researchMode=ResearchMode.OFF,projectScope=fakeScope.projectId,
        memoryEndpoint=endpoint,projectInstructions="PRIVATE_INSTRUCTION_NEVER_GEOCODED")
    val saved=mutableListOf<ChatThread>()
    val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    var executed=0
    GenerationRunner.run(ledger,job,GenerationBackend(save={saved+=it},readImage={error("no attachment")},
        committed={error("no paid provider commit")},stream={_,_,_,_->error("no model")},elapsedMillis={100L},
        search={_,_,_->error("no public web search")},tool={tool,call,_->
            call.check();executed++
            val actual=resolve((tool as DirectToolIntent.Weather).intent)
            GenerationToolResult(actual.text,weatherCard=actual.card,awaitingWeatherCity=actual is WeatherChatResult.Clarify)
        }))
    val terminal=ledger.snapshot(thread.id)!!
    check(executed==1&&!terminal.busy&&terminal.committed&&terminal.failure==null)
    check(saved.last().messages.last().weatherCard?.location==city.label&&saved.last().messages.last().answerPassport==null)
    check(saved.last().draft.isEmpty()&&saved.last().messages.last().calculatorValue==null)
    check(publicGeoCalls.all{it=="Бузулук"})
    check(WeatherIntent.parse("Погода в Оренбургская область Бузулук без интернета")==null)
    check(WeatherIntent.followup("Оренбургская область Бузулук, отправь данные")==null)
    println("PASS actual Agent-local continuation/commit without API key or model, typed weather card, no forged clarification/attachment or forbidden data spill")
}
