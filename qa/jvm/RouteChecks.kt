package dev.lumen.chat
import org.json.JSONObject
import kotlin.math.abs
fun main(){
 val a=RoutePoint(0.0,0.0);val b=RoutePoint(0.0,1.0)
 check(abs(AgentRoute.distance(a,b)-111195.08)<2)
 check(AgentRoute.coordinates("55.3, 37.5")==RoutePoint(55.3,37.5));check(AgentRoute.coordinates("91,0")==null)
 check(AgentRoute.url(a,b).startsWith("https://routing.openstreetmap.de/routed-car/route/v1/driving/0.0,0.0;1.0,0.0?"))
 val route=AgentRoute.parse(JSONObject("""{"code":"Ok","routes":[{"distance":120000,"duration":6000,"geometry":{"type":"LineString","coordinates":[[0,0],[1,0]]}}]}"""))
 check(route.meters==120000.0 && route.seconds==6000.0&&route.points==listOf(a,b))
 check(runCatching{AgentRoute.parse(JSONObject("""{"code":"NoRoute"}"""))}.isFailure)
 check(RouteRequestGate.begin(1000));check(!RouteRequestGate.begin(3000));RouteRequestGate.finish(1100,false);check(!RouteRequestGate.begin(1999));check(RouteRequestGate.begin(2000));RouteRequestGate.finish(2100,true);check(!RouteRequestGate.begin(62099));check(RouteRequestGate.begin(62100));RouteRequestGate.finish(62101,false)
 println("Route fixtures PASS: haversine, coordinates, fixed endpoint/order, actual geometry, error, non-concurrent 1/s, 429 cooldown")
}
