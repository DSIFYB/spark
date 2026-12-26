package dev.lumen.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CancellationException
import org.json.JSONObject

/** Production transport, deterministic synthetic stream, no socket or credentials. */
private class Fixture(url:URL, private val body:()->InputStream):HttpURLConnection(url){
    val posted=ByteArrayOutputStream()
    var detached=false
    override fun connect()=Unit
    override fun disconnect(){detached=true}
    override fun usingProxy()=false
    override fun getResponseCode()=HTTP_OK
    override fun getContentType()="text/event-stream"
    override fun getInputStream()=body()
    override fun getOutputStream()=posted
}

fun main(){
    val configuration=ApiConfig("https://work-transport.invalid/v1","local-fixture")
    val messages=listOf(RequestMessage("user","A deterministic synthetic request"))
    val firstData="""data: {"choices":[{"delta":{"content":"first fragment"}}]}"""
    val finish="""data: {"choices":[{"delta":{"content":"; complete"},"finish_reason":"stop"}]}"""
    val full=": keepalive, not model output\n\n$firstData\n\n$finish\n\ndata: [DONE]\n\n"
    fun text(s:String)=ByteArrayInputStream(s.toByteArray(Charsets.UTF_8))
    val events=mutableListOf<Boolean>()
    val out=StringBuilder()
    lateinit var connection:Fixture
    var connections=0
    var response:()->InputStream={
        check(events==listOf(false)&&out.isEmpty()){"HTTP acceptance must not count as a model payload"}
        text(full)
    }
    val actual=OpenAiTransport{url->
        check(url.host=="work-transport.invalid")
        connections++
        Fixture(url,response).also{connection=it}
    }
    actual.streamWorkWithInfo(configuration,"fixture-model",messages,null,null,ApiCall(),{events+=it},{}){out.append(it)}
    check(events==listOf(false,true,true)&&out.toString()=="first fragment; complete")
    check(connection.readTimeout>=6*60_000&&connection.readTimeout<30*60_000&&connection.detached)
    val payload=JSONObject(connection.posted.toString("UTF-8"))
    check(payload.getBoolean("stream")&&!payload.has("tools")&&payload.getJSONArray("messages").length()==1)
    response={text(full)}
    actual.streamWithInfo(configuration,"fixture-model",messages,null,null,ApiCall(),{}){}
    check(connection.readTimeout==180_000&&connections==2&&connection.detached)
    println("Work transport: HTTP headers, ignored heartbeat, genuine SSE text and independent Chat timeout")

    events.clear();out.setLength(0)
    response={text(": keepalive\n\n$firstData\n\n")}
    fun error():Throwable?=runCatching {
        actual.streamWorkWithInfo(configuration,"fixture-model",messages,null,null,ApiCall(),{events+=it},{}){out.append(it)}
    }.exceptionOrNull()
    check((error() as? ApiException)?.interruption==ApiInterruption.DISCONNECTED)
    check(events==listOf(false,true)&&out.toString()=="first fragment"&&connections==3&&connection.detached)
    events.clear();out.setLength(0)
    response={throw SocketTimeoutException("fixture idle, not wall-clock")}
    check((error() as? ApiException)?.interruption==ApiInterruption.IDLE_TIMEOUT)
    check(events==listOf(false)&&out.isEmpty()&&connections==4&&connection.detached)
    events.clear()
    response={text("event: error\ndata: {}\n\n")}
    check((error() as? ApiException)?.interruption==ApiInterruption.PROVIDER_TERMINATED)
    check(connections==5&&connection.detached)
    val call=ApiCall().also{it.cancel()}
    check(runCatching{actual.streamWorkWithInfo(configuration,"fixture-model",messages,null,null,call,{},{}){}}
        .exceptionOrNull() is CancellationException&&connections==5)
    println("Work transport: partial then disconnect, idle, provider error and explicit cancel are distinct; no retry")
}
