package dev.lumen.chat

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.lang.management.ManagementFactory
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import java.time.ZoneId
import org.json.JSONObject

private const val LATENCY_ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val LATENCY_MODEL="deepseek-v4.1-flash-1214"
private const val LATENCY_EFFORT="max"
private const val LATENCY_PROMPT="Ответь ровно одной короткой фразой: почему небо голубое?"

private fun connectionFactory():(URL)->HttpURLConnection{
    val proxyUri=System.getenv("HTTPS_PROXY")?.takeIf{it.isNotBlank()}?.let(URI::create)
    val proxy=proxyUri?.let{Proxy(Proxy.Type.HTTP,InetSocketAddress(it.host,it.port))}?:Proxy.NO_PROXY
    val cert=System.getenv("CODEX_PROXY_CERT")?.let(::File)?.takeIf{it.isFile}
    val factory=cert?.let {
        val store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null)
        it.inputStream().use{input->CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed{i,c->store.setCertificateEntry("proxy-$i",c)}}
        val manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(store)
        SSLContext.getInstance("TLS").apply{init(null,manager.trustManagers,null)}.socketFactory
    }
    return {url->
        check(url.protocol=="https"&&url.host=="lachuga.shop"&&url.path=="/api/llm/v1/chat/completions")
        (url.openConnection(proxy) as HttpsURLConnection).apply{if(factory!=null)sslSocketFactory=factory}
    }
}
private fun N()=System.nanoTime()
private fun cpu():Long?=runCatching{ManagementFactory.getThreadMXBean().currentThreadCpuTime.takeIf{it>=0}}.getOrNull()
private fun ms(a:Long?,b:Long?):String=if(a==null||b==null)"NA" else ((b-a)/1_000_000.0).let{"%.3f".format(java.util.Locale.ROOT,it)}
private class WireTimes(val label:String){
    val start=N()
    val cpuStart=cpu();var cpuEnd:Long?=null
    var appTransportStart:Long?=null
    var open:Long?=null;var outputRequest:Long?=null;var outputReady:Long?=null
    var outputClosed:Long?=null;var headers:Long?=null;var status:Int?=null
    var firstRaw:Long?=null;var firstFrame:Long?=null;var lastRaw:Long?=null;var doneFrame:Long?=null
    var firstVisible:Long?=null;var lastReadAtFirstVisible:Long?=null
    var lastVisible:Long?=null;var consumeEnd:Long?=null;var finish:Long?=null
    var rawBytes=0L;var frames=0;var visibleChars=0;var chunks=0
    var sentMax=false;var reportedInput:Int?=null;var reportedOutput:Int?=null;var cached:Int?=null
    var modelConflict=false;var truncated=false;var ok=false
    var reportedModel:String?=null;var reportedEffort:String?=null;var reasoningObserved=false
    var connectMs=12_000;var readMs=180_000
    private val prefix=StringBuilder(32)
    private var lineBytes=0
    fun raw(bytes:ByteArray,off:Int,count:Int){
        if(count<=0)return
        val now=N();if(firstRaw==null)firstRaw=now;lastRaw=now;rawBytes+=count
        // Timestamp data-frame arrival at the actual stream-read boundary.
        // Keep only a tiny prefix in RAM to classify data: / [DONE]; no reasoning
        // text, SSE bodies or credential is persisted or printed.
        for(i in off until off+count){
            val c=bytes[i].toInt() and 255
            if(c==10){
                val p=prefix.toString().trim()
                if(p.startsWith("data:")){
                    frames++;if(firstFrame==null)firstFrame=now
                    if(lineBytes<32&&p.substringAfter(':').trim()=="[DONE]")doneFrame=now
                }
                lineBytes=0;prefix.setLength(0)
            }else{
                lineBytes++
                if(prefix.length<32)prefix.append(c.toChar())
            }
        }
    }
    fun text(s:String){
        if(s.isEmpty())return
        val now=N();if(firstVisible==null){firstVisible=now;lastReadAtFirstVisible=lastRaw};lastVisible=now
        visibleChars+=s.length;chunks++
    }
    fun metadata(usage:ApiUsage?){if(usage!=null){reportedInput=usage.inputTokens;reportedOutput=usage.outputTokens;cached=usage.cachedTokens}}
    fun report(){
        println("METRIC label=$label ok=$ok status=$status sent_max=$sentMax total_ms=${ms(start,finish)} " +
            "before_transport_ms=${ms(start,appTransportStart)} serialize_open_ms=${ms(appTransportStart,open)} " +
            "open_to_output_ms=${ms(open,outputReady)} write_close_ms=${ms(outputReady,outputClosed)} headers_wait_ms=${ms(outputClosed,headers)} " +
            "header_to_raw_ms=${ms(headers,firstRaw)} first_raw_ms=${ms(start,firstRaw)} first_data_line_ms=${ms(start,firstFrame)} " +
            "first_content_ms=${ms(start,firstVisible)} raw_to_content_ms=${ms(firstRaw,firstVisible)} data_line_to_content_ms=${ms(firstFrame,firstVisible)} " +
            "last_read_to_first_visible_ms=${ms(lastReadAtFirstVisible,firstVisible)} local_thread_cpu_ms=${ms(cpuStart,cpuEnd)} " +
            "last_visible_ms=${ms(start,lastVisible)} last_raw_ms=${ms(start,lastRaw)} done_ms=${ms(start,doneFrame)} " +
            "transport_end_ms=${ms(start,consumeEnd)} post_transport_ms=${ms(consumeEnd,finish)} " +
            "raw_bytes=$rawBytes data_lines=$frames text_chunks=$chunks visible_chars=$visibleChars " +
            "input=$reportedInput output=$reportedOutput cached=$cached model_reported=${reportedModel!=null} reported_model_matches_requested=${reportedModel==LATENCY_MODEL} model_conflict=$modelConflict truncated=$truncated reported_effort=${reportedEffort?:"unknown"} reasoning_observed=$reasoningObserved")
    }
}
/** The real app calls this HttpURLConnection. Request bytes are teed once, then
 * written unchanged to its identical TLS/proxy delegate. Only synthetic JSON
 * bytes are retained in RAM; no response body or auth header is retained. */
