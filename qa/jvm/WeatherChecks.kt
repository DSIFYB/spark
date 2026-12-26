package dev.lumen.chat
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.ZoneId
fun main(){
 val cities=AgentWeather.parseCities(JSONObject("""{"results":[{"id":7,"name":"Fixture City","admin1":"Region","country":"Country","latitude":55.0,"longitude":40.0},{"id":7,"name":"duplicate","latitude":55,"longitude":40},{"id":8,"name":"invalid","latitude":99,"longitude":40}]}"""))
 check(cities.size==1); check(cities[0].label=="Fixture City, Region, Country")
 check(AgentWeather.searchUrl("A & B").contains("name=A+%26+B&count=8"));check(!AgentWeather.searchUrl("A & B").contains("apikey"))
 val city=cities[0];check(AgentWeather.forecastUrl(city).startsWith("https://api.open-meteo.com/v1/forecast?latitude=55.0&longitude=40.0"))
 val sample=JSONObject("""{"current":{"time":"2026-12-01T10:00","temperature_2m":-4.2,"apparent_temperature":-7,"weather_code":71,"relative_humidity_2m":81,"wind_speed_10m":10},"daily":{"temperature_2m_min":[-9],"temperature_2m_max":[-2],"precipitation_probability_max":[null]}}""")
 val f=WeatherForecast.parse(city,sample,123L);check(f.temperature==-4.2 && f.min==-9.0 && f.rain==null);check(WeatherForecast.stored(f.json())==f);check(weatherCondition(f.condition)=="Снег")
 val now=ZonedDateTime.of(2026,12,1,7,30,0,0,ZoneId.of("Europe/Paris"));check(AgentWeatherStore.nextRun(now,8,0).dayOfMonth==1);check(AgentWeatherStore.nextRun(now,7,0).dayOfMonth==2)
 println("Weather fixtures PASS (city validity, duplicate, encoded search, fixed forecast URL, JSON/nulls, weather code, next-day scheduling)")
}
