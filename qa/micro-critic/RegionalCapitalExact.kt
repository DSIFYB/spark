package dev.lumen.chat

/** Only synthetic public geography is retained in the test. Optional captured
 * public response files remain outside the repo and are parsed in place. */
fun main(args:Array<String>){
    val top=WeatherCity(1,"Тула","Тульская область","Россия",54.2,37.6,482873,"PPLA","RU")
    val villageA=WeatherCity(2,"Тула","Новосибирская область","Россия",54.9,82.5,null,"PPL","RU")
    val villageB=WeatherCity(3,"Тула","Ульяновская область","Россия",54.3,48.4,null,"PPLL","RU")
    val fixture=listOf(top,villageA,villageB)
    fun rank(cities:List<WeatherCity>,qualifiers:List<String> = listOf("Россия"))=WeatherCityRanking.rank("Тула",qualifiers,cities)
    for(q in listOf("Россия","RU","Russia")){
        check(rank(fixture,listOf(q)).selected==top)
        check(rank(fixture.reversed(),listOf(q)).selected==top)
    }
    check(rank(fixture,emptyList()).selected==null) // no newly introduced cross-country guessing
    check(rank(fixture,listOf("Россия","Новосибирская область")).selected==villageA)
    check(rank(fixture,listOf("Россия","Оренбургская область")).let{it.selected==null&&it.qualifierMismatch&&it.suggestions.isEmpty()})
    check(rank(fixture,listOf("Италия")).let{it.selected==null&&it.qualifierMismatch})
    val rivalCases=listOf(
        villageA.copy(featureCode="PPLA2"), villageA.copy(featureCode="PPLA",population=2_000),
        villageA.copy(featureCode=""), villageA.copy(featureCode="PPLX"),
        villageA.copy(population=40_000), villageA.copy(population=300_000),
        villageA.copy(countryCode="US"),villageA.copy(countryCode="")
    )
    for(rival in rivalCases){
        val value=rank(listOf(top,rival,villageB))
        check(value.selected==null&&value.exact&&value.suggestions.isNotEmpty()){
            "Unsafe choice for serious, unknown or differently qualified rival: ${rival.featureCode}/${rival.population}/${rival.countryCode}"
        }
    }
    check(rank(listOf(top.copy(population=249_999),villageA,villageB)).selected==null)
    check(rank(listOf(top.copy(featureCode="PPLA2"),villageA,villageB)).selected==null)
    check(rank(listOf(top.copy(population=null),villageA,villageB)).selected==null)
    println("PASS: explicit country + PPLA regional capital dominance only; serious/unknown metadata/cross-country rivals, unqualified and wrong-region requests remain conservative.")
    if(args.isNotEmpty()){
        check(args.size==2)
        val m=AgentWeather.parseCities(org.json.JSONObject(java.io.File(args[0]).readText()))
        val t=AgentWeather.parseCities(org.json.JSONObject(java.io.File(args[1]).readText()))
        val mc=checkNotNull(WeatherCityRanking.rank("Москва",listOf("Россия"),m).selected)
        val tc=checkNotNull(WeatherCityRanking.rank("Тула",listOf("Россия"),t).selected)
        check(mc.id==524901L&&tc.id==480562L)
        check(rank(t,listOf("Россия","Новосибирская область")).selected?.id==6283960L)
        check(rank(t,listOf("Россия","Оренбургская область")).qualifierMismatch)
        check(rank(t,emptyList()).selected==null)
        var calls=0
        val result=RouteChatTool.resolve(RouteIntent("Москва, Россия","Тула, Россия"),
            search={name->when(name){"Москва"->m;"Тула"->t;else->error("unexpected query")}},
            road={a,b->
                calls++;check(a==RoutePoint(mc.latitude,mc.longitude)&&b==RoutePoint(tc.latitude,tc.longitude))
                RoadRoute(190_000.0,7200.0,listOf(a,b)) // synthetic routing output, not a live estimate
            })
        check(result.card?.points?.size==2&&calls==1&&!result.unavailable)
        println("PASS: actual provider public samples replay: Moscow ${m.size}→${mc.id}, Tula ${t.size}→${tc.id}; selected endpoints reach one controlled road call and produce a card, without a network request.")
    }
}
