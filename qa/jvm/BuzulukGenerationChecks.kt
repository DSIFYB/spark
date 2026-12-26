package dev.lumen.chat

/** Synthetic place fixtures exercise the actual chat runner -> actual weather
 * intent -> actual geocode ranking/lookup resolver -> typed result. No network. */
private const val ENDPOINT="https://buzuluk-fixture.invalid/v1"
private const val QUERY="Какая погода в Бузулуке?"
private const val FULL="Бузулук, Оренбургская область, Россия"
private val MAIN=WeatherCity(203,"Бузулук","Оренбургская область","Россия",52.78,52.26,86_000L,"PPLA2","RU")
private val NEARBY=listOf(MAIN.copy(id=201,latitude=52.782,longitude=52.265,population=null,featureCode="PPL"),
    MAIN.copy(id=202,latitude=52.785,longitude=52.268,population=8_000L,featureCode="PPLX"),MAIN)
private fun actualForecast(city:WeatherCity)=WeatherForecast(city,System.currentTimeMillis(),"2026-12-23T12:15",-9.0,-13.0,71,81.0,14.0,-15.0,-6.0,25.0,"Asia/Yekaterinburg")

fun main(){
    var groups=0
    fun test(label:String,action:()->Unit){action();groups++;println("PASS: $label")}
    fun request(c:ChatThread)=GenerationRequest(c,c.messages+ChatMessage("user",c.draft),c.title,true,
        ChatSettings(model="",contextTokens=8192),ApiConfig(ENDPOINT,""),null,true,"")
    fun run(c:ChatThread,geocode:(String)->List<WeatherCity>,forecast:(WeatherCity)->WeatherForecast):GenerationSnapshot{
        val req=request(c);val ledger=GenerationLedger();val job=ledger.begin(req)!!;check(ledger.claim(job.id)===job)
        var tools=0;val writes=mutableListOf<ChatThread>()
        GenerationRunner.run(ledger,job,GenerationBackend(save={writes+=it},readImage={error("unexpected attachment")},committed={error("unexpected provider commit")},
            stream={_,_,_,_->error("unexpected paid generation")},elapsedMillis={System.nanoTime()/1_000_000L},
            search={_,_,_->error("unexpected broad web search")},tool={intent,call,progress->
                tools++;val weather=(intent as DirectToolIntent.Weather).intent;call.check()
                val result=try{WeatherChatTool.resolve(weather,null,{q->call.check();progress("Ищу город в Open-Meteo…");geocode(q)},
                    {city->call.check();progress("Получаю прогноз Open-Meteo…");forecast(city)})}
                    catch(e:Exception){call.check();WeatherChatResult.Unavailable("Сервис погоды недоступен. Повтори запрос.")}
                GenerationToolResult(result.text,result.card,failed=result is WeatherChatResult.Unavailable&&weather.unsupportedReason==null,
                    awaitingWeatherCity=result is WeatherChatResult.Clarify)
            }))
        check(tools==1){"direct entrypoint expected one local tool, not model fallback: ${ledger.snapshot(c.id)?.failure}"}
        return checkNotNull(ledger.snapshot(c.id))
    }
    fun assertForecast(out:GenerationSnapshot){
        check(out.committed&&!out.busy&&out.failure==null&&out.usage==null){out.failure.orEmpty()}
        val a=out.thread.messages.last();val card=a.weatherCard?:error("missing factual weather card: ${a.text}")
        check(a.role=="assistant"&&a.answerPassport==null&&!a.awaitingWeatherCity&&card.location==MAIN.label&&card.temperatureC==-9.0&&card.feelsLikeC==-13.0)
        check(a.text.contains("Open-Meteo")&&a.text.contains(MAIN.label))
        check(visibleGenerationProgress(a.generationProgress).map{it.label}==listOf("Ищу город","Получаю прогноз погоды"))
    }
    test("fresh natural Buzuluk weather and explicitly qualified user city route actual ranking and one forecast instead of duplicate labels or paid model"){
        for(q in listOf(QUERY,"Скажи погоду в Бузулуке, Оренбургская область, Россия")){
            var searches=0;var forecasts=0
            val out=run(ChatThread(draft=q),{s->check(s=="Бузулук");searches++;NEARBY}){city->check(city.id==MAIN.id);forecasts++;actualForecast(city)}
            assertForecast(out);check(searches==1&&forecasts==1)
        }
    }
    test("reported region-first city and equivalent forms extract only Buzuluk; exact region filters a stronger wrong-region candidate locally"){
        val wrong=MAIN.copy(id=902,region="Самарская область",population=3_000_000L,featureCode="PPLC",latitude=53.2,longitude=50.1)
        val places=listOf("Оренбургская область Бузулук","Бузулук Оренбургская область","Оренбургская область, Бузулук",
            "г. Бузулук, Оренбургская обл.","Оренбургская обл. город Бузулук","Бузулук в Оренбургской области",
            "Оренбургской области Бузулуке","Бузулуке Оренбургской области","Россия Оренбургская область Бузулук")
        for(place in places){
            val pair=WeatherIntent.cityParts(place)?:error("cannot parse place $place")
            check(pair.first=="Бузулук"&&pair.second.any{WeatherIntent.regionQualificationKey(it)==WeatherIntent.regionQualificationKey(MAIN.region)}){pair}
            for(q in listOf("Погода в $place","Скажи погоду $place")){
                var searches=0;var forecasts=0
                val out=run(ChatThread(draft=q),{s->
                    check(s=="Бузулук");searches++
                    val url=java.net.URL(AgentWeather.searchUrl(s,count=20))
                    val params=url.query.split('&').associate{val(a,b)=it.split('=',limit=2);a to java.net.URLDecoder.decode(b,"UTF-8")}
                    check(url.protocol=="https"&&url.host=="geocoding-api.open-meteo.com"&&url.path=="/v1/search"&&params==mapOf("name" to "Бузулук","count" to "20","language" to "ru","format" to "json"))
                    listOf(wrong)+NEARBY
                }){city->check(city.id==MAIN.id);forecasts++;actualForecast(city)}
                assertForecast(out);check(searches==1&&forecasts==1)
            }
        }
        // Local region matching may also use the exact English provider label.
        val english=MAIN.copy(name="Buzuluk",region="Orenburg Oblast")
        check(WeatherCityRanking.rank("Бузулук",listOf("Оренбургской области"),listOf(wrong,english)).selected?.id==MAIN.id)
        val absent=run(ChatThread(draft="Погода Оренбургская область Бузулук"),{s->check(s=="Бузулук");listOf(wrong)}){error("must not forecast a wrong region")}
        val clarify=absent.thread.messages.last();check(clarify.awaitingWeatherCity&&clarify.weatherCard==null&&clarify.text.contains("указанном регионе")&&!clarify.text.contains("Самарская область"))
    }
    test("after an actual unknown-city weather clarification, bare region-first follow-up works; unrelated bare city cannot trigger lookup"){
        val q="Погода в Бузулуке"
        val out=run(ChatThread(draft=q),{emptyList()}){error("no city forecast")}
        check(out.thread.messages.last().awaitingWeatherCity)
        val place="Оренбургская область Бузулук"
        val resumed=run(out.thread.copy(draft=place),{s->check(s=="Бузулук");NEARBY}){city->actualForecast(city)}
        assertForecast(resumed)
        check(DirectToolIntent.parse(listOf(ChatMessage("user",place)))==null)
        check(DirectToolIntent.parse(listOf(ChatMessage("user","Расскажи о климате"),ChatMessage("assistant","Уточни город."),ChatMessage("user",place)))==null)
        check(WeatherIntent.cityParts("Бузулук Оренбургская область Самара")==null)
        check(WeatherIntent.cityParts("Россия Оренбургская область")==null)
        check(WeatherIntent.cityParts("Оренбургская область Бузулук, Самарская область")==null)
    }
    test("actual prior local duplicate-city clarification + user sent full Buzuluk label proceeds through same local resolver, no API credentials or repeated menu"){
        val oldUser=ChatMessage("user",QUERY)
        val oldAnswer=ChatMessage("assistant","Какой город ты имеешь в виду? Например: «Погода в $FULL».\n• $FULL\n• $FULL\n• $FULL",awaitingWeatherCity=true)
        val thread=ChatThread(messages=listOf(oldUser,oldAnswer),draft=FULL)
        var picked:WeatherCity?=null
        val out=run(thread,{q->check(q=="Бузулук");NEARBY}){city->picked=city;actualForecast(city)}
        assertForecast(out);check(picked?.id==MAIN.id)
        check(out.thread.messages.take(2)==thread.messages&&out.thread.messages[2].text==FULL)
        check(DirectToolIntent.parse(listOf(ChatMessage("user",FULL)))==null)
    }
    test("genuinely distant same-named places remain ambiguous, no forecast fetched or fabricated weather; transport failure preserves the draft"){
        val other=MAIN.copy(id=205,latitude=55.6,longitude=54.7,population=82_000L,featureCode="PPLA2")
        var looked=0
        val ambiguous=run(ChatThread(draft=QUERY),{NEARBY+other}){looked++;error("must not forecast distant ambiguity")}
        check(ambiguous.committed&&ambiguous.failure==null&&looked==0&&ambiguous.thread.messages.last().weatherCard==null)
        val msg=ambiguous.thread.messages.last();check(msg.awaitingWeatherCity&&msg.answerPassport==null)
        val labels=msg.text.lines().filter{it.startsWith("• ")};check((labels.size>=2&&labels.distinct().size==labels.size)||(labels.isEmpty()&&msg.text.contains("разные места с одинаковым названием")&&msg.text.contains("Укажи район"))){"duplicate indistinguishable labels or unclear geography: ${msg.text}"}
        val failed=run(ChatThread(draft=QUERY),{NEARBY}){throw java.io.IOException("synthetic weather transport failure")}
        check(!failed.committed&&failed.thread.draft==QUERY&&failed.thread.messages.isEmpty()&&failed.failure?.contains("недоступен")==true)
    }
    println("$groups full Buzuluk direct-generation groups passed (production runner + actual weather resolver/ranking, only synthetic weather/geocode data)")
}
