package dev.lumen.chat

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private class BaselineHttp(url:URL):HttpURLConnection(url){
    private val raw="""{"choices":[{"message":{"content":"partial"},"finish_reason":"length"}],"usage":{"completion_tokens":4}}"""
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun getResponseCode()=200
    override fun getContentType()="application/json"
    override fun getInputStream()=ByteArrayInputStream(raw.toByteArray())
    override fun getOutputStream()=java.io.ByteArrayOutputStream()
}
fun main(){
    val cfg=ApiConfig("https://fixture.invalid/v1","fixture-key")
    val results=ConcurrentHashMap<String,ArenaResult>()
    val done=CountDownLatch(2)
    val api=OpenAiTransport(::BaselineHttp)
    val arena=ArenaBatch(cfg,listOf("one","two"),"Test",{r->if(r.state!=ArenaState.RUNNING){results[r.modelId]=r;done.countDown()}},
        // Exact 2.7.2 production choice: stream() without outputTruncated metadata.
        {config,model,msg,call,delta->api.stream(config,model,msg,null,null,call,delta)})
    arena.start()
    check(done.await(10,TimeUnit.SECONDS))
    check(results.values.all{it.state==ArenaState.COMPLETE&&it.text=="partial"&&it.usage?.outputTokens==4})
    println("REPRO baseline: provider's explicit length termination is labeled COMPLETE in Arena")
    check(ApiCall::class.java.declaredMethods.none{it.name.startsWith("bounded")||it.name.startsWith("timeoutCap")})
    check(KeylessMcpSearchTransport::class.java.declaredConstructors.none{it.parameterCount==3})
    println("BASELINE interface: no bounded child call, inherited deadline/timeout cap, or whole-session MCP budget seam")
}
