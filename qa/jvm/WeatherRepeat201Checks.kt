package dev.lumen.chat

fun main() {
    val latest=ChatMessage("user","еще раз в бузулуке погода")
    val old=ChatMessage("user","Погода в Самаре")
    val prior=ChatMessage("assistant","Старый ответ.")
    val msgs=listOf(old,prior,latest)
    val tool=ModelToolProtocol.Tool.Weather("Бузулук, Оренбургская область, Россия",true)
    val expected=WeatherIntent("Бузулук")
    val typed=(DirectToolIntent.parse(msgs) as? DirectToolIntent.Weather)?.intent
    check(typed==expected)
    check(ModelToolProtocol.weatherIntent(tool,msgs,"")==expected)
    check(ModelToolProtocol.weatherIntent(ModelToolProtocol.Tool.Weather("бузулуке",true),msgs,"")==expected)
    check(WeatherIntent.parse("Ещё раз погода в Бузулуке")==expected)
    check(WeatherIntent.parse("В Бузулуке какая погода сегодня?")==expected)
    check(WeatherIntent.parse("Ещё раз в Бузулуке, Оренбургская область погода")==
        WeatherIntent("Бузулук",qualifiers=listOf("Оренбургская область")))
    check(AgentActionIntent.parse(latest.text) !is AgentActionIntent.ScheduleWeather)
    check(!WeatherIntent.isScheduleRequest(latest.text))
    println("PASS 1 — actual screenshot phrase, city inflection, repeat, latest grounding, no model-inferred qualifiers/schedule")
    check(ModelToolProtocol.weatherIntent(ModelToolProtocol.Tool.Weather("Самара",true),msgs,"")==null)
    check(ModelToolProtocol.weatherIntent(tool,listOf(old,prior,ChatMessage("user","ещё раз")),"")==null)
    check(WeatherIntent.parse("Ещё раз в Бузулуке и Самаре погода")?.unsupportedReason!=null)
    check(ModelToolProtocol.weatherIntent(tool,listOf(ChatMessage("user","Ещё раз в Бузулуке и Самаре погода")),"")?.unsupportedReason!=null)
    check(WeatherIntent.parse("Ещё раз в Бузулуке погода без интернета")==null)
    check(ModelToolProtocol.weatherIntent(tool,listOf(ChatMessage("user","Ещё раз в Бузулуке погода без интернета")),"")==null)
    check(ModelToolProtocol.weatherIntent(tool,listOf(ChatMessage("user","Ещё раз в Бузулуке погода")),"Бузулуке")==null)
    check(WeatherIntent.parse("Ещё раз в Бузулуке погода завтра")?.unsupportedReason!=null)
    println("PASS 2 — reject stale/incorrect city, ambiguity, future requests, no-web and credential case")
}