private class MeteredConnection(url:URL,private val real:HttpURLConnection,private val t:WireTimes,
                                private val capture:ByteArrayOutputStream):HttpURLConnection(url){
    private var wrappedInput:InputStream?=null
    override fun connect()=real.connect()
    override fun disconnect()=real.disconnect()
    override fun usingProxy()=real.usingProxy()
    override fun setInstanceFollowRedirects(v:Boolean){real.instanceFollowRedirects=v}
    override fun setConnectTimeout(v:Int){t.connectMs=v;real.connectTimeout=v}
    override fun setReadTimeout(v:Int){t.readMs=v;real.readTimeout=v}
    override fun setUseCaches(v:Boolean){real.useCaches=v}
    override fun setRequestMethod(v:String){real.requestMethod=v}
    override fun setRequestProperty(k:String,v:String){real.setRequestProperty(k,v)}
    override fun getRequestProperty(k:String):String?=real.getRequestProperty(k)
    override fun setDoOutput(v:Boolean){real.doOutput=v}
    override fun setFixedLengthStreamingMode(v:Int){real.setFixedLengthStreamingMode(v)}
    override fun getHeaderField(name:String?):String?=real.getHeaderField(name)
    override fun getContentType():String?=real.contentType
    override fun getResponseCode():Int{
        val value=real.responseCode;t.status=value;if(t.headers==null)t.headers=N();return value
    }
    override fun getErrorStream():InputStream?=real.errorStream
    override fun getOutputStream():OutputStream {
        t.outputRequest=N()
        val out=real.outputStream;t.outputReady=N()
        return object:FilterOutputStream(out){
            override fun write(b:Int){out.write(b);capture.write(b)}
            override fun write(b:ByteArray,off:Int,len:Int){out.write(b,off,len);capture.write(b,off,len)}
            override fun close(){super.close();t.outputClosed=N()}
        }
    }
    override fun getInputStream():InputStream{
        wrappedInput?.let{return it}
        return object:FilterInputStream(real.inputStream){
            override fun read():Int{
                val value=`in`.read()
                if(value>=0)t.raw(byteArrayOf(value.toByte()),0,1)
                return value
            }
            override fun read(b:ByteArray,off:Int,len:Int):Int{
                val count=`in`.read(b,off,len);if(count>0)t.raw(b,off,count);return count
            }
        }.also{wrappedInput=it}
    }
}
private fun visible(v:Any?):String=when(v){
    is String->v
    is org.json.JSONArray->(0 until v.length()).mapNotNull{v.optJSONObject(it)?.optString("text")}.joinToString("")
    else->""
}
private fun consumeDirect(conn:HttpURLConnection,t:WireTimes):Boolean{
    var done=false;var finishReason:String?=null
    fun observe(obj:JSONObject){
        val choice=obj.optJSONArray("choices")?.optJSONObject(0)
        val d=choice?.optJSONObject("delta")?:choice?.optJSONObject("message")
        val content=visible(d?.opt("content"))
        val reason=(choice?.opt("finish_reason") as? String)?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf{it.isNotBlank()}
        check(reason !in setOf("content_filter","error","failed","cancelled","canceled","aborted","timeout"))
        if(finishReason!=null)check(content.isEmpty()&&(reason==null||reason==finishReason))
        if((d?.optJSONArray("tool_calls")?.length()?:0)>0)error("Unexpected tool")
        t.text(content)
        if(reason!=null)finishReason=reason
        t.reasoningObserved=t.reasoningObserved||(d?.opt("reasoning_content") as? String)?.isNotBlank()==true||(d?.opt("reasoning") as? String)?.isNotBlank()==true
        t.reportedEffort=ReasoningProfiles.normalize((obj.opt("reasoning_effort") as? String)?:obj.optJSONObject("reasoning")?.optString("effort"))?:t.reportedEffort
        val usage=obj.optJSONObject("usage")
        if(usage!=null){
            fun count(k:String)=usage.optInt(k,-1).takeIf{it>=0}
            t.reportedInput=count("prompt_tokens")?:count("input_tokens")?:t.reportedInput
            t.reportedOutput=count("completion_tokens")?:count("output_tokens")?:t.reportedOutput
            t.cached=usage.optJSONObject("prompt_tokens_details")?.optInt("cached_tokens",-1)?.takeIf{it>=0}?:t.cached
        }
        val reported=obj.optString("model").takeIf{it.isNotBlank()}
        if(reported!=null&&t.reportedModel!=null&&reported!=t.reportedModel)t.modelConflict=true
        t.reportedModel=if(t.modelConflict)null else reported?:t.reportedModel
        if(reason in setOf("length","max_tokens"))t.truncated=true
        if(obj.has("error")&&!obj.isNull("error"))error("Provider response error")
    }
    val jsonDelivery=conn.contentType.orEmpty().contains("json",ignoreCase=true)
    InputStreamReader(conn.inputStream,Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)).buffered().use{reader->
        if(jsonDelivery){
            // Bound direct JSON response in RAM; no byte dump.
            val text=StringBuilder();val buf=CharArray(4096)
            while(true){val n=reader.read(buf);if(n<0)break;check(text.length+n<=2_000_000);text.append(buf,0,n)}
            observe(JSONObject(text.toString()))
        }else{
            val data=StringBuilder();var event="";var first=true
            fun dispatch(){
                check(event!="error");event=""
                val value=data.toString().trim();data.setLength(0)
                if(value=="[DONE]"){done=true;return}
                if(value.isNotEmpty())observe(JSONObject(value))
            }
            while(!done){
                val raw=reader.readLine()?:break
                val line=if(first)raw.removePrefix("\uFEFF")else raw;first=false
                check(line.length<=2_000_000)
                val field=line.substringBefore(':')
                val value=line.substringAfter(':',"").removePrefix(" ")
                when{
                    line.isEmpty()->dispatch()
                    field=="event"->event=value
                    field=="data"->{
                        check(data.length+value.length+1<=2_000_000)
                        if(data.isNotEmpty())data.append('\n')
                        data.append(value)
                    }
                }
            }
            if(!done&&(data.isNotEmpty()||event=="error"))dispatch()
        }
    }
    return t.visibleChars>0&&(jsonDelivery||done||finishReason!=null)&&!t.truncated&&!t.modelConflict
}
fun main(){
    val key=readln().trim().also{require(it.isNotBlank())}
    val config=ApiConfig(LATENCY_ENDPOINT,key)
    val factory=connectionFactory()
    val synthetic=ByteArrayOutputStream()
    val app=WireTimes("spark")
    var appCalls=0
    val api=OpenAiTransport{url->
        check(appCalls==1&&app.open==null){"Exactly one app HTTP request"}
        app.open=N();MeteredConnection(url,factory(url),app,synthetic)
    }
    val settings=ChatSettings(baseUrl=LATENCY_ENDPOINT,model=LATENCY_MODEL,memoryEnabled=false,contextTokens=32768,temperature=0.3)
    val thread=ChatThread(title="Synthetic latency",draft=LATENCY_PROMPT)
    val req=GenerationRequest(thread,listOf(ChatMessage("user",LATENCY_PROMPT)),thread.title,true,settings,config,LATENCY_EFFORT,false,"",
        modelDirectedTools=true,supportsNativeTools=false)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
        stream={_,_,_,_->error("Unexpected transport")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
        calculatorAvailable={true},
        modelCalculate={_,_->error("Unexpected tool in synthetic prompt")},
        streamInfo={r,m,effort,call,info,emit->
            check(appCalls==0&&r.settings.model==LATENCY_MODEL&&effort==LATENCY_EFFORT)
            appCalls++;app.appTransportStart=N()
            try{api.streamWithInfo(r.config,LATENCY_MODEL,m,effort,r.settings.temperature,call,{i->
                app.sentMax=i.sentReasoning==LATENCY_EFFORT;app.metadata(i.usage);app.modelConflict=i.modelConflict;app.truncated=i.outputTruncated
                app.reportedModel=i.reportedModel;app.reportedEffort=i.reportedReasoning;app.reasoningObserved=i.reasoningObserved;info(i)
            },{s->app.text(s);emit(s)}).also{app.metadata(it)}}
            catch(e:Exception){println("SPARK_TRANSPORT_ERROR type=${e.javaClass.simpleName} status=${(e as? ApiException)?.statusCode}");throw e}
            finally{app.consumeEnd=N()}
        }))
    app.finish=N();app.cpuEnd=cpu()
    val s=checkNotNull(ledger.snapshot(thread.id))
    app.ok=s.committed&&s.failure==null&&appCalls==1&&app.sentMax&&app.visibleChars>0&&!app.truncated&&!app.modelConflict
    app.report()
    val bytes=synthetic.toByteArray()
    if(bytes.isEmpty()||app.outputClosed==null){println("PAIR_ABORT no_complete_app_request=true");kotlin.system.exitProcess(1)}
    val payload=JSONObject(bytes.toString(Charsets.UTF_8))
    check(payload.optString("model")==LATENCY_MODEL&&payload.optString("reasoning_effort")==LATENCY_EFFORT&&payload.optBoolean("stream"))
    check(!bytes.toString(Charsets.UTF_8).contains(key)){"Unexpected secret in serialized prompt; direct call aborted"}
    val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
    println("WIRE_APP bytes=${bytes.size} sha256=$hash max_wire=true")
    val direct=WireTimes("direct")
    direct.appTransportStart=N()
    val transmitted=ByteArrayOutputStream()
    val url=URL("$LATENCY_ENDPOINT/chat/completions")
    direct.open=N()
    val conn=MeteredConnection(url,factory(url),direct,transmitted)
    try{
        conn.instanceFollowRedirects=false
        conn.connectTimeout=app.connectMs
        conn.readTimeout=app.readMs
        conn.useCaches=false
        conn.requestMethod="POST"
        conn.setRequestProperty("Authorization","Bearer $key")
        conn.setRequestProperty("Accept","text/event-stream, application/json")
        conn.doOutput=true
        conn.setRequestProperty("Content-Type","application/json; charset=utf-8")
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use{it.write(bytes)}
        check(transmitted.toByteArray().contentEquals(bytes))
        direct.sentMax=payload.optString("reasoning_effort")==LATENCY_EFFORT
        val code=conn.responseCode
        if(code in 200..299){
            direct.ok=consumeDirect(conn,direct)
        }else println("DIRECT_HTTP_ERROR status=$code")
    }catch(e:Exception){println("DIRECT_ERROR type=${e.javaClass.simpleName}")}
    finally{direct.consumeEnd=N();conn.disconnect();direct.finish=N();direct.cpuEnd=cpu()}
    direct.report()
    val same=transmitted.toByteArray().contentEquals(bytes)
    println("PAIR_RESULT app_ok=${app.ok} direct_ok=${direct.ok} exact_request_bytes=$same model=$LATENCY_MODEL effort=$LATENCY_EFFORT order=app_then_direct")
    if(!(app.ok&&direct.ok&&same))kotlin.system.exitProcess(1)
}
