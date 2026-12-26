package dev.lumen.chat

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.content.SharedPreferences
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.Locale
import kotlin.math.roundToInt

internal data class WeatherCity(val id: Long, val name: String, val region: String, val country: String, val latitude: Double, val longitude: Double, val population:Long?=null, val featureCode:String="",val countryCode:String="",val admin2:String="",val admin3:String="",val displayDistrict:String="") {
    val label: String get() = listOf(name,displayDistrict,region,country).filter { it.isNotBlank() }.distinctBy { it.trim().lowercase(Locale.ROOT).replace('ё','е').replace(Regex("\\s+")," ") }.joinToString(", ")
    fun json() = JSONObject().put("id",id).put("name",name).put("region",region).put("country",country).put("latitude",latitude).put("longitude",longitude).put("population",population?:JSONObject.NULL).put("feature_code",featureCode).put("country_code",countryCode).put("admin2",admin2).put("admin3",admin3).put("displayDistrict",displayDistrict)
    companion object {
        fun parse(j:JSONObject): WeatherCity {
            val lat=j.getDouble("latitude"); val lon=j.getDouble("longitude")
            require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0)
            fun place(value:String,max:Int,required:Boolean=false):String {
                val text=value.trim().takeUnless{it=="null"}.orEmpty()
                require(text.length<=max && (!required||text.isNotBlank()))
                // Geocoder labels are external data. Only plain place-name characters, not URLs,
                // markup, control chars, multiline content, or arbitrary injected instructions.
                require(text.isEmpty() || (Regex("^[\\p{L}\\p{M}\\p{N} .,'’()&–—-]+$").matches(text) &&
                    !Regex("(?iu)(?:https?[:.]|www\\.|ignore previous|system prompt|игнорируй|системн[а-я]* промпт)").containsMatchIn(text)))
                return text
            }
            return WeatherCity(j.getLong("id"),place(j.getString("name"),150,true),place(j.optString("admin1",j.optString("region")),150),place(j.optString("country"),100),lat,lon,j.optLong("population",-1).takeIf{it in 0..100_000_000L},j.optString("feature_code").takeIf{Regex("[A-Z0-9]{2,12}").matches(it)}.orEmpty(),j.optString("country_code").uppercase(Locale.ROOT).takeIf{Regex("[A-Z]{2}").matches(it)}.orEmpty(),runCatching{place(j.optString("admin2"),150)}.getOrDefault(""),runCatching{place(j.optString("admin3"),150)}.getOrDefault(""),runCatching{place(j.optString("displayDistrict"),150)}.getOrDefault(""))
        }
    }
}
internal data class WeatherForecast(val city: WeatherCity, val received: Long, val localTime: String, val temperature: Double, val feels: Double, val condition: Int, val humidity: Double, val wind: Double, val min: Double?, val max: Double?, val rain: Double?, val timeZone:String?=null) {
    fun json() = JSONObject().put("city",city.json()).put("received",received).put("localTime",localTime).put("temperature",temperature).put("feels",feels).put("condition",condition).put("humidity",humidity).put("wind",wind).put("min",min?:JSONObject.NULL).put("max",max?:JSONObject.NULL).put("rain",rain?:JSONObject.NULL).put("timeZone",timeZone?:JSONObject.NULL)
    companion object {
        /** Stored forecasts are observations, not live data. Validate old and new
         * cache records just as strictly as the provider. Missing optional fields
         * stay absent rather than invalidating a usable current observation. */
        fun stored(j: JSONObject): WeatherForecast {
            fun required(k:String,limit:ClosedFloatingPointRange<Double>):Double=(j.opt(k) as? Number)?.toDouble()
                ?.takeIf{it.isFinite()&&it in limit}?:error("Invalid saved weather reading")
            fun optional(k:String,limit:ClosedFloatingPointRange<Double>):Double?=(j.opt(k) as? Number)?.toDouble()
                ?.takeIf{it.isFinite()&&it in limit}
            val received=(j.opt("received") as? Number)?.toLong()?.takeIf{it>=0L}?:error("Invalid saved time")
            val time=j.getString("localTime");require(observationDate(time)!=null)
            val code=required("condition",0.0..999.0).also{require(it%1.0==0.0)}.toInt()
            var min=optional("min",-100.0..70.0);var max=optional("max",-100.0..70.0)
            if(min!=null&&max!=null&&min>max){min=null;max=null}
            val zone=j.optString("timeZone").takeIf{it.isNotBlank()&&runCatching{java.time.ZoneId.of(it)}.isSuccess}
            return WeatherForecast(WeatherCity.parse(j.getJSONObject("city")),received,time,required("temperature",-100.0..70.0),required("feels",-150.0..100.0),code,
                required("humidity",0.0..100.0),required("wind",0.0..600.0),min,max,optional("rain",0.0..100.0),zone)
        }
        fun observationDate(raw:String):LocalDate? {
            if(raw.length>35)return null
            return (runCatching{java.time.LocalDateTime.parse(raw).toLocalDate()}.getOrNull()
                ?:runCatching{java.time.OffsetDateTime.parse(raw).toLocalDate()}.getOrNull())?.takeIf{it.year in 1900..2200}
        }
        /** Without a verified city time zone, don't label a cached snapshot as
         * today. An explicit offset timestamp is sufficient for its date. */
        fun forecastIsToday(localTime:String,timeZone:String?,now:java.time.Instant):Boolean {
            val date=observationDate(localTime)?:return false
            val zone=timeZone?.let{runCatching{java.time.ZoneId.of(it)}.getOrNull()}
                ?:runCatching{java.time.OffsetDateTime.parse(localTime).offset}.getOrNull()?:return false
            return date==now.atZone(zone).toLocalDate()
        }
        /** The provider's observation time, not the phone's possibly shifted
         * wall clock at download, orders cached same-city forecasts. */
        private fun observedInstant(f:WeatherForecast):java.time.Instant?=
            runCatching{java.time.OffsetDateTime.parse(f.localTime).toInstant()}.getOrNull()
                ?:f.timeZone?.let{zone->runCatching{java.time.LocalDateTime.parse(f.localTime).atZone(java.time.ZoneId.of(zone)).toInstant()}.getOrNull()}
        private fun localObservation(f:WeatherForecast):java.time.LocalDateTime?=
            runCatching{java.time.LocalDateTime.parse(f.localTime)}.getOrNull()
                ?:runCatching{java.time.OffsetDateTime.parse(f.localTime).toLocalDateTime()}.getOrNull()
        fun latestSameCity(cityId:Long,values:List<WeatherForecast>):WeatherForecast?=values.filter{it.city.id==cityId}.maxWithOrNull(Comparator{a,b->
            val ai=observedInstant(a);val bi=observedInstant(b)
            val al=localObservation(a);val bl=localObservation(b)
            val compared=if(ai!=null&&bi!=null)ai.compareTo(bi) else if(al!=null&&bl!=null)al.compareTo(bl) else 0
            if(compared!=0)compared else a.received.compareTo(b.received)
        })
        fun parse(city:WeatherCity, j:JSONObject, received:Long = System.currentTimeMillis()):WeatherForecast {
            val c=j.getJSONObject("current");val d=j.optJSONObject("daily")
            fun day(key:String,limits:ClosedFloatingPointRange<Double>):Double? {
                val a=d?.optJSONArray(key)?:return null
                return (a.opt(0) as? Number)?.toDouble()?.takeIf{it.isFinite()&&it in limits}
            }
            fun number(key:String,limits:ClosedFloatingPointRange<Double>):Double =
                ((c.opt(key) as? Number)?.toDouble()?:error("Invalid weather reading")).also{require(it.isFinite()&&it in limits)}
            val time=c.getString("time")
            require(observationDate(time)!=null)
            var min=day("temperature_2m_min",-100.0..70.0);var max=day("temperature_2m_max",-100.0..70.0)
            if(min!=null&&max!=null&&min>max){min=null;max=null}
            val code=number("weather_code",0.0..999.0).also{require(it%1.0==0.0)}.toInt()
            return WeatherForecast(city,received,time,number("temperature_2m",-100.0..70.0),number("apparent_temperature",-150.0..100.0),code,
                number("relative_humidity_2m",0.0..100.0),number("wind_speed_10m",0.0..600.0),min,max,
                day("precipitation_probability_max",0.0..100.0),j.optString("timezone").takeIf{it.isNotBlank()&&runCatching{java.time.ZoneId.of(it)}.isSuccess})
        }
    }
}
internal fun weatherDegrees(value:Double?):String = value?.takeIf{it.isFinite()}?.let { "${it.roundToInt()}°" } ?: "—"
internal fun weatherCondition(code:Int):String = when(code) {
    0->"Ясно"; 1->"Преимущественно ясно"; 2->"Переменная облачность";3->"Пасмурно"
    45,48->"Туман";51,53,55,56,57->"Морось";61,63,65,66,67,80,81,82->"Дождь";71,73,75,77,85,86->"Снег";95,96,99->"Гроза";else->"Состояние не определено"
}
/** Only fixed HTTPS Open-Meteo hosts. No chat, API credentials, device GPS, or model requests. */
internal class WeatherCall {
    private val canceled=AtomicBoolean(false)
    @Volatile private var conn:HttpURLConnection?=null
    fun cancel(){
        canceled.set(true);val active=conn
        if(active!=null)Thread({runCatching{active.disconnect()}},"spark-weather-cancel").apply{isDaemon=true}.start()
    }
    fun get(url:String):JSONObject {
        check(!canceled.get())
        val target=URL(url);require(target.protocol=="https"&&target.host in setOf("geocoding-api.open-meteo.com","api.open-meteo.com")&&target.userInfo==null)
        val c=(target.openConnection() as HttpURLConnection).apply {
            connectTimeout=12000;readTimeout=12000; instanceFollowRedirects=false
            setRequestProperty("Accept","application/json")
        }
        conn=c
        try {
            check(!canceled.get())
            val code=c.responseCode
            if(code !in 200..299) throw WeatherProviderFailure(code)
            val bytes=c.inputStream.use { input -> val out=java.io.ByteArrayOutputStream(); val buf=ByteArray(8192); while(true){check(!canceled.get());val count=input.read(buf);if(count<0)break;if(out.size()+count>1_000_000)error("Слишком большой ответ");out.write(buf,0,count)};out.toByteArray() }
            return JSONObject(String(bytes,StandardCharsets.UTF_8))
        } finally { c.disconnect();conn=null }
    }
}
internal object AgentWeather {
    fun searchUrl(name:String,count:Int=8):String { require(name.trim().length in 2..100 && count in 1..20);return "https://geocoding-api.open-meteo.com/v1/search?name="+URLEncoder.encode(name.trim(),"UTF-8")+"&count=$count&language=ru&format=json" }
    fun forecastUrl(city:WeatherCity):String {
        require(city.latitude.isFinite() && city.longitude.isFinite() && city.latitude in -90.0..90.0 && city.longitude in -180.0..180.0)
        return "https://api.open-meteo.com/v1/forecast?latitude=${city.latitude}&longitude=${city.longitude}&current=temperature_2m,apparent_temperature,weather_code,relative_humidity_2m,wind_speed_10m&daily=temperature_2m_min,temperature_2m_max,precipitation_probability_max&timezone=auto&forecast_days=1&temperature_unit=celsius&wind_speed_unit=kmh"
    }
    fun parseCities(j:JSONObject,deduplicate:Boolean=true):List<WeatherCity> {val a=j.optJSONArray("results")?:JSONArray();val rows=(0 until minOf(a.length(),20)).mapNotNull{runCatching{WeatherCity.parse(a.getJSONObject(it))}.getOrNull()};return if(deduplicate)rows.distinctBy{it.id} else rows}
    fun search(name:String,call:WeatherCall)=parseCities(call.get(searchUrl(name)))
    fun forecast(city:WeatherCity,call:WeatherCall)=WeatherForecast.parse(city,call.get(forecastUrl(city)))
}
internal data class WeatherSchedule(val token:String,val city:WeatherCity,val hour:Int,val minute:Int,val weekdaysMask:Int=WeatherRecurrence.DAILY)
/** Process-local owner token. A delayed stop for a retired job may not end
 * the newer fetch. Persisted date/schedule checks remain in AgentWeatherStore. */
