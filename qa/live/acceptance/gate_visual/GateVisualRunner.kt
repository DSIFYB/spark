package dev.lumen.chat.visual
import dev.lumen.chat.*

import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.io.InputStream
import java.io.FilterInputStream
import java.io.OutputStream
import java.io.FilterOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URL
import java.math.BigInteger
import java.math.BigDecimal
import java.math.MathContext
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

private const val ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val DEFAULT_MODEL="deepseek-v4.1-flash-1214"
private val ALLOWED_MODELS=setOf(DEFAULT_MODEL,"kimi-k3.2-flash","gpt-6.2-sol","gpt-6.3-astra")
private val PAIRED_IDS=listOf("H005","H010","H030","H069","H028","H070","H011","H076","H026","H053","H038","H046","H013","H067","H015","H022")
private val PAIRED_CLOCK=Instant.parse("2026-12-25T18:00:00Z").toEpochMilli()
private const val FROZEN_DATASET_SHA="e6cd89e81b5d84286725d0b697653210db4266142cb52ae6e5e6d0e1340e235a"
private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
private var EFFORT="high"
private const val MAX_ROUNDS=3
private const val MAX_OUTPUT_TOKENS=35_000L
private const val TASK_SECONDS=150L
private fun now()=System.nanoTime()
private fun duration(a:Long,b:Long=now())=(b-a)/1_000_000.0
private fun wall()=System.currentTimeMillis()
private fun JSONObject.nullable(k:String,v:Any?)=put(k,v?:JSONObject.NULL)
private data class Row(val id:String,val category:String,val mode:String,val tools:String,val prompt:String,
                       val expected:String,val maxChars:Int,val expectedTool:String?)
