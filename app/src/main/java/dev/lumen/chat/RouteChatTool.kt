package dev.lumen.chat

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import kotlin.math.roundToLong

internal data class RouteChatResult(val text:String,val unavailable:Boolean=false,val card:RouteChatCard?=null)
internal object RouteChatTool{
    /** No private device location. Two user-provided cities only; ambiguity is surfaced before road request. */
    fun resolve(intent:RouteIntent,search:(String)->List<WeatherCity>,road:(RoutePoint,RoutePoint)->RoadRoute):RouteChatResult{
        intent.unsupportedReason?.let{return RouteChatResult(it)}
        val from=intent.from?:return RouteChatResult(if(intent.to!=null)"Из какого города выезжаешь? Напиши оба города, например «Маршрут из Москвы в ${intent.to}». GPS не используется." else "Из какого города выезжаешь и куда? Например: «Маршрут из Москвы в Санкт-Петербург». GPS не используется.")
        val to=intent.to?:return RouteChatResult("Куда едем? Напиши оба города, например «Маршрут из $from в Санкт-Петербург».")
        if(WeatherIntent.normalized(from)==WeatherIntent.normalized(to))return RouteChatResult("Укажи разные города.")
        fun choose(query:String):Pair<WeatherCity?,String>{
            val pieces=WeatherIntent.cityParts(query)?:return null to "Уточни название города."
            val cityName=pieces.first
            val ranked=WeatherCityRanking.rank(cityName,pieces.second,search(cityName))
            ranked.selected?.let{return it to ""}
            val choices=ranked.suggestions
            if(ranked.qualifierMismatch)return null to "Город «$cityName» не найден в указанном регионе или стране. Уточни место."
            if(ranked.unresolvedSameLabel)return null to "Сервис нашёл разные места «$query» с одинаковым названием в одном регионе. Уточни район или ближайший город; повторять название и регион не нужно."
            if(choices.isEmpty())return null to "Город «$query» не найден. Уточни его название."
            return null to "Уточни город «$query» (название, регион или страна):\n"+choices.joinToString("\n"){"• ${it.label}"}
        }
        val a=choose(from);if(a.first==null)return RouteChatResult(a.second)
        val b=choose(to);if(b.first==null)return RouteChatResult(b.second)
        val start=a.first!!;val end=b.first!!;val p=RoutePoint(start.latitude,start.longitude);val q=RoutePoint(end.latitude,end.longitude)
        if(p==q)return RouteChatResult("Выбери разные города.")
        fun km(m:Double)=String.format(java.util.Locale.getDefault(),"%.1f км",m/1000)
        val straight=km(AgentRoute.distance(p,q))
        val r=road(p,q);val mins=(r.seconds/60).roundToLong()
        // Actual returned polyline, uniformly sampled to a bounded 256 points while preserving both endpoints.
        val points=if(r.points.size<=256)r.points else (0 until 256).map{i->r.points[(i.toLong()*(r.points.size-1)/255).toInt()]}
        val card=RouteChatCard(start.label,end.label,r.meters,r.seconds,AgentRoute.distance(p,q),points.map{RouteChatPoint(it.lat,it.lon)})
        return RouteChatResult("Автомобильный маршрут\n${start.label} → ${end.label}\n\nПо дорогам: ${km(r.meters)}\nВремя: ≈ ${mins/60} ч ${mins%60} мин\nПо прямой: $straight\n\nРасчёт без текущих пробок. Координаты центров выбранных городов переданы FOSSGIS (сервис сохраняет запросы в журналах). Данные © OpenStreetMap contributors · ODbL. FOSSGIS / OSRM. Поиск: Open-Meteo / GeoNames.\nИсправить карту: ${AgentRoute.FIX_MAP}\nУсловия: ${AgentRoute.POLICY}",card=card)
    }
    private class RouteBusy(val serverLimit:Boolean):Exception()
    private fun road(a:RoutePoint,b:RoutePoint,call:ApiCall):RoadRoute{
        call.check()
        if(!RouteRequestGate.begin(android.os.SystemClock.elapsedRealtime()))throw RouteBusy(false)
        var limited=false
        var c:HttpURLConnection?=null
        try{
            val target=URL(AgentRoute.url(a,b));check(target.protocol=="https"&&target.host=="routing.openstreetmap.de")
            c=(target.openConnection() as HttpURLConnection).apply{
                instanceFollowRedirects=false;connectTimeout=12000;readTimeout=20000
                setRequestProperty("User-Agent","Spark-Android/1.0.1 (dev.lumen.chat.preview)")
                setRequestProperty("Accept","application/json")
            }
            call.attach(c);call.check()
            val code=c.responseCode
            if(code==429){limited=true;throw RouteBusy(true)}
            if(code !in 200..299)error("OSRM HTTP error")
            val body=c.inputStream.use{input->val out=java.io.ByteArrayOutputStream();val buf=ByteArray(8192);while(true){call.check();val n=input.read(buf);if(n<0)break;if(out.size()+n>1_500_000)error("Маршрут слишком большой");out.write(buf,0,n)};out.toString("UTF-8")}
            call.check();return AgentRoute.parse(JSONObject(body))
        }finally{if(c!=null){call.detach(c);c.disconnect()};RouteRequestGate.finish(android.os.SystemClock.elapsedRealtime(),limited)}
    }
    fun lookup(intent:RouteIntent,call:ApiCall,onProgress:(String)->Unit={}):RouteChatResult{
        try{
            call.check()
            val result=resolve(intent,{q->onProgress("Ищу города…");AgentWeather.parseCities(WeatherChatTool.get(AgentWeather.searchUrl(q,count=20),call))},
                 {a,b->onProgress("Рассчитываю маршрут…");road(a,b,call)})
            call.check();return result
        }catch(e:CancellationException){throw e}
        catch(e:RouteBusy){call.check();return RouteChatResult(if(e.serverLimit)"FOSSGIS ограничил частоту запросов. Попробуй через минуту." else "Маршрутизатор занят или недавно ограничил запросы. Попробуй немного позже.",true)}
        catch(e:WeatherProviderFailure){call.check();return RouteChatResult(e.safeMessage,true)}
        catch(e:Exception){call.check();return RouteChatResult("Не удалось получить маршрут. Проверь интернет или попробуй позже. Сервис: FOSSGIS / Open-Meteo.",true)}
    }
}
