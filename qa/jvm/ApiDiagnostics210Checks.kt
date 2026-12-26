package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val KEY_SECRET="private-secret-key-diagnostic-abcdef"
private const val PROMPT_SECRET="PRIVATE-PROMPT-abcdef"
private const val BODY_SECRET="PRIVATE-BODY-abcdef"
private const val MODEL_SECRET="/secret/user/file?token=abcdef"
private const val TOOL_SECRET="PRIVATE-TOOL-abcdef"
private val cfg=ApiConfig("https://example.invalid/v1",KEY_SECRET)
private class DiagnosticHttp(url:URL, private val status:Int=200,
                             private val bodyText:String="""{"choices":[{"message":{"content":"$BODY_SECRET"}}],"model":"$KEY_SECRET","usage":{"prompt_tokens":12,"completion_tokens":3}}""",
                             private val inputOverride:InputStream?=null,private val mime:String="application/json"):HttpURLConnection(url){
    private val raw=ByteArrayOutputStream()
    override fun connect(){}
    override fun disconnect(){}
    override fun usingProxy()=false
    override fun setRequestProperty(key:String,value:String){}
    override fun getResponseCode()=status
    fun payload()=JSONObject(raw.toString("UTF-8"))
    override fun getOutputStream()=raw
    override fun getContentType()=mime
    override fun getInputStream()=inputOverride?:ByteArrayInputStream(bodyText.toByteArray())
    override fun getErrorStream()=ByteArrayInputStream(bodyText.toByteArray())
}
private fun JSONObject.rows():List<JSONObject>{
    val a=getJSONArray("records")
    return (0 until a.length()).map(a::getJSONObject)
}
private fun transport(status:Int=200,raw:String?=null)=OpenAiTransport{url->
    if(raw==null)DiagnosticHttp(url,status)else DiagnosticHttp(url,status,raw)
}
private val messages=listOf(RequestMessage("user",PROMPT_SECRET))
private fun verifyRedaction(){
    val d=SparkApiDiagnostics
    d.discard();check(!d.isRecording&&d.count==0)
    transport().stream(cfg,MODEL_SECRET,messages){}
    check(d.stopSnapshot()==null)
    check(d.start()&&!d.start()&&d.count==0)
    transport(raw="""{"data":[{"id":"$KEY_SECRET","display_name":"$BODY_SECRET"}]}""").listModels(cfg)
    repeat(2){transport().stream(cfg,MODEL_SECRET,messages){}}
    val args=JSONObject().put("q",TOOL_SECRET).toString()
    val tc=JSONObject().put("id","call_synthetic").put("type","function").put("function",
        JSONObject().put("name","calculator").put("arguments",args))
    val res=JSONObject().put("choices",JSONArray().put(JSONObject().put("finish_reason","tool_calls")
        .put("message",JSONObject().put("tool_calls",JSONArray().put(tc)))))
    val defs=JSONArray().put(JSONObject().put("type","function").put("function",JSONObject().put("name","calculator")))
    transport(raw=res.toString()).streamNative(cfg,"gpt-test",messages,null,null,ApiCall(),NativeToolMode(defs),{}, {},{})
    val local=d.beginLocalAction("alarm")
    d.finishLocalAction(local,"not_confirmed","model_no_confirmation")
    check(d.beginLocalAction(TOOL_SECRET)==null)
    val raw=d.stopSnapshot()!!
    for(secret in listOf(KEY_SECRET,PROMPT_SECRET,BODY_SECRET,MODEL_SECRET,TOOL_SECRET,"example.invalid","call_synthetic"))
        check(!raw.contains(secret)){"Sensitive field escaped capture"}
    val rows=JSONObject(raw).rows()
    check(rows.size==5)
    check(rows.first().getString("operation")=="models")
    check(rows[1].getString("model_alias")==rows[2].getString("model_alias"))
    check(rows[1].getJSONObject("usage").getInt("input_tokens")==12)
    check(rows[1].getInt("http_status")==200 && rows[1].getString("outcome")=="ok")
    val nr=rows[3];check(nr.getString("operation")=="native"&&nr.getString("model_family")=="gpt")
    check(nr.getJSONArray("tools").length()==2 && "calculator" in nr.toString())
    check(rows[4].getString("local_action")=="alarm"&&rows[4].getString("detail_code")=="model_no_confirmation")
    check(!d.isRecording&&d.count==0)
    println("PASS 1 — capture off by default, model aliases, actual tokens and allowlisted actions only, no prompt/key/body/URL/tool ID/arguments leaked")
}

