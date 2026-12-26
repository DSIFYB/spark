package dev.lumen.chat

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

internal data class RoutePoint(val lat:Double,val lon:Double){
    init { require(lat.isFinite()&&lon.isFinite()&&lat in -90.0..90.0&&lon in -180.0..180.0) }
    fun osrm()="$lon,$lat"
}
internal data class RoutePlace(val title:String,val point:RoutePoint)
internal data class RoadRoute(val meters:Double,val seconds:Double,val points:List<RoutePoint>)
internal object AgentRoute {
    const val ATTRIBUTION="© OpenStreetMap contributors · FOSSGIS / OSRM"
    const val FIX_MAP="https://www.openstreetmap.org/fixthemap"
    const val LICENSE="https://www.openstreetmap.org/copyright"
    const val POLICY="https://routing.openstreetmap.de/about.html"
    fun url(a:RoutePoint,b:RoutePoint)="https://routing.openstreetmap.de/routed-car/route/v1/driving/${a.osrm()};${b.osrm()}?overview=simplified&geometries=geojson&steps=false&alternatives=false&generate_hints=false"
    fun coordinates(s:String):RoutePoint? {
        val fields=s.trim().split(',');if(fields.size!=2)return null
        return runCatching{RoutePoint(fields[0].trim().toDouble(),fields[1].trim().toDouble())}.getOrNull()
    }
    fun distance(a:RoutePoint,b:RoutePoint):Double{
        val la=Math.toRadians(a.lat);val lb=Math.toRadians(b.lat);val dl=Math.toRadians(b.lon-a.lon)
        val h=sin((lb-la)/2).pow(2)+cos(la)*cos(lb)*sin(dl/2).pow(2)
        return 2*6371008.8*asin(sqrt(h.coerceIn(0.0,1.0)))
    }
    fun parse(j:JSONObject):RoadRoute{
        if(j.optString("code")!="Ok")error("Автомобильный маршрут не найден")
        val r=j.getJSONArray("routes").getJSONObject(0)
        val distance=r.getDouble("distance");val duration=r.getDouble("duration")
        require(distance.isFinite()&&duration.isFinite()&&distance>=0&&duration>=0)
        val geom=r.getJSONObject("geometry");require(geom.getString("type")=="LineString")
        val coords=geom.getJSONArray("coordinates");require(coords.length() in 2..40000)
        val points=(0 until coords.length()).map { i -> val a=coords.getJSONArray(i);RoutePoint(a.getDouble(1),a.getDouble(0)) }
        return RoadRoute(distance,duration,points)
    }
}
internal object RouteRequestGate {
    private var running=false
    private var last:Long?=null
    private var pauseUntil=0L
    @Synchronized fun begin(now:Long):Boolean{
        if(running||now<pauseUntil||last?.let{now-it<1000}==true)return false
        running=true;last=now;return true
    }
    @Synchronized fun finish(now:Long,rateLimited:Boolean){running=false;if(rateLimited)pauseUntil=now+60000}
}
internal class RouteCall{
    @Volatile private var conn:HttpURLConnection?=null
    private val canceled=AtomicBoolean(false)
    fun cancel(){canceled.set(true);conn?.disconnect()}
    fun load(a:RoutePoint,b:RoutePoint):RoadRoute{
        val now=android.os.SystemClock.elapsedRealtime()
        if(!RouteRequestGate.begin(now))error("Слишком частый запрос. Подождите.")
        var rateLimited=false
        try{
            check(!canceled.get())
            val c=(URL(AgentRoute.url(a,b)).openConnection() as HttpURLConnection).apply{
                instanceFollowRedirects=false;connectTimeout=12000;readTimeout=20000
                setRequestProperty("User-Agent","Spark-Android/1.0 (dev.lumen.chat.preview)")
                setRequestProperty("Accept","application/json")
            }
            conn=c
            check(!canceled.get())
            val code=c.responseCode
            if(code==429){rateLimited=true;error("Лимит сервиса. Попробуйте через минуту.")}
            if(code !in 200..299)error("Сервис маршрутов: HTTP $code")
            val body=c.inputStream.use{input->val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);while(true){check(!canceled.get());val n=input.read(buffer);if(n<0)break;if(out.size()+n>1_500_000)error("Слишком большой маршрут");out.write(buffer,0,n)};out.toString("UTF-8")}
            return AgentRoute.parse(JSONObject(body))
        }finally{conn?.disconnect();conn=null;RouteRequestGate.finish(android.os.SystemClock.elapsedRealtime(),rateLimited)}
    }
}