private fun dataset(path:File):List<Row>{
    val rows=path.readLines().filter{it.isNotBlank()}.map{line->
        val p=JSONObject(line)
        Row(p.getString("id"),p.getString("category"),p.getString("mode"),p.getString("tools"),p.getString("prompt"),
            p.getString("expected"),p.optInt("max_output_chars",4096),p.optString("expected_tool").takeIf{it.isNotBlank()&&it!="null"})
    }
    check(rows.size==4&&rows.map{it.id}.distinct().size==4&&rows.map{it.prompt}.distinct().size==4)
    for(r in rows){
        check(r.id.matches(Regex("[A-Za-z0-9_-]{1,48}"))&&r.category.matches(Regex("[A-Za-z0-9_-]{1,48}")))
        check(r.mode in setOf("chat","agent")&&r.tools in setOf("none","auto","calculator","weather","route","search","artifact_csv","artifact_docx","artifact_md","artifact_html","widget"))
        check(r.expected=="nonempty"||r.expected.startsWith("exact:")||r.expected.startsWith("contains:"))
        check(r.maxChars in 1..100_000&&r.prompt.length in 1..16_000)
        check(r.expectedTool==null||r.expectedTool.matches(Regex("[a-z_]{1,32}")))
    }
    return rows
}
private fun configureConnection(): (URL)->HttpURLConnection {
    val proxyUri=System.getenv("HTTPS_PROXY")?.takeIf{it.isNotBlank()}?.let(URI::create)
    val proxy=proxyUri?.let{Proxy(Proxy.Type.HTTP,InetSocketAddress(it.host,it.port))}?:Proxy.NO_PROXY
    val cert=System.getenv("CODEX_PROXY_CERT")?.let(::File)?.takeIf{it.isFile}
    val factory=cert?.let {
        val store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null)
        it.inputStream().use{input->CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed{i,c->store.setCertificateEntry("proxy-$i",c)}}
        val manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(store)
        SSLContext.getInstance("TLS").apply{init(null,manager.trustManagers,null)}.socketFactory
    }
    // Production public anonymous tools construct their own HTTPS connections.
    // Configure the same host proxy/trust for their explicitly authorized rows.
    if(factory!=null)HttpsURLConnection.setDefaultSSLSocketFactory(factory)
    if(proxy!=Proxy.NO_PROXY)ProxySelector.setDefault(object:ProxySelector(){
        override fun select(uri:URI):List<Proxy> = if(uri.scheme=="https")listOf(proxy)else listOf(Proxy.NO_PROXY)
        override fun connectFailed(uri:URI,sa:SocketAddress,error:java.io.IOException){}
    })
    return {url->
        check(url.protocol=="https"&&url.host=="lachuga.shop"&&url.path=="/api/llm/v1/chat/completions")
        (url.openConnection(proxy) as HttpsURLConnection).apply{if(factory!=null)sslSocketFactory=factory}
    }
}
private class Round(val row:Row,val index:Int,val phase:String,val systemBytes:Int,val promptBytes:Int,val model:String){
    val start=now();val started=wall()
    var opened:Long?=null;var headers:Long?=null;var firstRaw:Long?=null;var firstFrame:Long?=null
    var lastRaw:Long?=null;var firstText:Long?=null;var status:Int?=null
    var bytes=0;var chars=0;var info:ApiResponseInfo?=null;var usage:ApiUsage?=null
    private val wire=ByteArrayOutputStream()
    fun request(b:ByteArray,off:Int,n:Int){bytes+=n;if(wire.size()+n<=262144)wire.write(b,off,n)}
    fun shapeHash():String?=runCatching{
        if(wire.size()!=bytes)return@runCatching null
        val x=JSONObject(wire.toString(Charsets.UTF_8))
        check(x.optString("model")==model&&x.optString("reasoning_effort")==EFFORT)
        x.remove("model");sha(x.toString().toByteArray(Charsets.UTF_8))
    }.getOrNull()
    var outcome="error"
    private val prefix=StringBuilder(8)
    fun raw(b:ByteArray,off:Int,n:Int){
        if(n<=0)return;val at=now();if(firstRaw==null)firstRaw=at;lastRaw=at
        if(firstFrame!=null)return
        for(i in off until off+n){
            val c=b[i].toInt() and 255
            if(c==10||c==13){if(prefix.startsWith("data:")){firstFrame=at;break};prefix.setLength(0)}
            else if(prefix.length<8)prefix.append(c.toChar())
        }
    }
    fun text(s:String){if(s.isNotEmpty()){if(firstText==null)firstText=now();chars+=s.length}}
    fun json():JSONObject{
        val end=now();val x=info;val u=usage?:x?.usage
        return JSONObject().put("id",row.id).put("category",row.category).put("mode",row.mode).put("model",model).put("round",index).put("phase",phase)
            .put("started_ms",started).put("total_ms",duration(start,end))
            .nullable("header_ms",headers?.let{duration(start,it)}).nullable("first_raw_ms",firstRaw?.let{duration(start,it)})
        .nullable("first_frame_ms",firstFrame?.let{duration(start,it)}).nullable("first_data_line_ms",firstFrame?.let{duration(start,it)}).nullable("first_text_ms",firstText?.let{duration(start,it)})
            .put("request_bytes",bytes).nullable("body_sha256_without_model",shapeHash()).put("system_bytes",systemBytes).put("prompt_bytes",promptBytes)
            .nullable("sent_effort",x?.sentReasoning?.takeIf{it in setOf("none","minimal","low","medium","high","xhigh","max","ultra")})
            .nullable("reported_effort",x?.reportedReasoning?.takeIf{it in setOf("none","minimal","low","medium","high","xhigh","max","ultra")})
            .put("reported_model_present",x?.reportedModel!=null).put("alias_equals_requested",x?.reportedModel==model)
            .nullable("known_expected_alias",x?.reportedModel?.let{it==model||model==DEFAULT_MODEL&&it=="deepseek-v4.1-flash"})
            .put("model_alias_conflict",x?.modelConflict==true).put("reasoning_observed",x?.reasoningObserved==true)
            .put("output_truncated",x?.outputTruncated==true).put("visible_chars",chars)
            .nullable("input_tokens",u?.inputTokens).nullable("output_tokens",u?.outputTokens).nullable("cached_tokens",u?.cachedTokens)
            .nullable("http_status",status).put("outcome",outcome)
            .nullable("local_pre_ms",opened?.let{duration(start,it)}).nullable("local_post_ms",lastRaw?.let{duration(it,end)})
    }
}
private class Metered(url:URL,private val real:HttpURLConnection,private val t:Round):HttpURLConnection(url){
    private var input:InputStream?=null
    override fun connect()=real.connect()
    override fun disconnect()=real.disconnect()
    override fun usingProxy()=real.usingProxy()
    override fun setInstanceFollowRedirects(v:Boolean){real.instanceFollowRedirects=v}
    override fun setConnectTimeout(v:Int){real.connectTimeout=v}
    override fun setReadTimeout(v:Int){real.readTimeout=v}
    override fun setUseCaches(v:Boolean){real.useCaches=v}
    override fun setRequestMethod(v:String){real.requestMethod=v}
    override fun setRequestProperty(k:String,v:String){real.setRequestProperty(k,v)}
    override fun getRequestProperty(k:String):String?=real.getRequestProperty(k)
    override fun setDoOutput(v:Boolean){real.doOutput=v}
    override fun setFixedLengthStreamingMode(v:Int){real.setFixedLengthStreamingMode(v)}
    override fun getHeaderField(name:String?):String?=real.getHeaderField(name)
    override fun getContentType():String?=real.contentType
    override fun getResponseCode():Int=real.responseCode.also{t.status=it;if(t.headers==null)t.headers=now()}
    override fun getErrorStream():InputStream?=real.errorStream
    override fun getOutputStream():OutputStream=object:FilterOutputStream(real.outputStream){
        override fun write(b:Int){out.write(b);t.request(byteArrayOf(b.toByte()),0,1)}
        override fun write(b:ByteArray,off:Int,len:Int){out.write(b,off,len);t.request(b,off,len)}
    }
    override fun getInputStream():InputStream{
        input?.let{return it}
        return object:FilterInputStream(real.inputStream){
            override fun read():Int=`in`.read().also{if(it>=0)t.raw(byteArrayOf(it.toByte()),0,1)}
            override fun read(b:ByteArray,off:Int,len:Int):Int=`in`.read(b,off,len).also{if(it>0)t.raw(b,off,it)}
        }.also{input=it}
    }
}
/** Exact integer/rational calculator host test double, not Rust/Android JNI. */
private data class Rat(val n:BigInteger,val d:BigInteger){
    fun normalized():Rat{require(d.signum()!=0);val g=n.gcd(d);val s=if(d.signum()<0)-BigInteger.ONE else BigInteger.ONE;return Rat(n/g*s,d/g*s).also{require(it.n.bitLength()<4096&&it.d.bitLength()<4096)}}
    operator fun plus(o:Rat)=Rat(n*o.d+o.n*d,d*o.d).normalized()
    operator fun minus(o:Rat)=Rat(n*o.d-o.n*d,d*o.d).normalized()
    operator fun times(o:Rat)=Rat(n*o.n,d*o.d).normalized()
    operator fun div(o:Rat)=Rat(n*o.d,d*o.n).normalized()
}
private fun calc(raw:String):CalculatorOutcome {
    return try{
        val s=raw.filterNot(Char::isWhitespace).replace('×','*').replace('÷','/').replace('−','-')
        require(s.length in 1..1024)
        var i=0;var depth=0
        fun take(c:Char)=if(i<s.length&&s[i]==c){i++;true}else false
        lateinit var expr:()->Rat
        fun atom():Rat = if(take('(')) expr().also{require(take(')'))} else run{
                    val start=i
                    while(i<s.length&&(s[i].isDigit()||s[i]=='.'))i++
                    require(i>start&&i-start<=100)
                    val b=BigDecimal(s.substring(start,i))
                    Rat(b.unscaledValue(),BigInteger.TEN.pow(b.scale().coerceAtLeast(0))).normalized()
                }
        fun factor():Rat{
            require(++depth<64)
            val value=when{
                take('+')->factor()
                take('-')->Rat(BigInteger.ZERO,BigInteger.ONE)-factor()
                else->{
                    val b=atom()
                    val exponent=take('^')||(s.startsWith("**",i).also{if(it)i+=2})
                    if(!exponent)b else{
                        val e=factor()
                        require(e.d==BigInteger.ONE&&e.n.bitLength()<8&&e.n.signum()>=0)
                        val power=e.n.toInt()
                        require(power<=128)
                        Rat(b.n.pow(power),b.d.pow(power)).normalized()
                    }
                }
            }
            depth--;return value
        }
        fun term():Rat{var r=factor();while(true){r=when{take('*')->r*factor();take('/')->r/factor();else->return r}}}
        expr={var r=term();while(true){when{take('+')->r+=term();take('-')->r-=term();else->break}};r}
        val x=expr();require(i==s.length)
        val decimal=BigDecimal(x.n).divide(BigDecimal(x.d),MathContext(40)).stripTrailingZeros().toPlainString()
        CalculatorOutcome.Value(x.n.toString(),x.d.toString(),decimal,x.d==BigInteger.ONE)
    }catch(_:Exception){CalculatorOutcome.Error("host_unsupported","Host bounded exact arithmetic adapter rejected the expression.")}
}
private class Budget(initial:Long){
    private var used=initial
    private var unknown=0
    @Synchronized fun allow()=used<MAX_OUTPUT_TOKENS
    @Synchronized fun record(n:Int?){if(n==null)unknown++ else used+=n.coerceAtLeast(0)}
    @Synchronized fun total()=used
    @Synchronized fun unknown()=unknown
}
private class Logs(val dir:File):AutoCloseable {
    private val tasks=FileOutputStream(File(dir,"tasks.jsonl"),true).bufferedWriter(Charsets.UTF_8)
    private val rounds=FileOutputStream(File(dir,"rounds.jsonl"),true).bufferedWriter(Charsets.UTF_8)
    private val tools=FileOutputStream(File(dir,"tools.jsonl"),true).bufferedWriter(Charsets.UTF_8)
    @Synchronized fun task(v:JSONObject){tasks.write(v.toString());tasks.newLine();tasks.flush()}
    @Synchronized fun round(v:JSONObject){rounds.write(v.toString());rounds.newLine();rounds.flush()}
    @Synchronized fun tool(v:JSONObject){tools.write(v.toString());tools.newLine();tools.flush()}
    override fun close(){tasks.close();rounds.close();tools.close()}
}
private class StopTest:RuntimeException()
private val timer=Executors.newScheduledThreadPool(2)
private val publicToolLock=Any()
private fun runTask(row:Row,key:String,make:(URL)->HttpURLConnection,logs:Logs,budget:Budget,worker:File?,model:String,paired:Boolean){
    val begin=now();val startWall=wall();var modelRounds=0;var known=0L;var reported=0
    var budgetStop=false;val timeout=AtomicBoolean(false);var toolError=false;var highRounds=0;var aliasConflict=false
    val tools=mutableListOf<String>()
    val successfulTools=mutableSetOf<String>()
    val calculatorValues=mutableListOf<CalculatorOutcome.Value>()
    var finalVisible=""
    fun <T> local(name:String,source:String,ok:(T)->Boolean,block:()->T):T {
        val started=now();var done=false
        try{return block().also{done=ok(it);if(!done)toolError=true else successfulTools+=name;tools+=name}}
        catch(e:Exception){toolError=true;tools+=name;throw e}
        finally{logs.tool(JSONObject().put("id",row.id).put("category",row.category).put("model",model).put("round",modelRounds).put("tool",name)
            .put("source",source).put("duration_ms",duration(started)).put("ok",done))}
    }
    var committed=false;var checkAnswer:Boolean?=null;var exactFormat:Boolean?=null
    var calculatorCorrect:Boolean?=null;var answerChars=0;var status="runner_error"
    try{SmokeHost(quickJsWorker=worker).use{h->
        val config=ApiConfig(ENDPOINT,key)
        val settings=ChatSettings(baseUrl=ENDPOINT,model=model,memoryEnabled=false,contextTokens=32768,temperature=if(paired)null else 0.3)
        val thread=if(row.mode=="agent")ChatThread(id=AGENT_CHAT_ID,projectId="00000000-0000-4000-8000-000000000001",title="Synthetic",draft=row.prompt) else ChatThread(title="Synthetic",draft=row.prompt)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",row.prompt)),thread.title,true,settings,config,EFFORT,false,"",
            projectScope=thread.projectId,memoryEndpoint=if(row.mode=="agent")ENDPOINT else null,
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val alarm=timer.schedule({timeout.set(true);job.call.cancel()},TASK_SECONDS,TimeUnit.SECONDS)
        fun invoke(r:GenerationRequest,m:List<RequestMessage>,effort:String?,call:ApiCall,phase:String,info:(ApiResponseInfo)->Unit,delta:(String)->Unit):ApiUsage? {
            check(r.settings.model==model&&effort==EFFORT)
            if(!budget.allow()){budgetStop=true;throw StopTest()}
            if(modelRounds>=MAX_ROUNDS)throw StopTest()
            val trace=Round(row,++modelRounds,phase,m.filter{it.role=="system"}.sumOf{it.text.toByteArray().size},m.sumOf{it.text.toByteArray().size},model)
            val visible=StringBuilder()
            val api=OpenAiTransport{url->
                check(trace.opened==null);trace.opened=now();Metered(url,make(url),trace)
            }
            return try{
                api.streamWithInfo(r.config,model,m,effort,r.settings.temperature,call,{v->trace.info=v;info(v)},{s->
                    trace.text(s)
                    if(visible.length<8192)visible.append(s.take(8192-visible.length))
                    delta(s)
                }).also{trace.usage=it;trace.outcome=if(trace.info?.outputTruncated==true)"truncated" else "ok";finalVisible=visible.toString()}
            }catch(e:Exception){
                trace.outcome=when{timeout.get()->"timeout";e is ApiException&&e.statusCode!=null->"http_error";e is ApiException->"transport_error";else->"runner_error"};throw e
            }finally{
                val output=(trace.usage?:trace.info?.usage)?.outputTokens
                if(trace.info?.sentReasoning==EFFORT)highRounds++
                aliasConflict=aliasConflict||trace.info?.modelConflict==true||trace.info?.reportedModel?.let{it!=model&&it!="deepseek-v4.1-flash"}==true
                budget.record(output);if(output!=null){known+=output;reported++}
                logs.round(trace.json())
            }
        }
        fun denied(name:String):GenerationToolResult=local(name,"not_authorized",{!it.failed}){GenerationToolResult("Tool not authorized in this synthetic row.",failed=true)}
        try{GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,nowMillis={if(paired)PAIRED_CLOCK else wall()},localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={r,m,effort,call,info,emit->invoke(r,m,effort,call,"answer",info,emit)},
            planInfo={r,m,effort,call,info,emit->invoke(r,m,effort,call,"search_plan",info,emit)},
            calculatorAvailable={row.tools in setOf("calculator","auto")},
            modelCalculate={expression,_->local("calculator","host_bigint",{it is CalculatorOutcome.Value}){
                calc(expression).also{if(it is CalculatorOutcome.Value)calculatorValues+=it}}},
            tool={intent,call,progress->
                when(intent){
                    is DirectToolIntent.Weather->if(row.tools=="weather")local("weather","open_meteo",{it.weatherCard!=null}){
                        val x=synchronized(publicToolLock){call.check();WeatherChatTool.lookup(intent.intent,null,call,progress)}
                        GenerationToolResult(x.text,x.card,failed=x is WeatherChatResult.Unavailable,awaitingWeatherCity=x is WeatherChatResult.Clarify)
                    }else denied("weather")
                    is DirectToolIntent.Route->if(row.tools=="route")local("route","osrm_openstreetmap",{it.routeCard!=null}){
                        val x=synchronized(publicToolLock){call.check();RouteChatTool.lookup(intent.intent,call,progress)}
                        GenerationToolResult(x.text,failed=x.unavailable,routeCard=x.card)
                    }else denied("route")
                    is DirectToolIntent.Calculate->local("calculator","host_bigint",{!it.failed}){
                        val x=calc(intent.expression)
                        if(x is CalculatorOutcome.Value)calculatorValues+=x
                        GenerationToolResult(CalculatorIntent.format(intent.expression,x),failed=x is CalculatorOutcome.Error,
                            calculatorValue=(x as? CalculatorOutcome.Value)?.let{CalculatorChatValue(it.numerator,it.denominator)})
                    }
                    else->denied("other")
                }
            },
            search={q,n,call->
                local("search",if(row.tools=="search")"public_web" else "not_authorized",{it.isNotEmpty()}){
                    check(row.tools=="search");synchronized(publicToolLock){call.check();WebSearchClient.search(q,n,call,settings.webSearchProvider)}
                }
            },
            createArtifact={draft->local("artifact_"+draft.format.extension,"host_real_encoder",{it.sizeBytes>0}){
                check(row.tools=="artifact_"+draft.format.extension){"Artifact format not authorized in this synthetic row"}
                h.create(draft).also(h::materialize)
            }},
            discardArtifact={ChatArtifact.discard(h.ctx,it)},documentAccess=null))
        }finally{alarm.cancel(false)}
        val s=checkNotNull(ledger.snapshot(thread.id))
        committed=s.committed
        val last=s.thread.messages.lastOrNull{it.role=="assistant"}
        val answer=last?.text.orEmpty()
        val artifacts=last?.generatedChatArtifacts().orEmpty()
        if(row.tools=="widget"){
            val t=now()
            val input=listOf(ChatMessage("user",row.prompt))
            val expected=ChatCapabilities.shouldPresentWidget(input)
            val source=ChatCapabilities.sourceOnly(input)
            val blocks=WidgetProtocol.responseBlocks(answer,expected,source).filter{it.closed&&WidgetProtocol.isWidgetFence(it.header,it.code,expected,source)&&WidgetProtocol.renderableHtml(it.code)&&InlineWidgetMarkup.supported(it.code)}
            val safe=answer.length<=100000 && key !in answer && !Regex("sk-lch-[A-Za-z0-9._-]{20,}").containsMatchIn(answer)
            if(safe && blocks.size==1){
                val code=blocks.single().code
                File(logs.dir,row.id+".widget.txt").writeText(code)
                File(logs.dir,row.id+".html").writeText(InlineWidgetMarkup.page(code,false))
                File(logs.dir,row.id+".dark.html").writeText(InlineWidgetMarkup.page(code,true))
            }
            val prefixLeaks=if(safe) (0..answer.length step 17).count{ i ->
                val projection=StreamPresentation.parse(answer.take(i),expected,source).text
                Regex("(?i)<(?:svg|script|html|path|circle|rect|input|div)(?:[ >]|$)").containsMatchIn(projection)
            } else -1
            File(logs.dir,row.id+".projection.json").writeText(JSONObject().put("expected",expected).put("source_only",source).put("blocks",blocks.size).put("prefix_samples_with_markup",prefixLeaks).put("answer_chars",answer.length).put("safe",safe).toString())
            val valid=expected&&!source&&safe&&blocks.size==1
            tools+="widget";if(valid)successfulTools+="widget" else toolError=true
            logs.tool(JSONObject().put("id",row.id).put("category",row.category).put("model",model).put("round",modelRounds).put("tool","widget")
                .put("source","host_response_parser").put("duration_ms",duration(t)).put("ok",valid))
        }
        val texts=(listOf(answer)+artifacts.map{it.content})
        answerChars=answer.length
        val goal=row.expected.removePrefix("exact:")
        exactFormat=if(row.expected.startsWith("exact:"))answer.trim()==goal.trim()else null
        if(row.tools=="calculator"&&row.expected.startsWith("exact:")){
            val target=runCatching{BigDecimal(goal.trim())}.getOrNull()
            fun same(n:String,d:String):Boolean=target!=null&&runCatching{BigDecimal(n).compareTo(target.multiply(BigDecimal(d)))==0}.getOrDefault(false)
            calculatorCorrect=last?.calculatorValue?.let{same(it.numerator,it.denominator)}==true||calculatorValues.any{same(it.numerator,it.denominator)}
            val lastNumber=Regex("""-?\d+(?:\.\d+)?""").findAll(finalVisible).lastOrNull()?.value
            val matchingFinal=target!=null&&lastNumber?.let{runCatching{BigDecimal(it).compareTo(target)==0}.getOrDefault(false)}==true
            checkAnswer=calculatorCorrect==true&&(matchingFinal||exactFormat==true)
        }else checkAnswer=when{
            row.expected=="nonempty"->null
            row.expected.startsWith("exact:")->texts.any{it.trim()==goal.trim()}
            else->texts.any{it.contains(row.expected.removePrefix("contains:"),ignoreCase=true)}
        }
        val expectedPresent=row.expectedTool==null||row.expectedTool in successfulTools
        val answerValid=(answer.isNotBlank()||artifacts.isNotEmpty())&&answer.length<=row.maxChars&&checkAnswer!=false
        status=when{
            budgetStop->"budget_stop"
            timeout.get()->"timeout"
            modelRounds==0->"no_model"
            s.failure!=null||!committed->"generation_failed"
            highRounds!=modelRounds->"effort_mismatch"
            aliasConflict->"model_conflict"
            toolError||!expectedPresent->"tool_failed"
            !answerValid->"answer_mismatch"
            else->"ok"
        }
    }}catch(_:Exception){status=if(budgetStop)"budget_stop"else if(timeout.get())"timeout"else "runner_error"}
    val record=JSONObject().put("id",row.id).put("category",row.category).put("mode",row.mode).put("model",model).put("tools",row.tools).put("actual_selected_rounds",highRounds).put("model_alias_conflict",aliasConflict)
        .put("started_ms",startWall).put("end_ms",wall()).put("total_ms",duration(begin)).put("round_count",modelRounds)
        .put("tool_count",tools.size).put("committed",committed).put("status",status).nullable("answer_check",checkAnswer)
        .put("answer_chars",answerChars).put("expected_tool_present",row.expectedTool==null||row.expectedTool in successfulTools)
        .nullable("answer_exact_format",exactFormat).nullable("calculator_value_correct",calculatorCorrect)
        .put("known_output_tokens",known).put("reported_usage_rounds",reported)
    logs.task(record);println("TASK model=$model id=${row.id} category=${row.category} mode=${row.mode} status=$status duration_ms=${record.getDouble("total_ms").toLong()} rounds=$modelRounds known_output=$known")
}
private fun readRecords(file:File)=if(file.isFile)file.readLines().filter{it.isNotBlank()}.map(::JSONObject)else emptyList()
fun main(args:Array<String>){
    require(args.size>=3){"Usage: GateVisualRunnerKt <dataset.jsonl> <new-or-resumable-output-dir> [workers=2] [host-qjs-worker] [--model=<allowed-id>] [--paired16] [--preflight]"}
    val datasetFile=File(args[0])
    val hash=sha(datasetFile.readBytes())
    check(hash==FROZEN_DATASET_SHA){"Unexpected dataset"}
    val allRows=dataset(datasetFile)
    EFFORT=args[2]; require(EFFORT=="high"){"Visual gate requires high"}
    val opts=args.drop(3)
    val flags=opts.filter{it.startsWith("--")}
    val positional=opts.filterNot{it.startsWith("--")}
    require(positional.size<=2)
    val models=flags.filter{it.startsWith("--model=")}
    require(models.size<=1&&flags.distinct().size==flags.size&&flags.all{it.startsWith("--model=")||it in setOf("--paired16","--preflight")})
    val model=models.singleOrNull()?.substringAfter('=')?:DEFAULT_MODEL
    require(model==DEFAULT_MODEL){"Visual gate requires fixed DeepSeek model"}
    val paired=true
    val rows=allRows.filter{it.id in setOf("V02","V03")}
    check(rows.map{it.id}==listOf("V02","V03"))
    val output=File(args[1]).canonicalFile
    require(output.parentFile == File(requireNotNull(System.getProperty("spark.qa.root"))).canonicalFile && !output.exists())
    val workers=positional.firstOrNull()?.toInt()?:2;require(workers in 1..2)
    val worker=positional.getOrNull(1)?.let(::File);require(worker==null||worker.canExecute())
    val meta=JSONObject().put("model",model).put("effort",EFFORT).put("dataset_sha256",hash)
        .put("dataset_tasks",allRows.size).put("planned_tasks",rows.size).put("selected_ids",org.json.JSONArray(rows.map{it.id}))
        .put("gate_id_map",JSONObject().put("V02","V01").put("V03","V02"))
        .put("matched_visual_tasks",paired).nullable("frozen_clock_ms",PAIRED_CLOCK.takeIf{paired})
        .nullable("temperature",0.3.takeUnless{paired})
    if("--preflight" in flags){
        println("PREFLIGHT "+meta)
        return
    }
    output.mkdirs();require(output.isDirectory)
    val metaFile=File(output,"run-config.json")
    val tasksFile=File(output,"tasks.jsonl");val roundsFile=File(output,"rounds.jsonl")
    if(metaFile.isFile)check(JSONObject(metaFile.readText()).toString()==meta.toString()){"Output belongs to a different model or selection"}
    else{
        check(!tasksFile.exists()&&!roundsFile.exists()&&!File(output,"tools.jsonl").exists())
        metaFile.writeText(meta.toString(2))
    }
    val oldTasks=readRecords(tasksFile);val oldRounds=readRecords(roundsFile)
    val done=oldTasks.map{it.getString("id")}.toSet()
    val previousStarted=oldRounds.map{it.getString("id")}.toSet()-done
    check((done+previousStarted).all{a->rows.any{r->r.id==a}})
    val budget=Budget(oldRounds.sumOf{it.optLong("output_tokens",0).coerceAtLeast(0)})
    val key=readln().trim().also{require(it.isNotBlank())}
    check(rows.none{key in it.prompt})
    val make=configureConnection()
    val pending=rows.filter{it.id !in done&&it.id !in previousStarted}
    val index=AtomicInteger(0)
    val pool=Executors.newFixedThreadPool(workers)
    Logs(output).use{logs->
        for(id in previousStarted){
            val r=rows.single{it.id==id}
            logs.task(JSONObject().put("id",id).put("category",r.category).put("mode",r.mode).put("model",model).put("tools",r.tools)
                .put("status","interrupted_previous_run").put("round_count",oldRounds.count{it.getString("id")==id})
                .put("committed",false).put("answer_check",JSONObject.NULL).put("tool_count",0))
        }
        val futures=(1..workers).map{pool.submit{
            while(budget.allow()){
                val i=index.getAndIncrement();if(i>=pending.size)break
                runTask(pending[i],key,make,logs,budget,worker,model,paired)
            }
        }}
        futures.forEach{it.get()}
    }
    pool.shutdown();timer.shutdown()
    val allTasks=readRecords(tasksFile);val allRounds=readRecords(roundsFile)
    val summary=JSONObject().put("dataset_tasks",allRows.size).put("planned_tasks",rows.size)
        .put("model",model).put("effort",EFFORT).put("recorded_tasks",allTasks.size).put("rounds",allRounds.size)
        .put("actual_selected_rounds",allRounds.count{it.optString("sent_effort")==EFFORT})
        .put("correct_checked",allTasks.count{it.opt("answer_check")==true})
        .put("known_output_tokens",budget.total()).put("token_cap",MAX_OUTPUT_TOKENS).put("stopped_by_token_guard",!budget.allow())
        .put("unknown_usage_rounds",allRounds.count{it.isNull("output_tokens")})
        .put("workers",workers).put("max_rounds_per_task",MAX_ROUNDS).put("task_timeout_sec",TASK_SECONDS)
        .put("statuses",JSONObject(allTasks.groupingBy{it.optString("status")}.eachCount()))
        .put("not_started",rows.size-allTasks.size)
    File(output,"summary.json").writeText(summary.toString(2))
    println("SUMMARY "+summary)
}
