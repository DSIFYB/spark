package dev.lumen.chat

/** Focused deterministic checks for the real conversational/schedule entry points. */
fun main(){
    val natural=mapOf("Погода Москва" to "Москва","Сколько градусов в Москве?" to "Москва","Температура воздуха в Бузулуке" to "Бузулук","Как погода в Москве?" to "Москва","Погода, Бузулук" to "Бузулук")
    natural.forEach{(q,city)->check(WeatherIntent.parse(q)?.cityQuery==city){"Natural weather $q -> ${WeatherIntent.parse(q)}"}}
    listOf("Расскажи о погоде Москва","Погода Москва без интернета","Погода Москва, напиши код","Представь погоду Москва","Сколько градусов в Москве без интернета","Температура тела","Сколько градусов 25+30").forEach{check(WeatherIntent.parse(it)==null){"Unexpected local tool: $it"}}
    check(WeatherIntent.parse("Сколько градусов в Москве завтра?")?.unsupportedReason!=null)
    check(WeatherIntent.parse("Погода Москва завтра")?.unsupportedReason!=null)
    val s=WeatherIntent.schedulePrefill("Присылай погоду в Москве, Айдахо, США каждый день в 7:30 утра.")!!
    check(s.city=="Москва, Айдахо, США"&&s.hour==7&&s.minute==30){s.toString()}
    check(WeatherIntent.cityParts(s.city!!)?.second==listOf("Айдахо","США"))
    check(WeatherIntent.schedulePrefill("Погода в Бузулуке каждый день.")?.city=="Бузулук")
    check(WeatherIntent.schedulePrefill("Присылай погоду в Москве без интернета каждый день в 7")==null)
    check(WeatherIntent.schedulePrefill("Настрой ежедневный прогноз погоды в Москве в 7:15")?.let{it.city=="Москва"&&it.hour==7&&it.minute==15}==true)
    check(WeatherIntent.schedulePrefill("Weather in London every evening at 7 pm")?.let{it.city=="Лондон"&&it.hour==19}==true)
    for(prompt in listOf("Что такое ежедневный прогноз погоды?", "Я читаю прогноз погоды в Москве каждый день.",
        "Не присылай прогноз погоды в Москве каждый день!", "Объясни, почему погода в Москве меняется каждый день.",
        "Каждый день погода в Москве меняется?", "Я написал: присылай погоду в Москве ежедневно")){
        check(!WeatherIntent.isScheduleRequest(prompt)&&WeatherIntent.parse(prompt)==null){"Unexpected schedule action: $prompt"}
    }
    for(prompt in listOf("Напомни прогноз погоды в Москве завтра в 7",
        "Присылай погоду в Москве в 7:66 каждый день", "Присылай погоду в Москве в 18 утра каждый день",
        "Присылай погоду в Москве каждый день в 7 и в 8", "Присылай погоду в Москве и Казани каждый день в 7")){
        check(WeatherIntent.schedulePrefill(prompt)==null&&WeatherIntent.parse(prompt)?.unsupportedReason?.startsWith("Настраивается один прогноз") == true){"Unexpected daily prefill: $prompt"}
    }
    val moscow=WeatherCity(1,"Москва","Москва","Россия",55.75,37.61,12_000_000L,"PPLC","RU")
    val idaho=WeatherCity(2,"Москва","Айдахо","США",46.73,-117.0,25_000L,"PPLA2","US")
    val parts=WeatherIntent.cityParts(s.city!!)!!
    check(WeatherCityRanking.rank(parts.first,parts.second,listOf(moscow,idaho)).selected==idaho)
    check(WeatherCityRanking.rank("Москва",emptyList(),listOf(moscow,idaho)).selected==moscow)
    val route=RouteIntent.parse("Маршрут Бузулук — Самара")!!
    check(route.from=="Бузулук"&&route.to=="Самара")
    val regionRoute=RouteIntent.parse("Маршрут Оренбургская область Бузулук — Самара Самарская область")!!
    check(regionRoute.from=="Бузулук, Оренбургская область"&&regionRoute.to=="Самара, Самарская область")
    val bz=WeatherCity(100,"Бузулук","Оренбургская область","Россия",52.78,52.26,86000L,"PPLA2","RU")
    val samara=WeatherCity(200,"Самара","Самарская область","Россия",53.2,50.1,1_000_000L,"PPLA","RU")
    val wrong=bz.copy(id=110,region="Самарская область",population=2_000_000,latitude=53.3)
    var actualRoads=0
    val result=RouteChatTool.resolve(regionRoute,{q->when(q){"Бузулук"->listOf(wrong,bz);"Самара"->listOf(samara);else->error("sent region to geocoder: $q")}},
        {a,b->check(a==RoutePoint(bz.latitude,bz.longitude)&&b==RoutePoint(samara.latitude,samara.longitude));actualRoads++;RoadRoute(100_000.0,7200.0,listOf(a,b))})
    check(actualRoads==1&&result.card!=null)
    val rejected=RouteChatTool.resolve(regionRoute,{q->check(q=="Бузулук");listOf(wrong)},{_,_->error("wrong region route")})
    check(rejected.card==null&&"указанном регионе" in rejected.text)
    check(WeatherIntent.schedulePrefill("Присылай погоду Оренбургская область Бузулук каждый день в 7")?.city=="Бузулук, Оренбургская область")
    val kazan=WeatherIntent.cityParts("Нижегородская область Нижний Новгород")!!
    check(kazan.first=="Нижний Новгород"&&kazan.second==listOf("Нижегородская область"))
    check(WeatherIntent.cityParts("Ростов-на-Дону Ростовской обл.")?.first=="Ростов-на-Дону")
    check(WeatherIntent.regionQualificationKey("Краснодарский край")==WeatherIntent.regionQualificationKey("Краснодарском крае"))
    check(RouteIntent.parse("Маршрут Бузулук — Самара без интернета")==null)
    val clarify=RouteChatTool.resolve(RouteIntent.parse("Маршрут до Самары")!!,{error("no geocode with missing origin")},{_,_->error("no road call")})
    check(clarify.card==null&&clarify.text.contains("Самара"))
    check(WeatherProviderFailure(429).safeMessage.contains("частоту"))
    check(WeatherProviderFailure(403).safeMessage.contains("403"))
    println("PASS Agent UX: concise real tool intents, schedule qualifier + time retention, exact ranked city, no-web/mixed denial, missing route origin no network, truthful error labels")
}
