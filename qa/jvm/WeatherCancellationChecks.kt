package dev.lumen.chat

import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.Properties

/** Disk-backed stand-in for SharedPreferences. Every read loads the file again;
 * creating a new adapter does not preserve any in-memory claim or schedule. */
private class DiskWeatherPreferences(private val file:File) {
    var rejectCommit=false
    private fun read()=Properties().apply {
        if(file.exists())file.inputStream().use{load(it)}
    }
    @Suppress("UNCHECKED_CAST")
    private fun <T> fake(type:Class<T>,call:(Any,String,Array<out Any?>)->Any?):T=
        Proxy.newProxyInstance(type.classLoader,arrayOf(type)){proxy,method,args->
            call(proxy,method.name,args.orEmpty())
        } as T
    val prefs:SharedPreferences=fake(SharedPreferences::class.java){_,method,args->
        when(method){
            "getAll"->read().entries.associate{it.key.toString() to it.value}
            "getString"->read().getProperty(args[0] as String)?:args[1]
            "contains"->read().containsKey(args[0])
            "edit"->{
                val changes=linkedMapOf<String,String?>()
                fake(SharedPreferences.Editor::class.java){editor,op,params->
                    when(op){
                        "putString"->{changes[params[0] as String]=params[1] as String?;editor}
                        "remove"->{changes[params[0] as String]=null;editor}
                        "commit"->if(rejectCommit)false else {
                            val next=read()
                            for((k,v) in changes)if(v==null)next.remove(k) else next[k]=v
                            file.outputStream().use{next.store(it,null)}
                            true
                        }
                        else->error("unexpected preference edit: $op")
                    }
                }
            }
            else->error("unexpected preference call: $method")
        }
    }
    fun schedule(token:String){
        check(prefs.edit().putString("token",token).putString("scheduledCity","fixture")
            .putString("hour","8").putString("minute","0").putString("weekdaysMask","64")
            .putString("city","saved city").putString("attempt","old attempt").commit())
    }
}

fun main(){
    val sandbox=Files.createTempDirectory("spark-weather-cancel").toFile()
    try {
        val raw="Отмени регулярный прогноз"
        val thread=ChatThread(id="00000000-0000-4000-8000-000000000002",
            projectId="00000000-0000-4000-8000-000000000001",draft=raw)
        val turn=ChatMessage("user",raw)
        val turns=thread.messages+turn
        val command=AgentActionIntent.resolve(thread,turns,true)
        check(command==AgentActionIntent.CancelWeather)
        check(AgentActionIntent.resolve(thread,turns,false)==null)
        check(AgentActionIntent.resolve(thread,turns.map{it.copy(role="assistant")},true)==null)
        check(AgentActionIntent.resolve(thread.copy(temporary=true),turns,true)==null)
        check(AgentActionIntent.resolve(thread.copy(projectId=null),turns,true)==null)
        check(AgentActionIntent.parse("«Отмени регулярный прогноз»")==null)

        val file=File(sandbox,"active.properties")
        DiskWeatherPreferences(file).schedule(newLocalId())
        var cancels=0
        val outcome=AgentWeatherStore.cancelForTurn(DiskWeatherPreferences(file).prefs,turn.id){
            cancels++
            val stored=DiskWeatherPreferences(file).prefs
            check(!stored.contains("token")&&!stored.contains("scheduledCity")&&!stored.contains("attempt"))
            check(stored.getString("city",null)=="saved city")
            true
        }
        check(outcome==AgentWeatherStore.Cancellation.CANCELLED&&cancels==1)
        val replacement=newLocalId()
        DiskWeatherPreferences(file).schedule(replacement)
        check(AgentWeatherStore.cancelForTurn(DiskWeatherPreferences(file).prefs,turn.id){
            error("a consumed chat turn must not cancel the replacement")
        }==AgentWeatherStore.Cancellation.PREVIOUSLY_CANCELLED)
        check(DiskWeatherPreferences(file).prefs.getString("token",null)==replacement)
        println("PASS: exact fresh permanent-Agent command retires only its forecast; receipt and replacement isolation survive preference reload")

        val other=File(sandbox,"absent.properties")
        val emptyTurn=newLocalId()
        check(AgentWeatherStore.cancelForTurn(DiskWeatherPreferences(other).prefs,emptyTurn){error("no job")}==
            AgentWeatherStore.Cancellation.ABSENT)
        DiskWeatherPreferences(other).schedule(replacement)
        check(AgentWeatherStore.cancelForTurn(DiskWeatherPreferences(other).prefs,emptyTurn){error("no replay")}==
            AgentWeatherStore.Cancellation.PREVIOUSLY_ABSENT)
        val store=DiskWeatherPreferences(other)
        check(store.prefs.getString("token",null)==replacement)
        val uncertainTurn=newLocalId()
        store.rejectCommit=true
        check(AgentWeatherStore.cancelForTurn(store.prefs,uncertainTurn){error("uncommitted action")}==
            AgentWeatherStore.Cancellation.UNCONFIRMED)
        check(store.prefs.getString("token",null)==replacement)
        store.rejectCommit=false
        check(AgentWeatherStore.cancelForTurn(store.prefs,uncertainTurn){false}==
            AgentWeatherStore.Cancellation.UNCONFIRMED)
        DiskWeatherPreferences(other).schedule(replacement)
        check(AgentWeatherStore.cancelForTurn(DiskWeatherPreferences(other).prefs,uncertainTurn){error("no uncertain replay")}==
            AgentWeatherStore.Cancellation.UNCONFIRMED)
        check(DiskWeatherPreferences(other).prefs.getString("token",null)==replacement)
        println("PASS: absent forecast and unconfirmed Android cancellation cannot erase a later registration; failed persistence never gives success")
    } finally { sandbox.deleteRecursively() }
}
