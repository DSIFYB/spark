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

private object NoWeather221Resolver:ContentResolver(){
    override fun getType(uri:Uri):String?=error("no external reads")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("no external reads")
    override fun openInputStream(uri:Uri):InputStream?=error("no external reads")
}
private fun packet()=JSONObject("""{"timezone":"Asia/Yekaterinburg","current":{"time":"2026-12-24T23:15","temperature_2m":-8.5,"apparent_temperature":-12.0,"weather_code":71,"relative_humidity_2m":82,"wind_speed_10m":14.0},"daily":{"temperature_2m_min":[-14.0],"temperature_2m_max":[-5.0],"precipitation_probability_max":[35]}}""")
fun main(){
    val city=WeatherCity(1,"Бузулук","Оренбургская область","Россия",52.78,52.26)
    val raw=packet();val forecast=WeatherForecast.parse(city,raw,1766618100000L)
    val result=WeatherChatResult.Forecast(forecast);val card=checkNotNull(result.card)
    check(card.minC==-14.0&&card.maxC==-5.0&&card.humidityPercent==82.0&&card.precipitationMaxPercent==35.0)
    check("Макс. вероятность осадков сегодня: 35%" in result.text)
    check(card.observedAt=="2026-12-24T23:15"&&card.condition=="Снег")
    for((key,value) in listOf("temperature_2m" to 71.0,"relative_humidity_2m" to 101.0,"wind_speed_10m" to -1.0,
        "temperature_2m" to "-8","weather_code" to 1.5,"time" to "tomorrow")){
        val invalid=packet();invalid.getJSONObject("current").put(key,value)
        check(runCatching{WeatherForecast.parse(city,invalid)}.isFailure){"Accepted malformed provider reading $key"}
    }
    val badOptional=packet().apply{getJSONObject("daily").put("precipitation_probability_max",JSONArray(listOf(110))).put("temperature_2m_min",JSONArray(listOf(20.0)))}
    val partial=WeatherChatResult.Forecast(WeatherForecast.parse(city,badOptional))
    check(partial.card?.precipitationMaxPercent==null&&partial.card?.minC==null&&partial.card?.maxC==null)
    check(validatedWeatherCard(card.copy(humidityPercent=-1.0))==null)
    println("PASS actual provider reading bounds, daily probability distinguished from current observation, malformed required data rejected and invalid optional data omitted")
    val home=Files.createTempDirectory("spark-weather221-").toFile()
    try{
       val ctx=Context(File(home,"nb").apply{mkdirs()},File(home,"cache").apply{mkdirs()},NoWeather221Resolver)
       val store=ChatStore(ctx)
       val thread=store.newChat().copy(messages=listOf(ChatMessage("user","Погода в Бузулуке"),ChatMessage("assistant",result.text,weatherCard=card)))
       store.saveChat(thread)
       val reloaded=ChatStore(ctx).getChat(thread.id)!!
       check(reloaded.messages.last().weatherCard==card)
       val context=ContextBuilder.build(reloaded.messages+ChatMessage("user","Спасибо"),ChatSettings(model="fixture",contextTokens=8192))
       check(context.messages.none{it.weatherCard!=null}&&context.messages.any{it.text==result.text})
       val file=File(File(File(ctx.noBackupFilesDir,"lumen_local_v1"),"chats"),"${thread.id}.json")
       val original=JSONObject(file.readText())
       val fields=original.getJSONArray("messages").getJSONObject(1).getJSONObject("weatherCard")
       listOf("minC","maxC","humidityPercent","precipitationMaxPercent").forEach(fields::remove)
       file.writeText(original.toString())
       val legacy=ChatStore(ctx).getChat(thread.id)!!.messages.last().weatherCard!!
       check(legacy==card.copy(minC=null,maxC=null,humidityPercent=null,precipitationMaxPercent=null))
       println("PASS real daily/observed data round-trip, legacy card without new fields and provider context isolation")
    }finally{home.deleteRecursively()}
}
