package dev.lumen.chat
fun main(){
 val examples=mapOf("скажи какая погода в Москве" to "Москва","Какая сейчас погода в Москве?" to "Москва","погода в Бузулуке сегодня" to "Бузулук","Покажи прогноз погоды в Санкт-Петербурге" to "Санкт-Петербург","What's the weather in Moscow today?" to "Москва","Weather in London" to "Лондон")
 examples.forEach{(q,city)->check(WeatherIntent.parse(q)?.cityQuery==city){"Failed: $q -> ${WeatherIntent.parse(q)}"}}
 listOf("Не ищи погоду в Москве","Погода в Москве без интернета","представь погоду в Москве","погода в Москве вчера","расскажи о погоде в Москве","напиши рассказ про погоду в Москве","weather in London without internet","Погода в Москве, сделай что-то","погода в Москве\nи покажи карту").forEach{check(WeatherIntent.parse(it)==null){"Overmatch: $it"}}
 check(WeatherIntent.parse("погода")?.cityQuery==null && WeatherIntent.parse("погода")!=null);check(WeatherIntent.parse("погода у меня")!=null)
 check(WeatherIntent.parse("погода в Москве на завтра")?.unsupportedReason!=null);check(WeatherIntent.parse("погода в Москве и Казани")?.unsupportedReason!=null);check(WeatherIntent.parse("погода в Москве, Россия")?.qualifiers==listOf("Россия"))
 check(WeatherIntent.parse("погода в Москве каждый день")?.unsupportedReason!=null)
 check(WeatherIntent.parse("каждый день в 7 утра присылай погоду в Москве")?.unsupportedReason!=null)
 val prefill=WeatherIntent.schedulePrefill("каждый день в 7 утра присылай погоду в Москве")!!
 check(prefill.city=="Москва"&&prefill.hour==7&&prefill.minute==0)
 check(WeatherIntent.schedulePrefill("каждый день в 7 вечера присылай погоду в Москве")?.hour==19)
 check(WeatherIntent.schedulePrefill("каждый день в 7 утра присылай погоду в Москве без интернета")==null)
 val malformed=org.json.JSONObject("""{"results":[{"id":99,"name":"Bad <script>","latitude":55,"longitude":37},{"id":98,"name":"Valid Place","latitude":55,"longitude":37}]}""")
 check(AgentWeather.parseCities(malformed).single().id==98L)
 val city=WeatherCity(1,"Москва","Москва","Россия",55.0,37.0)
 val same=WeatherCity(2,"Москва","Другая область","Россия",45.0,38.0)
 val fuzzy=WeatherCity(3,"Московский","","Россия",51.0,30.0)
 val sample=WeatherForecast(city,1000,"2026-12-01T10:00",2.0,1.0,3,80.0,9.0,-2.0,3.0,30.0,"Europe/Moscow")
 var searches=0;var forecasts=0
 fun resolve(intent:WeatherIntent,selected:WeatherCity?,choices:List<WeatherCity>)=WeatherChatTool.resolve(intent,selected,{q->check(q=="Москва");searches++;choices},{c->check(c.id==1L);forecasts++;sample})
 val intent=WeatherIntent.parse("скажи какая погода в Москве")!!
 val result=resolve(intent,null,listOf(city,fuzzy));check(result is WeatherChatResult.Forecast);check(result.card?.timeZone=="Europe/Moscow");check(result.text.contains("Open-Meteo"));check(searches==1&&forecasts==1)
 check(resolve(intent,null,listOf(city,same)) is WeatherChatResult.Clarify);check(forecasts==1)
 check(resolve(intent,null,listOf(fuzzy)) is WeatherChatResult.Clarify);check(forecasts==1)
 check(resolve(WeatherIntent.parse("Погода в Москве, Москва")!!,null,listOf(city,same)) is WeatherChatResult.Forecast)
 check(resolve(WeatherIntent(null),null,emptyList()) is WeatherChatResult.Clarify);check(searches==4)
 check(resolve(WeatherIntent(null),city,emptyList()) is WeatherChatResult.Forecast);check(forecasts==3)
 check(resolve(WeatherIntent(null,"Unsupported"),null,emptyList()) is WeatherChatResult.Unavailable);check(searches==4&&forecasts==3)
 // The original Moscow failure: same names are real, but a dominant capital wins.
 val ru=city.copy(population=12_000_000L,featureCode="PPLC",countryCode="RU")
 val idaho=WeatherCity(20,"Москва","Айдахо","США",46.0,-117.0,25000L,"PPLA2","US")
 val penn=WeatherCity(21,"Москва","Пенсильвания","США",41.0,-75.0,2000L,"PPL","US")
 val tajik=WeatherCity(22,"Москва","","Таджикистан",38.0,69.0,null,"PPLA2","TJ")
 val tver=WeatherCity(23,"Москва","Тверская область","Россия",57.0,36.0,300L,"PPL","RU")
 val list=listOf(idaho,penn,tajik,tver,ru) // never rely on provider array order
 check(WeatherCityRanking.rank("Москва",emptyList(),list).selected==ru)
 check(WeatherCityRanking.rank("Москва",listOf("Россия"),list).selected==ru)
 check(WeatherCityRanking.rank("Москва",listOf("RU"),list).selected==ru)
 check(WeatherCityRanking.rank("Москва",listOf("США","Айдахо"),list).selected==idaho)
 check(WeatherCityRanking.rank("Москва",listOf("США"),list).selected==null)
 val comparable=listOf(ru.copy(population=800000L,featureCode="PPL"),idaho.copy(population=650000L),penn,tajik,tver)
 val uncertain=WeatherCityRanking.rank("Москва",emptyList(),comparable)
 check(uncertain.selected==null&&uncertain.suggestions.size==3)
 val unknown=listOf(ru.copy(population=null,featureCode=""),idaho.copy(population=null,featureCode=""))
 check(WeatherCityRanking.rank("Москва",emptyList(),unknown).selected==null)
 check(WeatherIntent.followup("Москва, Россия")?.qualifiers==listOf("Россия"))
 check(WeatherIntent.followup("Москва без интернета")==null);check(WeatherIntent.followup("спасибо большое")==null);check(WeatherIntent.followup("завтра")==null)
 val decoded=WeatherCity.parse(org.json.JSONObject("""{"id":99,"name":"Москва","latitude":55,"longitude":37,"population":12000000,"feature_code":"PPLC","country_code":"RU"}"""))
 check(decoded.population==12_000_000L&&decoded.featureCode=="PPLC"&&decoded.countryCode=="RU")
 var called:WeatherCity?=null
 val real=WeatherChatTool.resolve(intent,null,{list}){picked->called=picked;sample.copy(city=picked)}
 check(real is WeatherChatResult.Forecast&&called==ru)
 val ambiguity=WeatherChatTool.resolve(intent,null,{comparable}){error("must not fetch uncertain forecast")}
 check(ambiguity is WeatherChatResult.Clarify&&ambiguity.cities.size==3)
 // Buzuluk regression: API may return municipal/city/settlement IDs with the same label.
 val buz=WeatherCity(100,"Бузулук","Оренбургская область","Россия",52.78,52.26,86_000L,"PPLA2","RU","город Бузулук")
 val bNearby=buz.copy(id=101,latitude=52.79,longitude=52.27,population=null,featureCode="PPLX",admin2="Бузулукский район")
 val bUnknown=buz.copy(id=102,latitude=52.80,longitude=52.28,population=null,featureCode="PPL",admin2="")
 val bFar=buz.copy(id=103,latitude=53.16,longitude=52.28,population=null,featureCode="PPL",admin2="Другой район")
 val bFarSmall=buz.copy(id=104,latitude=53.20,longitude=52.30,population=120L,featureCode="PPL",admin2="Другой район")
 val nearList=listOf(bUnknown,bNearby,buz)
 val farList=listOf(bFar,bFarSmall,buz)
 val qualified=WeatherIntent.parse("Погода в Бузулук, Оренбургская область, Россия")!!
 val ordinary=WeatherIntent.parse("Погода в Бузулуке")!!
 check(qualified.cityQuery=="Бузулук"&&qualified.qualifiers==listOf("Оренбургская область","Россия"))
 for(candidates in listOf(nearList,farList)){
   for(request in listOf(qualified,ordinary)){
     var picked:WeatherCity?=null
     val response=WeatherChatTool.resolve(request,null,{q->check(q=="Бузулук");candidates}){c->picked=c;sample.copy(city=c)}
     check(response is WeatherChatResult.Forecast&&picked?.id==buz.id){"Buzuluk failed: $response"}
   }
 }
 // Genuine distant same-name towns with comparable populations are not silently merged.
 val twin=buz.copy(id=105,latitude=53.8,longitude=52.3,population=80_000L,featureCode="PPLA2",admin2="Другой район")
 val genuine=WeatherCityRanking.rank("Бузулук",qualified.qualifiers,listOf(twin,buz))
 check(genuine.selected==null&&genuine.suggestions.size==2&&genuine.suggestions.map{it.label}.distinct().size==2)
 val choice=genuine.suggestions.first{it.id==twin.id}
 val follow=WeatherIntent.followup(choice.label)!!
 check(follow.qualifiers.size==3&&WeatherCityRanking.rank(follow.cityQuery!!,follow.qualifiers,listOf(twin,buz)).selected?.id==twin.id)
 val noDistrict=twin.copy(admin2="")
 val noDistrictA=buz.copy(admin2="")
 val unresolved=WeatherCityRanking.rank("Бузулук",qualified.qualifiers,listOf(noDistrict,noDistrictA))
 check(unresolved.selected==null&&unresolved.unresolvedSameLabel&&unresolved.suggestions.isEmpty())
 val honest=WeatherChatTool.resolve(qualified,null,{listOf(noDistrict,noDistrictA)}){error("uncertain location should not fetch")}
 check(honest is WeatherChatResult.Clarify&&honest.text.contains("повторять")&&honest.cities.isEmpty())
 // Distinct near towns with documented differing districts and both substantial populations.
 val nearTwin=twin.copy(latitude=52.90,longitude=52.26)
 val nearbyReal=WeatherCityRanking.rank("Бузулук",qualified.qualifiers,listOf(nearTwin,buz))
 check(nearbyReal.selected==null&&nearbyReal.suggestions.size==2)
 // District metadata is actually read from Open-Meteo and qualifier round-trips.
 val parsedDistrict=WeatherCity.parse(org.json.JSONObject("""{"id":123,"name":"Бузулук","latitude":52.78,"longitude":52.26,"country":"Россия","admin1":"Оренбургская область","admin2":"Бузулукский район","admin3":"Городской округ","population":86000,"feature_code":"PPLA2","country_code":"RU"}"""))
 check(parsedDistrict.admin2=="Бузулукский район"&&parsedDistrict.admin3=="Городской округ")
 println("Weather intent/resolve fixtures PASS (RU/EN explicit, private/no-web reject, future/missing, exact/ambiguous/fuzzy, selected city, actual metadata/source)")
}
