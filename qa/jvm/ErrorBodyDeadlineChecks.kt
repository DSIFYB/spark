package dev.lumen.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

private val cfg=ApiConfig("https://critic.invalid/v1","SYNTHETIC-only-private")
private val messages=listOf(RequestMessage("user","SYNTHETIC user"))
private enum class Fault { NORMAL, STALL, TRICKLE }
private class ErrorBodyHttp(url:URL, private val status:Int, private val bodyText:String, private val fault:Fault):HttpURLConnection(url){
    val reading=CountDownLatch(1)
    val disconnected=CountDownLatch(1)
    override fun connect(){}
    override fun disconnect(){disconnected.countDown()}
    override fun usingProxy()=false
    override fun getResponseCode()=status
    override fun getOutputStream()=ByteArrayOutputStream()
    override fun getContentType()="application/json"
    override fun getErrorStream():InputStream=if(fault==Fault.NORMAL)ByteArrayInputStream(bodyText.toByteArray()) else object:InputStream(){
        override fun read():Int { val b=ByteArray(1);return if(read(b,0,1)<0)-1 else b[0].toInt() and 255 }
        override fun read(b:ByteArray,off:Int,len:Int):Int{
            reading.countDown()
            if(fault==Fault.STALL){
                if(!disconnected.await(8,TimeUnit.SECONDS))throw IOException("fixture fail-safe")
                throw IOException("disconnected")
            }
            if(disconnected.await(100,TimeUnit.MILLISECONDS))throw IOException("disconnected")
            b[off]=' '.code.toByte();return 1
        }
    }
}
private fun measured(status:Int, body:String, fault:Fault, quota:Boolean=false, unsupported:Boolean=false){
    val calls=mutableListOf<ErrorBodyHttp>()
    val transport=OpenAiTransport{url->ErrorBodyHttp(url,status,body,fault).also{calls.add(it)}}
    val call=ApiCall()
    val start=System.nanoTime()
    val failure=runCatching{transport.streamWorkWithInfo(cfg,"deepseek-v4.1-flash-1214",messages,"high",null,call,{}, {},{})}.exceptionOrNull()
    val elapsed=(System.nanoTime()-start)/1_000_000L
    check(calls.size==1&&!call.isCanceled)
    check(failure is ApiException&&failure.statusCode==status&&failure.quotaExceeded==quota&&failure.unsupportedReasoning==unsupported)
    check(elapsed<4_000){"optional error body held known HTTP status for ${elapsed}ms"}
    if(fault!=Fault.NORMAL)check(elapsed in 900..3_999){"unexpected deadline: $elapsed"}
    println("PASS HTTP $status $fault in ${elapsed}ms, preserved parent and classification")
}
fun main(){
    measured(429,"""{"error":{"code":"insufficient_quota"}}""",Fault.NORMAL,quota=true)
    measured(400,"""{"error":{"param":"reasoning_effort","code":"unsupported_value"}}""",Fault.NORMAL,unsupported=true)
    measured(429,"",Fault.STALL)
    measured(429,"",Fault.TRICKLE)
    measured(422,"",Fault.STALL)
    val call=ApiCall()
    val conn=ErrorBodyHttp(URL("https://critic.invalid"),429,"",Fault.STALL)
    val t=OpenAiTransport{conn}
    val stop=thread(isDaemon=true){
        check(conn.reading.await(3,TimeUnit.SECONDS))
        call.cancel()
    }
    val start=System.nanoTime()
    val failure=runCatching{t.streamWorkWithInfo(cfg,"deepseek-v4.1-flash-1214",messages,"high",null,call,{}, {},{})}.exceptionOrNull()
    stop.join(3_000)
    check(failure is CancellationException&&call.isCanceled&&(System.nanoTime()-start)/1_000_000L<4_000)
    println("PASS parent cancellation is authoritative even while bounded detail is read")
}
