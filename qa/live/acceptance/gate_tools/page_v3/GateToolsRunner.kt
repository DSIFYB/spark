package dev.lumen.chat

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
private val PAIRED_IDS=listOf("T01","T02","T03","T04","T05")
private val PAIRED_CLOCK=Instant.parse("2026-12-25T18:00:00Z").toEpochMilli()
private const val FROZEN_DATASET_SHA="dd75032011237b9dac146e874a271031b6f02d923faa968af0da00fc067d004d"
private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
private const val EFFORT="high"
private const val MAX_ROUNDS=3
private const val MAX_OUTPUT_TOKENS=16_000L
private const val TASK_SECONDS=180L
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
    check(rows.size==5&&rows.map{it.id}.distinct().size==5&&rows.map{it.prompt}.distinct().size==5)
    for(r in rows){
        check(r.id.matches(Regex("[A-Za-z0-9_-]{1,48}"))&&r.category.matches(Regex("[A-Za-z0-9_-]{1,48}")))
        check(r.mode in setOf("chat","agent")&&r.tools in setOf("none","auto","calculator","weather","route","search","artifact_csv","artifact_docx","artifact_md","artifact_html","widget"))
        check(r.expected=="card"||r.expected.startsWith("exact:"))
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
    @Synchronized fun audit(v:JSONObject){File(dir,"public-evidence.jsonl").appendText(v.toString()+"\n",Charsets.UTF_8)}
    @Synchronized fun page(v:JSONObject){File(dir,"page-receipts.jsonl").appendText(v.toString()+"\n",Charsets.UTF_8)}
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
    val actualSources=mutableListOf<WebSource>()
    val actualPages=mutableListOf<GateOracle.PageReceipt>()
    var pageAttempts=0
    var pageEvidence:Boolean?=null
    var searched=false
    var actualWeather:WeatherChatCard?=null
    var weatherText:String?=null
    var actualRoute:RouteChatCard?=null
    var routeText:String?=null
    var evidenceBound:Boolean?=null
    var evidenceFact:Boolean?=null
    var exactToolReceipt:Boolean?=null
    var exactProviderFinal:Boolean?=null
    var allRoundsClean=true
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
            // Only exact outgoing local tool-result message with real bounded page
            // body proves transmission. Any failed model round still fails gate.
            for(i in actualPages.indices){
                val receipt=actualPages[i]
                if(!receipt.delivered&&m.any{GateOracle.outgoingPageEvidence(it,receipt,actualSources)})
                    actualPages[i]=receipt.copy(delivered=true)
            }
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
                allRoundsClean=allRoundsClean&&trace.outcome=="ok"&&(trace.status?:0) in 200..299
                budget.record(output);if(output!=null){known+=output;reported++}
                logs.round(trace.json())
            }
        }
        fun denied(name:String):GenerationToolResult=local(name,"not_authorized",{!it.failed}){GenerationToolResult("Tool not authorized in this synthetic row.",failed=true)}
        try{GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,nowMillis={wall()},localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={r,m,effort,call,info,emit->invoke(r,m,effort,call,"answer",info,emit)},
            planInfo={r,m,effort,call,info,emit->invoke(r,m,effort,call,"search_plan",info,emit)},
            calculatorAvailable={row.tools in setOf("calculator","auto")},
            modelCalculate={expression,_->local("calculator","host_bigint",{it is CalculatorOutcome.Value}){
                calc(expression).also{if(it is CalculatorOutcome.Value)calculatorValues+=it}}},
            tool={intent,call,progress->
                when(intent){
                    is DirectToolIntent.Weather->if(row.tools=="weather")local("weather","open_meteo",{it.weatherCard!=null}){
                        val x=synchronized(publicToolLock){call.check();WeatherChatTool.lookup(intent.intent,null,call,progress)}
                        actualWeather=x.card;weatherText=x.text
                        GenerationToolResult(x.text,x.card,failed=x is WeatherChatResult.Unavailable,awaitingWeatherCity=x is WeatherChatResult.Clarify)
                    }else denied("weather")
                    is DirectToolIntent.Route->if(row.tools=="route")local("route","osrm_openstreetmap",{it.routeCard!=null}){
                        val x=synchronized(publicToolLock){call.check();RouteChatTool.lookup(intent.intent,call,progress)}
                        actualRoute=x.card;routeText=x.text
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
                    check(row.tools=="search")
                    searched=true
                    synchronized(publicToolLock){call.check();WebSearchClient.search(q,n,call,settings.webSearchProvider)}.also{actualSources+=it}
                }
            },
            readPage=if(row.tools=="search"&&row.id in setOf("T01","T02")){ url,readerKey,call->
                local("read_page","public_page_reader",{it.text.isNotBlank()}){
                    check(++pageAttempts==1&&readerKey==key&&PublicPageReader.canonical(url,key)==url)
                    check(actualSources.any{PublicPageReader.canonical(it.url,key)==url}){"Page URL is not from this query's actual results"}
                    val page=synchronized(publicToolLock){call.check();PublicPageReader.read(url,readerKey,call)}
                    val receipt=GateOracle.PageReceipt(url,page)
                    check(GateOracle.pageAuthorized(receipt,actualSources))
                    actualPages+=receipt
                    page
                }
            }else null,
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
        answerChars=answer.length
        val goal=row.expected.removePrefix("exact:")
        when(row.tools){
            "search"->{
                val score=GateOracle.search(row.id,goal,last,actualSources,actualPages)
                GateOracle.audit(row.id,last,actualSources,key,actualPages)?.let(logs::audit)
                pageEvidence=score.pageEvidence
                exactFormat=score.exact;evidenceBound=score.bound;evidenceFact=score.evidence
                checkAnswer=searched&&score.pass
            }
            "calculator"->{
                val value=last?.calculatorValue
                val target=BigDecimal(goal)
                fun same(n:String,d:String):Boolean=runCatching{BigDecimal(n).compareTo(target.multiply(BigDecimal(d)))==0}.getOrDefault(false)
                calculatorCorrect=value!=null&&same(value.numerator,value.denominator)&&calculatorValues.any{same(it.numerator,it.denominator)}
                exactProviderFinal=finalVisible.trim()==goal
                exactFormat=answer.trim()==goal
                checkAnswer=calculatorCorrect==true&&exactFormat==true
            }
            "weather"->{exactToolReceipt=GateOracle.weather(last,actualWeather,weatherText);checkAnswer=exactToolReceipt}
            "route"->{exactToolReceipt=GateOracle.route(last,actualRoute,routeText);checkAnswer=exactToolReceipt}
            else->error("Unsupported scenario")
        }
        val expectedPresent=row.expectedTool==null||row.expectedTool in successfulTools
        val answerValid=(answer.isNotBlank()||artifacts.isNotEmpty())&&answer.length<=row.maxChars&&checkAnswer==true
        status=when{
            budgetStop->"budget_stop"
            timeout.get()->"timeout"
            modelRounds==0->"no_model"
            s.failure!=null||!committed->"generation_failed"
            highRounds!=modelRounds->"effort_mismatch"
            aliasConflict->"model_conflict"
            !allRoundsClean->"round_failed"
            toolError||!expectedPresent->"tool_failed"
            !answerValid->"answer_mismatch"
            else->"ok"
        }
    }}catch(_:Exception){status=if(budgetStop)"budget_stop"else if(timeout.get())"timeout"else "runner_error"}
    for(receipt in actualPages){
        // No raw page, query, credentials, URL parameters or arbitrary model
        // text in logs; public cited excerpt is handled by the bounded oracle.
        logs.page(JSONObject().put("id",row.id).put("tool","read_page")
            .put("requested_url_sha256",sha(receipt.requestedUrl.toByteArray(Charsets.UTF_8)))
            .put("actual_url_sha256",sha(receipt.page.url.toByteArray(Charsets.UTF_8)))
            .put("source_id",WebCitationEvidence.id(receipt.source))
            .put("text_chars",receipt.page.text.length)
            .put("text_sha256",sha(receipt.page.text.toByteArray(Charsets.UTF_8)))
            .put("limited",receipt.page.limited).put("delivered",receipt.delivered)
            .put("fact_pattern_match",GateOracle.fact(row.id,receipt.source)))
    }
    val record=JSONObject().put("id",row.id).put("category",row.category).put("mode",row.mode).put("model",model).put("tools",row.tools).put("actual_high_rounds",highRounds).put("model_alias_conflict",aliasConflict)
        .put("started_ms",startWall).put("end_ms",wall()).put("total_ms",duration(begin)).put("round_count",modelRounds)
        .put("tool_count",tools.size).put("committed",committed).put("status",status).nullable("answer_check",checkAnswer)
        .put("answer_chars",answerChars).put("expected_tool_present",row.expectedTool==null||row.expectedTool in successfulTools)
        .nullable("answer_exact_format",exactFormat).nullable("calculator_value_correct",calculatorCorrect)
        .nullable("bound_evidence",evidenceBound).nullable("official_fact_match",evidenceFact).nullable("exact_tool_receipt",exactToolReceipt).nullable("exact_provider_final",exactProviderFinal)
        .put("all_rounds_clean",allRoundsClean).put("page_attempts",pageAttempts).nullable("actual_page_evidence",pageEvidence)
        .put("known_output_tokens",known).put("reported_usage_rounds",reported)
    logs.task(record);println("TASK model=$model id=${row.id} category=${row.category} mode=${row.mode} status=$status duration_ms=${record.getDouble("total_ms").toLong()} rounds=$modelRounds known_output=$known")
}
private fun readRecords(file:File)=if(file.isFile)file.readLines().filter{it.isNotBlank()}.map(::JSONObject)else emptyList()
fun main(args:Array<String>){
    require(args.size>=2){"Usage: GateToolsRunnerKt <dataset.jsonl> <new-or-resumable-output-dir> [workers=2] [host-qjs-worker] [--model=<allowed-id>] [--paired16] [--preflight]"}
    val datasetFile=File(args[0])
    val hash=sha(datasetFile.readBytes())
    check(hash==FROZEN_DATASET_SHA){"Unexpected dataset"}
    val allRows=dataset(datasetFile)
    val opts=args.drop(2)
    val flags=opts.filter{it.startsWith("--")}
    val positional=opts.filterNot{it.startsWith("--")}
    require(positional.size<=2)
    val models=flags.filter{it.startsWith("--model=")}
    require(models.size<=1&&flags.distinct().size==flags.size&&flags.all{it.startsWith("--model=")||it in setOf("--paired16","--preflight")})
    val model=models.singleOrNull()?.substringAfter('=')?:DEFAULT_MODEL
    require(model in ALLOWED_MODELS)
    val paired=true
    val rows=if(paired)PAIRED_IDS.map{id->allRows.single{it.id==id}} else allRows
    check(rows.size==5)
    val output=File(args[1]).canonicalFile
    require(output.parentFile == File(requireNotNull(System.getProperty("spark.qa.root"))).canonicalFile && !output.exists())
    val workers=positional.firstOrNull()?.toInt()?:1;require(workers==1)
    val worker=positional.getOrNull(1)?.let(::File);require(worker==null||worker.canExecute())
    val meta=JSONObject().put("model",model).put("effort",EFFORT).put("dataset_sha256",hash)
        .put("dataset_tasks",allRows.size).put("planned_tasks",rows.size).put("selected_ids",org.json.JSONArray(rows.map{it.id}))
        .put("strict_gate",true).put("oracle_version","v5-ordinal-page-evidence").put("page_reader_enabled_ids",org.json.JSONArray(listOf("T01","T02"))).nullable("frozen_clock_ms",null)
        .nullable("temperature",0.3.takeUnless{paired})
    if("--preflight" in flags){
        GateOracle.preflight();println("PASS previous strict oracles and actual page evidence/binding negatives");println("PREFLIGHT "+meta)
        return
    }
    output.mkdirs();require(output.isDirectory)
    val metaFile=File(output,"run-config.json")
    val tasksFile=File(output,"tasks.jsonl");val roundsFile=File(output,"rounds.jsonl")
    if(metaFile.isFile)error("Choose a fresh output directory: no reruns")
    else{
        check(!tasksFile.exists()&&!roundsFile.exists()&&!File(output,"tools.jsonl").exists()&&!File(output,"page-receipts.jsonl").exists()&&!File(output,"public-evidence.jsonl").exists())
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
        .put("actual_high_rounds",allRounds.count{it.optString("sent_effort")==EFFORT})
        .put("correct_checked",allTasks.count{it.opt("answer_check")==true})
        .put("known_output_tokens",budget.total()).put("token_cap",MAX_OUTPUT_TOKENS).put("stopped_by_token_guard",!budget.allow())
        .put("unknown_usage_rounds",allRounds.count{it.isNull("output_tokens")})
        .put("workers",workers).put("max_rounds_per_task",MAX_ROUNDS).put("task_timeout_sec",TASK_SECONDS)
        .put("statuses",JSONObject(allTasks.groupingBy{it.optString("status")}.eachCount()))
        .put("not_started",rows.size-allTasks.size)
    File(output,"summary.json").writeText(summary.toString(2))
    println("SUMMARY "+summary)
}
