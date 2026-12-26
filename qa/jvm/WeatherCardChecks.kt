package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.file.Files

private object NoWeatherResolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private fun card()=WeatherChatCard(location="Москва, Россия",temperatureC=-4.5,condition="Снег",
    feelsLikeC=-8.0,windKmh=12.0,observedAt="2026-12-23T12:15",timeZone="Europe/Moscow")
fun main(){
    val home=Files.createTempDirectory("spark-weather-card-").toFile()
    val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoWeatherResolver)
    val chats=File(File(ctx.noBackupFilesDir,"lumen_local_v1"),"chats").apply{mkdirs()}
    var store=ChatStore(ctx)
    var groups=0
    fun pass(s:String){groups++;println("PASS: $s")}
    try {
        val legacyId=newLocalId();val legacyFile=File(chats,"$legacyId.json")
        legacyFile.writeText(JSONObject().put("title","Legacy").put("draft","old draft")
            .put("messages",JSONArray(listOf(JSONObject().put("id",newLocalId()).put("role","assistant").put("text","old answer")))).toString())
        val bytes=legacyFile.readBytes()
        val legacy=store.getChat(legacyId)!!
        check(legacy.messages.single().weatherCard==null&&legacy.messages.single().text=="old answer"&&legacy.draft=="old draft")
        check(legacyFile.readBytes().contentEquals(bytes))
        val t=store.newChat().copy(title="Weather",draft="new draft",messages=listOf(
            ChatMessage("user","скажи какая погода в Москве",weatherCard=card()),
            ChatMessage("assistant","Фактическая погода: −4,5 °C",weatherCard=card().copy(location="  Москва, Россия  "))
        ))
        store.saveChat(t)
        store=ChatStore(ctx)
        val result=store.getChat(t.id)!!
        check(result.messages.first().weatherCard==null&&result.messages.last().weatherCard==card())
        check(result.messages.last().answerPassport==null&&result.draft=="new draft")
        val raw=JSONObject(File(chats,"${t.id}.json").readText()).getJSONArray("messages")
        check(!raw.getJSONObject(0).has("weatherCard")&&raw.getJSONObject(1).has("weatherCard"))
        val persisted=raw.getJSONObject(1).getJSONObject("weatherCard")
        check(!persisted.has("latitude")&&!persisted.has("longitude")&&!persisted.has("apiKey")&&!persisted.has("query"))
        pass("legacy defaults absent without rewrite; assistant-only durable card, normalized location, actual values/time/source; no key/coordinates/query or fake model passport")

        val valid=card()
        check(validatedWeatherCard(valid)==valid)
        check(validatedWeatherCard(valid.copy(temperatureC=null,feelsLikeC=null,windKmh=null,observedAt=null,timeZone=null))!=null)
        val invalids=listOf(
            valid.copy(sourceUrl="https://example.invalid/evil"),valid.copy(sourceUrl="http://open-meteo.com/"),
            valid.copy(location=""),valid.copy(location="  "),valid.copy(location="x".repeat(161)),valid.copy(location="Москва\nInjected"),
            valid.copy(condition="x".repeat(101)),valid.copy(condition="Cloud\u202Esecret"),valid.copy(location="Bearer qa-secret"),
            valid.copy(temperatureC=Double.NaN),valid.copy(temperatureC=71.0),valid.copy(temperatureC=-101.0),
            valid.copy(feelsLikeC=Double.POSITIVE_INFINITY),valid.copy(feelsLikeC=-151.0),
            valid.copy(windKmh=-0.1),valid.copy(windKmh=601.0),valid.copy(observedAt="tomorrow"),
            valid.copy(observedAt="1800-01-01T12:00"),valid.copy(timeZone="Not/A_Zone")
        )
        invalids.forEachIndexed{i,v->check(validatedWeatherCard(v)==null){"bad card $i accepted"}}
        pass("strict source, presentation text, finite plausible numeric ranges, local/offset ISO time and timezone validation; unknown optional values not made up")

        val f=File(chats,"${t.id}.json")
        val good=f.readText()
        fun forged(mutate:(JSONObject,JSONObject)->Unit){
            val o=JSONObject(good);val list=o.getJSONArray("messages");val user=list.getJSONObject(0);val assistant=list.getJSONObject(1)
            user.put("weatherCard",JSONObject(assistant.getJSONObject("weatherCard").toString()))
            mutate(user,assistant.getJSONObject("weatherCard"))
            f.writeText(o.toString())
            val loaded=store.getChat(t.id)!!
            check(loaded.messages.first().weatherCard==null&&loaded.messages.last().weatherCard==null)
            check(loaded.messages.last().text=="Фактическая погода: −4,5 °C"&&loaded.draft=="new draft")
        }
        forged{_,w->w.put("temperatureC","-4.5")}
        forged{_,w->w.put("windKmh","12")}
        forged{_,w->w.put("observedAt",12345)}
        forged{_,w->w.put("location",123)}
        forged{_,w->w.put("sourceUrl","https://open-meteo.com.evil.invalid/")}
        f.writeText(good)
        pass("malicious raw JSON user card and wrong-type/unsafe assistant card dropped without deleting message or draft")

        val loaded=store.getChat(t.id)!!
        val messages=loaded.messages+ChatMessage("user","Что это означает?")
        val prepared=ContextBuilder.build(messages,ChatSettings(model="fixture",contextTokens=8192,systemPrompt=""))
        check(prepared.messages.all{it.weatherCard==null})
        val wire=prepared.messages.joinToString("\n"){it.text}
        check("Фактическая погода: −4,5 °C" in wire&&"Что это означает?" in wire)
        check("https://open-meteo.com/" !in wire&&"Europe/Moscow" !in wire)
        check(store.getChat(t.id)!!.messages.last().weatherCard==card())
        pass("future provider context retains factual assistant text, excludes structured weather metadata and does not mutate saved card")

        val events=listOf(GenerationProgress("Подготовка запроса",1000L),GenerationProgress("Получаю данные",2000L),
            GenerationProgress("Сохраняю результат",3000L))
        val bad=listOf(GenerationProgress("Bearer qa-secret",2000L),GenerationProgress("https://example.invalid",2500L),
            GenerationProgress("bad\nlabel",2600L),GenerationProgress("Future",Long.MAX_VALUE))
        val ordered=events.take(1)+bad+events.drop(1)
        check(validatedGenerationProgress(ordered)==events)
        check(validatedGenerationProgress(List(40){GenerationProgress("Stage $it",1000L+it)}).size==32)
        val trace=store.newChat().copy(messages=listOf(
            ChatMessage("user","No forged progress",generationProgress=events),
            ChatMessage("assistant","Trace result",generationProgress=ordered)))
        store.saveChat(trace);store=ChatStore(ctx)
        val traced=store.getChat(trace.id)!!
        check(traced.messages.first().generationProgress.isEmpty()&&traced.messages.last().generationProgress==events)
        val traceRaw=File(chats,"${trace.id}.json")
        val traceJson=JSONObject(traceRaw.readText());val traceMessages=traceJson.getJSONArray("messages")
        traceMessages.getJSONObject(0).put("generationProgress",traceMessages.getJSONObject(1).getJSONArray("generationProgress"))
        traceMessages.getJSONObject(1).getJSONArray("generationProgress").put(JSONObject().put("label","fake string time").put("at","3000"))
        traceRaw.writeText(traceJson.toString())
        val safe=store.getChat(trace.id)!!
        check(safe.messages.first().generationProgress.isEmpty()&&safe.messages.last().generationProgress==events)
        check(ContextBuilder.build(safe.messages,ChatSettings(model="fixture",contextTokens=8192)).messages.all{it.generationProgress.isEmpty()})
        pass("app progress metadata assistant-only; exact recorded order, bounded/filtered unsafe labels and timestamps; no injection in future context")

        val other=store.newChat().copy(draft="unrelated draft",messages=listOf(ChatMessage("user","ordinary history")))
        store.saveChat(other)
        val profile=store.getOrCreateAgentProfile()
        val c=store.getChat(profile.chatId)!!.copy(messages=listOf(ChatMessage("assistant","Agent forecast",weatherCard=card().copy(location="Казань, Россия"))))
        store.saveChat(c)
        check(store.listChats().none{it.id==c.id}&&store.getChat(c.id)!!.messages.single().weatherCard!!.location=="Казань, Россия")
        check(store.getChat(t.id)!!.messages.last().weatherCard!!.location=="Москва, Россия")
        check(store.getChat(other.id)!!.draft=="unrelated draft"&&store.getChat(other.id)!!.messages.single().weatherCard==null)
        pass("ordinary and permanent Agent chat weather cards remain independent; other ordinary chat draft/history unchanged")
        val route=RouteChatCard(from="Москва, Россия",to="Казань, Россия",distanceMeters=820_000.0,
            durationSeconds=34_500.0,straightMeters=720_000.0,points=listOf(RouteChatPoint(55.75,37.62),RouteChatPoint(56.0,43.0),RouteChatPoint(55.79,49.12)))
        check(validatedRouteCard(route)==route)
        val invalidRoutes=listOf(route.copy(from=""),route.copy(to="https://evil.invalid"),route.copy(distanceMeters=Double.NaN),
            route.copy(durationSeconds=-1.0),route.copy(straightMeters=26_000_000.0),route.copy(points=route.points.take(1)),
            route.copy(points=List(257){RouteChatPoint(0.0,0.0)}),route.copy(points=listOf(RouteChatPoint(91.0,0.0),RouteChatPoint(0.0,0.0))),
            route.copy(points=listOf(RouteChatPoint(0.0,181.0),RouteChatPoint(0.0,0.0))))
        invalidRoutes.forEachIndexed{i,v->check(validatedRouteCard(v)==null){"bad route $i accepted"}}
        val trip=store.newChat().copy(messages=listOf(ChatMessage("user","Route request",routeCard=route),
            ChatMessage("assistant","Автомобильный маршрут 820 км",routeCard=route)))
        store.saveChat(trip);store=ChatStore(ctx)
        val tripLoaded=store.getChat(trip.id)!!
        check(tripLoaded.messages.first().routeCard==null&&tripLoaded.messages.last().routeCard==route&&tripLoaded.messages.last().answerPassport==null)
        val tripPrepared=ContextBuilder.build(tripLoaded.messages,ChatSettings(model="fixture",contextTokens=8192))
        check(tripPrepared.messages.all{it.routeCard==null}&&tripPrepared.messages.any{it.text=="Автомобильный маршрут 820 км"})
        val rf=File(chats,"${trip.id}.json");val rjson=JSONObject(rf.readText());val rmessages=rjson.getJSONArray("messages")
        val rawRoute=rmessages.getJSONObject(1).getJSONObject("routeCard")
        rmessages.getJSONObject(0).put("routeCard",JSONObject(rawRoute.toString()))
        rawRoute.getJSONArray("points").getJSONObject(0).put("lat","55.75")
        rf.writeText(rjson.toString())
        val safeTrip=store.getChat(trip.id)!!
        check(safeTrip.messages.all{it.routeCard==null}&&safeTrip.messages.last().text=="Автомобильный маршрут 820 км")
        check(store.getChat(legacyId)!!.messages.single().routeCard==null)
        pass("route geometry only assistant, exact bounded coordinate/distance/time snapshot, malformed route dropped without losing text; no map metadata/coordinates in future model context")

        val pending=store.newChat().copy(messages=listOf(
            ChatMessage("user","weather?",awaitingWeatherCity=true),
            ChatMessage("assistant","Уточни город",awaitingWeatherCity=true),
            ChatMessage("assistant","Actual weather",weatherCard=card(),awaitingWeatherCity=true)))
        store.saveChat(pending);store=ChatStore(ctx)
        val waiting=store.getChat(pending.id)!!
        check(!waiting.messages[0].awaitingWeatherCity&&waiting.messages[1].awaitingWeatherCity&&!waiting.messages[2].awaitingWeatherCity)
        check(!store.getChat(legacyId)!!.messages.single().awaitingWeatherCity)
        val mfile=File(chats,"${pending.id}.json");val md=JSONObject(mfile.readText());val mm=md.getJSONArray("messages")
        mm.getJSONObject(0).put("awaitingWeatherCity",true);mm.getJSONObject(1).put("awaitingWeatherCity","true")
        mm.getJSONObject(2).put("awaitingWeatherCity",true)
        mfile.writeText(md.toString())
        check(store.getChat(pending.id)!!.messages.none{it.awaitingWeatherCity})
        check(ContextBuilder.build(waiting.messages,ChatSettings(model="fixture",contextTokens=8192)).messages.none{it.awaitingWeatherCity})
        pass("typed weather clarification marker persisted only on local assistant without weather card; user/forged string/card marker rejected, future model context strips it")

        println("$groups Weather/route card storage groups passed (production ChatStore with synthetic JVM filesystem)")
    }finally{home.deleteRecursively()}
}