internal class WeatherFetchLease {
    private var active:Pair<String,Any>?=null
    fun begin(token:String,owner:Any):Boolean{
        if(active?.first==token)return false
        active=token to owner;return true
    }
    fun end(token:String,owner:Any){if(active?.first==token&&active?.second===owner)active=null}
    fun fetching(token:String)=active?.first==token
}
internal object AgentWeatherStore {
    private const val JOB=483109
    private const val CANCEL_PREFIX="weather_cancel:"
    private const val SCHEDULE_PREFIX="weather_schedule_turn:"
    private const val MAX_SCHEDULE_TURNS=4096
    private const val MAX_CANCEL_RECORDS=512
    enum class Cancellation { CANCELLED, ABSENT, PREVIOUSLY_CANCELLED, PREVIOUSLY_ABSENT, UNCONFIRMED }
    private fun prefs(c:Context)=c.getSharedPreferences("spark_agent_weather",Context.MODE_PRIVATE)
    enum class ScheduleClaim { READY,REPLAY,UNCONFIRMED }
    fun claimScheduleTurn(c:Context,requestId:String):ScheduleClaim=claimScheduleTurn(prefs(c),requestId)
    /** A repeated chat turn must not recreate a cancelled forecast, even when
     * its original request referred to an already existing schedule. Do not
     * persist query, city or chat content in this one-time turn fence. */
    @Synchronized fun claimScheduleTurn(p:SharedPreferences,requestId:String):ScheduleClaim {
        if(!validLocalId(requestId))return ScheduleClaim.UNCONFIRMED
        val key=SCHEDULE_PREFIX+requestId
        return runCatching{
            if(p.contains(key)||p.contains(CANCEL_PREFIX+requestId))return@runCatching ScheduleClaim.REPLAY
            if(p.all.keys.count{it.startsWith(SCHEDULE_PREFIX)}>=MAX_SCHEDULE_TURNS)return@runCatching ScheduleClaim.UNCONFIRMED
            val legacy=p.getString("token",null)==requestId
            if(p.edit().putString(key,"claimed").commit())if(legacy)ScheduleClaim.REPLAY else ScheduleClaim.READY
            else ScheduleClaim.UNCONFIRMED
        }.getOrDefault(ScheduleClaim.UNCONFIRMED)
    }
    private fun retireToken(p:SharedPreferences,edit:SharedPreferences.Editor,token:String?):SharedPreferences.Editor {
        if(token!=null&&validLocalId(token)&&!p.contains(SCHEDULE_PREFIX+token)&&
            p.all.keys.count{it.startsWith(SCHEDULE_PREFIX)}<MAX_SCHEDULE_TURNS)edit.putString(SCHEDULE_PREFIX+token,"claimed")
        return edit
    }
    fun city(c:Context):WeatherCity?=runCatching{WeatherCity.parse(JSONObject(prefs(c).getString("city",null)?:return null))}.getOrNull()
    fun select(c:Context,city:WeatherCity){prefs(c).edit().putString("city",city.json().toString()).apply()}
    fun forecast(c:Context,city:WeatherCity):WeatherForecast?=WeatherForecast.latestSameCity(city.id,listOf("forecast","scheduledForecast").mapNotNull{key->
        runCatching { prefs(c).getString(key,null)?.let{WeatherForecast.stored(JSONObject(it))} }.getOrNull()
    })
    fun save(c:Context,f:WeatherForecast,scheduled:Boolean=false):Boolean=runCatching{
        prefs(c).edit().putString(if(scheduled)"scheduledForecast" else "forecast",f.json().toString()).commit()
    }.getOrDefault(false)
    fun schedule(c:Context):WeatherSchedule?=schedule(prefs(c))
    private fun schedule(p:SharedPreferences):WeatherSchedule?=runCatching{
        val token=p.getString("token",null)?:return null
        val h=p.getInt("hour",-1);val m=p.getInt("minute",-1)
        val days=p.getInt("weekdaysMask",WeatherRecurrence.DAILY)
        require(validLocalId(token)&&h in 0..23&&m in 0..59&&WeatherRecurrence.valid(days))
        WeatherSchedule(token,WeatherCity.parse(JSONObject(p.getString("scheduledCity",null)?:return null)),h,m,days)
    }.getOrNull()
    // Both registration and delayed delivery must resolve the same civil slot:
    // atZone shifts a nonexistent spring time forward and chooses the earlier
    // offset during the fall overlap. Comparing wall time alone misses this.
    private fun occurrence(day:LocalDate,hour:Int,minute:Int,zone:java.time.ZoneId):ZonedDateTime =
        day.atTime(hour,minute).atZone(zone)
    fun nextRun(now:ZonedDateTime,hour:Int,minute:Int,weekdaysMask:Int=WeatherRecurrence.DAILY):ZonedDateTime {
        require(hour in 0..23&&minute in 0..59&&WeatherRecurrence.valid(weekdaysMask))
        for(offset in 0L..7L){
            val day=now.toLocalDate().plusDays(offset)
            if(!WeatherRecurrence.includes(weekdaysMask,day.dayOfWeek))continue
            val next=occurrence(day,hour,minute,now.zone)
            if(next.isAfter(now))return next
        }
        error("No next weather date")
    }
    fun dueOn(now:ZonedDateTime,s:WeatherSchedule):Boolean=WeatherRecurrence.includes(s.weekdaysMask,now.dayOfWeek)&&
        !now.isBefore(occurrence(now.toLocalDate(),s.hour,s.minute,now.zone))
    private fun scheduler(c:Context)=c.getSystemService(JobScheduler::class.java)
    fun pending(c:Context):Boolean=runCatching{
        val expected=schedule(c)?:return false
        scheduler(c).getPendingJob(JOB)?.extras?.getString("token")==expected.token
    }.getOrDefault(false)
    fun enqueue(c:Context,s:WeatherSchedule):Boolean=runCatching {
        val now=ZonedDateTime.now();val delay=java.time.Duration.between(now,nextRun(now,s.hour,s.minute,s.weekdaysMask)).toMillis().coerceAtLeast(0)
        val extras=PersistableBundle().apply{putString("token",s.token)}
        val job=JobInfo.Builder(JOB,ComponentName(c,AgentWeatherJobService::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setMinimumLatency(delay).setExtras(extras).build()
        scheduler(c).schedule(job)==JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)
    @Synchronized fun enable(c:Context,city:WeatherCity,hour:Int,minute:Int,weekdaysMask:Int=WeatherRecurrence.DAILY):Boolean =
        enableIfCurrent(c,schedule(c),city,hour,minute,UUID.randomUUID().toString(),weekdaysMask)

    /** Commit an exact token, then register Android. A stale in-chat geocoder
     * cannot overwrite a schedule edited in another screen. A failed
     * registration restores the prior durable schedule, without a network call. */
    @Synchronized fun enableIfCurrent(c:Context,expected:WeatherSchedule?,city:WeatherCity,hour:Int,minute:Int,token:String,weekdaysMask:Int=WeatherRecurrence.DAILY):Boolean{
        require(hour in 0..23&&minute in 0..59&&validLocalId(token)&&WeatherRecurrence.valid(weekdaysMask))
        val old=schedule(c)
        if(old!=expected)return false
        if(old?.token==token)return old.city.id==city.id&&old.hour==hour&&old.minute==minute&&old.weekdaysMask==weekdaysMask&&pending(c)
        val previouslyPending=pending(c)
        val p=prefs(c);val previousStatus=p.getString("status",null);val previousAttempt=p.getString("attempt",null)
        val previousCity=p.getString("city",null)
        val s=WeatherSchedule(token,city,hour,minute,weekdaysMask)
        fun androidCancel(){runCatching{scheduler(c).cancel(JOB)}}
        fun restore(){
            androidCancel()
            val edit=p.edit().remove("token").remove("scheduledCity").remove("hour").remove("minute").remove("weekdaysMask")
                .remove("status").remove("attempt").remove("city")
            if(old!=null)edit.putString("token",old.token).putString("scheduledCity",old.city.json().toString())
                .putInt("hour",old.hour).putInt("minute",old.minute).putInt("weekdaysMask",old.weekdaysMask)
            previousStatus?.let{edit.putString("status",it)}
            previousAttempt?.let{edit.putString("attempt",it)}
            previousCity?.let{edit.putString("city",it)}
            if(edit.commit()&&old!=null&&previouslyPending)enqueue(c,old)
        }
        if(!retireToken(p,p.edit(),old?.token).putString("token",s.token).putString("scheduledCity",city.json().toString())
            .putInt("hour",hour).putInt("minute",minute).putInt("weekdaysMask",weekdaysMask).putString("city",city.json().toString())
            .remove("status").remove("attempt").commit()){
            restore();return false
        }
        if(!enqueue(c,s)||!pending(c)){restore();return false}
        return true
    }
    fun disable(c:Context){disableChecked(c)}
    @Synchronized fun disableChecked(c:Context):Boolean=disableIfCurrent(c,schedule(c))
    @Synchronized fun disableIfCurrent(c:Context,expected:WeatherSchedule?):Boolean{
        if(schedule(c)!=expected)return false
        val p=prefs(c)
        val saved=retireToken(p,p.edit(),p.getString("token",null)).remove("token").remove("scheduledCity").remove("hour").remove("minute").remove("weekdaysMask").remove("status").commit()
        if(!saved)return false
        val canceled=runCatching{scheduler(c).cancel(JOB);scheduler(c).getPendingJob(JOB)==null}.getOrDefault(false)
        runCatching{c.getSystemService(android.app.NotificationManager::class.java).cancel(JOB)}
        return canceled&&schedule(c)==null
    }
    @Synchronized fun cancelForTurn(c:Context,requestId:String):Cancellation=
        cancelForTurn(prefs(c),requestId){
            val jobs=scheduler(c)
            jobs.cancel(JOB)
            runCatching{c.getSystemService(android.app.NotificationManager::class.java).cancel(JOB)}
            jobs.getPendingJob(JOB)==null
        }

    /**
     * A consumed user message can have at most one effect, even when it first
     * found nothing to cancel. Claim the request and retire its schedule token
     * in one commit; a queued weather worker cannot publish for a retired token.
     * Do not replay an uncertain commit or cancel a replacement schedule.
     */
    @Synchronized fun cancelForTurn(p:SharedPreferences,requestId:String,cancelAndroid:()->Boolean):Cancellation {
        if(!validLocalId(requestId))return Cancellation.UNCONFIRMED
        val key=CANCEL_PREFIX+requestId
        if(p.contains(SCHEDULE_PREFIX+requestId))return Cancellation.UNCONFIRMED
        if(p.contains(key))return when(p.getString(key,null)){
            "cancelled"->Cancellation.PREVIOUSLY_CANCELLED
            "absent"->Cancellation.PREVIOUSLY_ABSENT
            else->Cancellation.UNCONFIRMED
        }
        if(p.all.keys.count{it.startsWith(CANCEL_PREFIX)}>=MAX_CANCEL_RECORDS)return Cancellation.UNCONFIRMED
        if(!p.contains("token"))return if(p.edit().putString(key,"absent").commit())Cancellation.ABSENT else Cancellation.UNCONFIRMED
        if(!retireToken(p,p.edit(),p.getString("token",null)).putString(key,"claimed").remove("token").remove("scheduledCity")
            .remove("hour").remove("minute").remove("weekdaysMask").remove("status").remove("attempt").commit())
            return Cancellation.UNCONFIRMED
        if(!runCatching(cancelAndroid).getOrDefault(false)||p.contains("token"))return Cancellation.UNCONFIRMED
        // The outcome write is best effort. If it fails, the claim still
        // prevents any replay and the verified result can be shown this time.
        runCatching{p.edit().putString(key,"cancelled").commit()}
        return Cancellation.CANCELLED
    }
    fun current(c:Context,token:String)=schedule(c)?.token==token
    /** Claim today before network call: no repeated automatic call after stop/restart. */
    @Synchronized fun claimDay(c:Context,s:WeatherSchedule,date:LocalDate):Boolean {
        if(!current(c,s.token)||!WeatherRecurrence.includes(s.weekdaysMask,date.dayOfWeek))return false
        val p=prefs(c);val key="${s.token}:$date"
        if(!canClaimDate(s.token,date,p.getString("attempt",null)))return false
        return p.edit().putString("attempt",key).commit()
    }
    /** Monotonic local date per schedule avoids replay if a user moves the
     * wall clock/zone back across a previously consumed date. */
    internal fun canClaimDate(token:String,date:LocalDate,prior:String?):Boolean {
        if(prior==null||!prior.startsWith("$token:"))return true
        val previous=runCatching{LocalDate.parse(prior.substringAfter(':'))}.getOrNull()?:return false
        return date>previous
    }
    @Synchronized fun saveStatus(c:Context,token:String,message:String){if(current(c,token))prefs(c).edit().putString("status",message).commit()}
    @Synchronized fun enqueueCurrent(c:Context,s:WeatherSchedule):Boolean=current(c,s.token)&&enqueue(c,s)
    // The active fetch identity is process-local only. Its token/attempt still
    // persists in the existing journal. A time/zone change may move a pending
    // job, but must never interrupt a currently authorized provider read.
    private val activeFetch=WeatherFetchLease()
    @Synchronized fun beginFetch(c:Context,token:String,owner:Any):Boolean=current(c,token)&&activeFetch.begin(token,owner)
    @Synchronized fun endFetch(token:String,owner:Any)=activeFetch.end(token,owner)
    @Synchronized fun fetching(token:String):Boolean=activeFetch.fetching(token)
    @Synchronized fun refreshForClock(c:Context):Boolean{
        val s=schedule(c)?:return true
        if(fetching(s.token))return true // on completion the worker enqueues using the new zone
        if(enqueue(c,s))return true
        saveStatus(c,s.token,"Android не смог обновить время следующего прогноза. Открой настройки погоды.")
        return false
    }
    @Synchronized fun finishIfCurrent(c:Context,token:String,action:()->Unit){
        if(current(c,token))action()
    }
    fun status(c:Context)=prefs(c).getString("status",null)
}
