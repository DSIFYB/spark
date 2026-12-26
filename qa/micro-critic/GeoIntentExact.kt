package dev.lumen.chat

/** Exact location aliases, not broadening public text or approximate matching.
 * Backend dispatch is checked in GenerationRunner wire tests separately. */
fun main(){
    val geoKey="SYNTHETIC_GEO_FIXTURE_KEY"
    val weather="Какая сейчас погода в Москве, Россия? Используй реальный прогноз и покажи карточку."
    val route="Построй автомобильный маршрут из Москвы, Россия, в Тулу, Россия; укажи расстояние и время."
    fun w(text:String,city:String)=ModelToolProtocol.weatherIntent(ModelToolProtocol.Tool.Weather(city,true),
        listOf(ChatMessage("user",text)),geoKey)
    fun r(text:String,from:String,to:String)=ModelToolProtocol.routeIntent(ModelToolProtocol.Tool.Route(from,to,true),text,geoKey)
    check(safePublicSearchText(weather,1000,geoKey)!=null&&safePublicSearchText(route,1000,geoKey)!=null)
    check(WeatherIntent.parse(weather)==null&&RouteIntent.parse(route)==null)
    val expect=WeatherIntent("Москва",qualifiers=listOf("Россия"))
    for(city in listOf("Москва, Россия","Москва, Russia","Moscow, Russia","Moscow, Россия","Москва, РФ"))
        check(w(weather,city)==expect){ "Rejected explicit equivalent: $city" }
    check(w("What is the current weather in Moscow, Russia? Show the real card.","Москва, Россия")==expect)
    check(w("Погода в Москве, Россия", "Moscow")==expect) // user's typed qualifier is retained.
    check(w("Какая сейчас погода в Туле, Россия? Покажи карточку.", "Tula, Russia")==WeatherIntent("Тула",qualifiers=listOf("Россия")))
    check(w("Какая сейчас погода в Москве, Российская Федерация? Покажи карточку.", "Moscow, Russia")==expect)
    for(city in listOf("Москва, США","Москва, Россия, Центральный район","Тула, Russia","Париж","Москва-Новая"))
        check(w(weather,city)==null){ "Unmentioned city or qualifier accepted: $city" }
    check(w("Какая погода в Москве, США? Покажи карточку.","Moscow, Russia")==null)
    check(w("Погода в Москве, Россия без интернета", "Moscow, Russia")==null)
    check(w("$weather Мой телефон: +7 999 123 45 67", "Moscow, Russia")==null)
    check(w("$weather $geoKey", "Moscow, Russia")==null)
    check(w("Какая погода в Москвеграде? Покажи карточку.", "Moscow")==null)
    check(w("Какая погода в Тулавском? Покажи карточку.", "Tula")==null)
    val expectedRoute=RouteIntent("Москва, Россия","Тула, Россия")
    for((a,b) in listOf("Москва, Россия" to "Тула, Россия","Москва, Россия" to "Тулу, Россия",
        "Moscow, Russia" to "Tula, Russia","Москва, Russia" to "Тула, Russia","Москва" to "Тула"))
        check(r(route,a,b)==expectedRoute){ "Rejected explicit route equivalent: $a → $b" }
    check(RouteIntent.parseModelClause(route)?.from=="Москва, Россия")
    check(r("Построй автомобильный маршрут из Москвы, Россия, в Тулу, Россия? Сколько ехать?", "Москва", "Тула")==expectedRoute)
    check(r("Построй автомобильный маршрут из Москвы, Россия, в Тулу, Россия. Сколько ехать?", "Москва", "Тула")==expectedRoute)
    check(r("Маршрут из Москвы в Тулу. Сколько ехать?", "Москва", "Тула")==RouteIntent("Москва","Тула"))
    check(r("Маршрут из Москвы, Россия в Тулу, Россия", "Moscow", "Tula")==expectedRoute)
    check(r("Build a driving route from Moscow, Russia to Tula, Russia; give distance and time.",
        "Москва, Россия","Тула, Россия")==expectedRoute)
    for((a,b) in listOf("Москва, Россия" to "Тюмень, Россия","Москва, Россия" to "Тула, США",
        "Москва, Россия" to "Тула, Россия, Центральный район","Париж" to "Тула, Россия"))
        check(r(route,a,b)==null){ "Unmentioned route place accepted: $a → $b" }
    check(r("$route Без интернета.", "Moscow, Russia","Tula, Russia")==null)
    check(r("$route Мой телефон: +7 999 123 45 67", "Moscow, Russia","Tula, Russia")==null)
    check(r(route,"Тула, Россия","Москва, Россия")==null)
    check(r(route,"Москва, Россия","Москва, Россия")==null)
    check(r(route,"Москва, Россия","Тула, Московская область, Россия")==null)
    val regions="Построй маршрут из Москвы, Московская область, Россия, в Тулу, Тульская область, Россия; укажи время."
    check(r(regions,"Москва, Россия","Тула, Россия")==RouteIntent("Москва, Московская область, Россия","Тула, Тульская область, Россия"))
    check(r(regions,"Москва, Тульская область, Россия","Тула, Московская область, Россия")==null)
    check(r("Маршрут до Тулы; укажи расстояние и время из Москвы.","Москва","Тула")==null)
    check(r("$route; на поезде", "Москва", "Тула")==null)
    check(r("$route; на поезде.", "Москва", "Тула")==null)
    println("PASS: known Moscow/Tula and Russia aliases across compound weather/route turns; retained typed country; wrong city/qualifier, broader name prefixes, prohibited tools and private data denied.")
}
