package dev.lumen.chat

import java.lang.reflect.Modifier
import java.util.Base64

/** Actual expanded Regex fields from the candidate's initialized class files,
 * rather than reimplementing Kotlin interpolation in a regex source scanner. */
fun main(){
    val names=listOf("AgentTimerIntent","AgentAlarmIntent","CalculatorIntent","ChatArtifactIntent","ChatCapabilities",
        "DirectToolIntent","ExplicitWebIntent","AgentActionIntent","DocumentTurnScope","GenerationRunner","LocalAffineChart",
        "ModelToolProtocol","RouteIntent","SparkImageIntent","WeatherRecurrence","WeatherIntent","WorkMutationIntent",
        "WorkHelperIntent","WorkDeliveryIntent","NativeChartProtocol")
    var count=0
    fun emit(label:String,value:Any?){
        when(value){
            is Regex->{
                // JVM CASE_INSENSITIVE automatically adds UNICODE_CASE;
                // Android's ICU engine handles that intrinsically.
                println("$label\t${value.toPattern().flags()}\t${Base64.getEncoder().encodeToString(value.pattern.toByteArray(Charsets.UTF_8))}")
                count++
            }
            is Map<*,*>->value.values.forEachIndexed{i,v->emit("$label.$i",v)}
            is Collection<*>->value.forEachIndexed{i,v->emit("$label.$i",v)}
            is Pair<*,*>->{emit("$label.a",value.first);emit("$label.b",value.second)}
        }
    }
    for(name in names){
        val type=Class.forName("dev.lumen.chat.$name")
        for(f in type.declaredFields){
            if(!Modifier.isStatic(f.modifiers)||!listOf(Regex::class.java,Map::class.java,Collection::class.java).any{it.isAssignableFrom(f.type)})continue
            f.isAccessible=true;emit("$name.${f.name}",f.get(null))
        }
    }
    check(count>=100)
}