private fun verifyErrorsAndEpochs(){
    val d=SparkApiDiagnostics
    check(d.start())
    try{transport(429,"""{"error":"$KEY_SECRET $PROMPT_SECRET"}""").stream(cfg,"gpt-test",messages){};error("expected failure")}
    catch(e:ApiException){check(e.statusCode==429)}
    val started=CountDownLatch(1)
    val resume=CountDownLatch(1)
    val failure=AtomicReference<Throwable?>()
    val transport=OpenAiTransport{url->
        DiagnosticHttp(url,inputOverride=object:InputStream(){
            private val bytes=ByteArrayInputStream("""{"choices":[{"message":{"content":"$BODY_SECRET"}}]}""".toByteArray())
            private var first=true
            override fun read():Int{
                if(first){first=false;started.countDown();check(resume.await(5,TimeUnit.SECONDS))}
                return bytes.read()
            }
        })
    }
    val worker=Thread{
        try{transport.stream(cfg,"gpt-test",messages){}}
        catch(e:Throwable){failure.set(e)}
    }
    worker.start()
    check(started.await(5,TimeUnit.SECONDS))
    val late=d.beginLocalAction("alarm")
    val first=JSONObject(d.stopSnapshot()!!).rows()
    check(first.size==3 && first[0].getString("error")=="http_rate_limit")
    check(first[0].getInt("http_status")==429 && first[0].getString("failure_stage")=="http_status" && first[1].getString("outcome")=="in_progress")
    check(d.start())
    resume.countDown();worker.join(5000);check(!worker.isAlive&&failure.get()==null)
    d.finishLocalAction(late,"error","registration_failed")
    check(d.count==0)
    try{
        OpenAiTransport{url->DiagnosticHttp(url,inputOverride=object:InputStream(){
            override fun read():Int=throw IOException("$KEY_SECRET $BODY_SECRET")
        })}.stream(cfg,"gpt-else",messages){}
        error("expected connection failure")
    }catch(_:ApiException){}
    val second=JSONObject(d.stopSnapshot()!!).rows()
    check(second.size==1&&second[0].getString("error")=="disconnected")
    check(second[0].getString("outcome")=="error"&&second[0].getInt("http_status")==200&&second[0].getString("failure_stage")=="before_parsed_frame")
    check(!second[0].toString().contains(KEY_SECRET))
    check(d.start())
    repeat(520){d.finishLocalAction(d.beginLocalAction("calculator"),"ok","completed")}
    val bounded=JSONObject(d.stopSnapshot()!!)
    check(bounded.rows().size==512&&bounded.getInt("omitted_records")==8)
    check(d.start());d.discard();check(!d.isRecording&&d.stopSnapshot()==null)
    println("PASS 2 — HTTP 429 and disconnected classified, parallel in-flight/late callback isolated by capture epoch, bounded 512 records and discard")
}
private fun verifyDetailedDelivery(){
    val d=SparkApiDiagnostics
    check(d.start())
    val packets=listOf(
        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"$TOOL_SECRET\"}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"content\":\"$BODY_SECRET\"}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{\"content\":\"✅\"}}]}\n\n",
        "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":6}}\n\n",
        "data: [DONE]\n\n"
    ).map{it.toByteArray(Charsets.UTF_8)}
    class Paced:InputStream(){
        var index=0;var pos=0
        override fun read():Int { val b=ByteArray(1);return if(read(b,0,1)<0)-1 else b[0].toInt() and 255 }
        override fun read(b:ByteArray,off:Int,len:Int):Int {
            if(len==0)return 0
            while(index<packets.size&&pos==packets[index].size){index++;pos=0;if(index<packets.size)Thread.sleep(24)}
            if(index>=packets.size)return -1
            val n=minOf(len,packets[index].size-pos);packets[index].copyInto(b,off,pos,pos+n);pos+=n;return n
        }
    }
    val output=StringBuilder()
    OpenAiTransport{url->DiagnosticHttp(url,inputOverride=Paced(),mime="text/event-stream")}.stream(cfg,"gpt-test",messages){output.append(it)}
    check(output.toString()==BODY_SECRET+"✅")
    transport(raw="""{"choices":[{"message":{"content":"whole"},"finish_reason":"length"}]}""").stream(cfg,"gpt-test",messages){}
    val returned=SparkApiDiagnostics.measureLocal("read_page"){Thread.sleep(10);"$BODY_SECRET"}
    check(returned==BODY_SECRET)
    SparkApiDiagnostics.measureLocal("quickjs",{v:Int->v==0}){124}
    try{SparkApiDiagnostics.measureLocal("search"){throw object:IOException(TOOL_SECRET),DiagnosticToolFailure{override val diagnosticCode="quota_limit"}}}catch(_:IOException){}
    val json=d.stopSnapshot()!!;val rows=JSONObject(json).rows()
    check(JSONObject(json).getString("schema")=="spark-api-diagnostics-v2")
    check(rows.size==5)
    for(secret in listOf(KEY_SECRET,PROMPT_SECRET,BODY_SECRET,TOOL_SECRET,"example.invalid"))check(!json.contains(secret))
    val delivery=rows[0].getJSONObject("delivery")
    check(delivery.getString("format")=="event_stream"&&delivery.getBoolean("reasoning_observed")&&delivery.getString("finish_reason")=="stop")
    check(delivery.getLong("provider_frames")==4L&&delivery.getLong("text_chunks")==2L&&delivery.getLong("output_utf16_units")==output.length.toLong())
    check(delivery.getLong("first_text_ms")>=delivery.getLong("first_provider_frame_ms")&&delivery.getLong("last_text_ms")>delivery.getLong("first_text_ms"))
    check(delivery.getDouble("received_utf16_units_per_second")>0&&delivery.getDouble("reported_completion_tokens_per_second_over_request")>0)
    val whole=rows[1].getJSONObject("delivery")
    check(rows[1].getString("error")=="truncated")
    check(whole.getString("format")=="json"&&whole.getLong("text_chunks")==1L&&whole.getString("finish_reason")=="length")
    check(!whole.has("received_utf16_units_per_second")&&!whole.has("reported_completion_tokens_per_second_over_request"))
    check(rows[2].getString("local_action")=="read_page"&&rows[2].getLong("duration_ms")>=8)
    check(rows[3].getString("outcome")=="error"&&rows[3].getString("local_action")=="quickjs")
    check(rows[4].getString("detail_code")=="quota_limit")
    println("PASS 3 — timed genuine SSE vs JSON, first frame/text, reported token-rate only with usage, local action durations and safe errors; no text recorded")
}
fun main(){verifyRedaction();verifyErrorsAndEpochs();verifyDetailedDelivery();verifyFailureBoundaries()}

