package dev.lumen.chat

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

fun main() {
    val berlin=ZoneId.of("Europe/Berlin")
    fun civil(utc:String,zone:ZoneId=berlin)=Instant.parse(utc).atZone(zone)
    val parsed=checkNotNull(WeatherRecurrence.parse("Присылай погоду в Бузулуке по воскресеньям в 02:30"))
    val city=AgentWeather.parseCities(org.json.JSONObject("""{"results":[{"id":571557,"name":"Бузулук","admin1":"Оренбургская область","country":"Россия","latitude":52.78,"longitude":52.26}]}""")).single()
    check(WeatherCity.parse(city.json())==city)
    val recurring=WeatherSchedule("462c5ec8-491a-4263-8c82-3a4be5c28dc0",city,checkNotNull(parsed.prefill.hour),
        checkNotNull(parsed.prefill.minute),parsed.prefill.weekdaysMask)
    fun next(now:ZonedDateTime)=AgentWeatherStore.nextRun(now,recurring.hour,recurring.minute,recurring.weekdaysMask)
    // 02:30 doesn't exist. Java resolves the user's wall-time slot to 03:30.
    val springBefore=civil("2026-03-29T01:05:00Z")
    val springOccurrence=civil("2026-03-29T01:30:00Z")
    check(springBefore.hour==3&&next(springBefore)==springOccurrence)
    check(!AgentWeatherStore.dueOn(springBefore,recurring)){"stale job started 25 minutes before the registered DST-shifted slot"}
    check(!AgentWeatherStore.dueOn(springOccurrence.minusNanos(1),recurring))
    check(AgentWeatherStore.dueOn(springOccurrence,recurring))
    println("PASS spring gap: a stale wake cannot fetch before the registered shifted time")

    // 02:30 occurs twice. A delayed wake at 02:05 second offset is actually
    // 35 minutes AFTER the selected first occurrence, not 25 minutes before.
    val fallOccurrence=civil("2026-10-25T00:30:00Z")
    val fallDelayed=civil("2026-10-25T01:05:00Z")
    val fallRepeated=civil("2026-10-25T01:30:00Z")
    check(next(fallOccurrence.minusSeconds(1))==fallOccurrence)
    check(fallDelayed.hour==2&&fallDelayed.minute==5)
    check(AgentWeatherStore.dueOn(fallDelayed,recurring)){"delayed job lost a valid Sunday during the repeated DST hour"}
    check(next(fallDelayed).toInstant()==Instant.parse("2026-11-01T01:30:00Z"))
    val attempt="${recurring.token}:${fallDelayed.toLocalDate()}"
    check(AgentWeatherStore.canClaimDate(recurring.token,fallDelayed.toLocalDate(),null))
    check(AgentWeatherStore.dueOn(fallRepeated,recurring)&&!AgentWeatherStore.canClaimDate(recurring.token,fallRepeated.toLocalDate(),attempt))
    check(!AgentWeatherStore.canClaimDate(recurring.token,fallOccurrence.toLocalDate().minusDays(7),attempt))
    check(AgentWeatherStore.canClaimDate(recurring.token,next(fallDelayed).toLocalDate(),attempt))
    check(!AgentWeatherStore.dueOn(civil("2026-10-26T14:00:00Z"),recurring))
    println("PASS fall overlap: delayed Sunday can run, second offset and wall-clock rollback cannot replay a consumed date")

    val phoneZone=ZoneId.of("Asia/Yekaterinburg")
    val before=civil("2026-12-27T00:20:00Z",phoneZone)
    val sundayMorning=recurring.copy(hour=8,minute=0)
    val phoneDue=AgentWeatherStore.nextRun(before,8,0,sundayMorning.weekdaysMask)
    check(phoneDue.toInstant()==Instant.parse("2026-12-27T03:00:00Z"))
    check(!AgentWeatherStore.dueOn(phoneDue.minusNanos(1),sundayMorning)&&AgentWeatherStore.dueOn(phoneDue,sundayMorning))
    println("PASS normal local Sunday slot remains unchanged and independent of Open-Meteo's city/time zone")
}