private fun verifyFailureBoundaries(){
    val d=SparkApiDiagnostics
    check(d.start())
    fun failure(status:Int,json:String,kind:String,effort:String?=null) {
        var requests=0
        lateinit var http:DiagnosticHttp
        val api=OpenAiTransport{url->requests++;DiagnosticHttp(url,status,json).also{http=it}}
        val error=runCatching{api.stream(cfg,"gpt-test",messages,effort){}}.exceptionOrNull()
        check(requests==1 && error is ApiException && d.classify(error,status).name==kind)
        check(BODY_SECRET !in error.message.orEmpty())
        if(status==502||status==504){
            val payload=http.payload()
            check(payload.getString("model")=="gpt-test"&&payload.getString("reasoning_effort")=="high")
        }
    }
    failure(429,"""{"error":{"code":"insufficient_quota","message":"$BODY_SECRET"}}""","HTTP_QUOTA")
    failure(429,"""{"error":{"message":"insufficient_quota"}}""","HTTP_RATE_LIMIT")
    failure(422,"""{"error":{"param":"reasoning_effort","code":"unsupported_value"}}""","UNSUPPORTED_REASONING","high")
    failure(502,"{}","HTTP_SERVER","high")
    failure(503,"{}","HTTP_SERVER")
    failure(504,"{}","TIMEOUT","high")
    failure(200,"""{"choices":[{"message":{"content":"$BODY_SECRET"},"finish_reason":"tool_calls"}]}""","MALFORMED_TOOL")
    failure(200,"""{"choices":[{"message":{"content":"ok","tool_calls":{}}}]}""","MALFORMED_TOOL")
    var attempts=0
    val partial="data: {\"choices\":[{\"delta\":{\"content\":\"abc\"}}]}\n\n".toByteArray()
    val broken=object:InputStream(){
        var cursor=0
        override fun read():Int {
            if(cursor==partial.size)throw java.net.SocketTimeoutException(BODY_SECRET)
            return partial[cursor++].toInt() and 255
        }
    }
    var received=""
    val stalled=OpenAiTransport{url->attempts++;DiagnosticHttp(url,inputOverride=broken,mime="text/event-stream")}
    val stopped=runCatching{stalled.stream(cfg,"gpt-test",messages){received+=it}}.exceptionOrNull()
    check(stopped is ApiException && stopped.interruption==ApiInterruption.IDLE_TIMEOUT && received=="abc" && attempts==1)
    val defs=JSONArray("""[{"type":"function","function":{"name":"calculator"}}]""")
    var released=false
    fun streamPart(delta:String,finish:String)=
        "data: "+JSONObject().put("choices",JSONArray().put(JSONObject().put("delta",JSONObject(delta)).put("finish_reason",finish)))+"\n\ndata: [DONE]\n\n"
    val invalidArgs=JSONObject().put("name","calculator").put("arguments","{\"x\":1,\"x\":2}")
    val malformed=JSONObject().put("tool_calls",JSONArray().put(JSONObject().put("index",0).put("id","call_1").put("function",invalidArgs)))
    for(delta in listOf("""{"content":"text"}""",malformed.toString())){
        val api=OpenAiTransport{url->DiagnosticHttp(url,bodyText=streamPart(delta,"tool_calls"),mime="text/event-stream")}
        val e=runCatching{api.streamNative(cfg,"gpt-test",messages,null,null,ApiCall(),NativeToolMode(defs),{},{released=true},{})}.exceptionOrNull()
        check(e is ApiException && e.malformedTool && !released)
    }
    val raw=d.stopSnapshot()!!
    check(listOf(BODY_SECRET,KEY_SECRET,PROMPT_SECRET).none{it in raw})
    for(status in listOf(502,504))check(JSONObject(raw).rows().single{it.optInt("http_status")==status}.getString("sent_reasoning_effort")=="high")
    check(JSONObject(raw).rows().any{it.optString("error")=="timeout" && it.optString("failure_stage")=="during_delivery"})
    check(JSONObject(raw).rows().filter{it.optString("error")!="timeout"}.takeLast(4).all{it.getString("error")=="malformed_tool"})
    println("PASS quota/rate/effort/timeout/server and malformed JSON/SSE tool calls, zero dispatch, no replay or private logs")
}
