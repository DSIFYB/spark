package dev.lumen.chat

import java.io.File
import java.io.FileOutputStream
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
private const val MODEL="deepseek-v4.1-flash-1214"
private const val EFFORT="high"
private const val MAX_ROUNDS=3
private const val MAX_OUTPUT_TOKENS=250_000L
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
    check(rows.size==100&&rows.map{it.id}.distinct().size==100&&rows.map{it.prompt}.distinct().size==100)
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
private class Round(val row:Row,val index:Int,val phase:String,val systemBytes:Int,val promptBytes:Int){
    val start=now();val started=wall()
    var opened:Long?=null;var headers:Long?=null;var firstRaw:Long?=null;var firstFrame:Long?=null
    var lastRaw:Long?=null;var firstText:Long?=null;var status:Int?=null
    var bytes=0;var chars=0;var info:ApiResponseInfo?=null;var usage:ApiUsage?=null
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
        return JSONObject().put("id",row.id).put("category",row.category).put("mode",row.mode).put("round",index).put("phase",phase)
            .put("started_ms",started).put("total_ms",duration(start,end))
            .nullable("header_ms",headers?.let{duration(start,it)}).nullable("first_raw_ms",firstRaw?.let{duration(start,it)})
        .nullable("first_frame_ms",firstFrame?.let{duration(start,it)}).nullable("first_data_line_ms",firstFrame?.let{duration(start,it)}).nullable("first_text_ms",firstText?.let{duration(start,it)})
            .put("request_bytes",bytes).put("system_bytes",systemBytes).put("prompt_bytes",promptBytes)
            .nullable("sent_effort",x?.sentReasoning?.takeIf{it in setOf("none","minimal","low","medium","high","xhigh","max","ultra")})
            .nullable("reported_effort",x?.reportedReasoning?.takeIf{it in setOf("none","minimal","low","medium","high","xhigh","max","ultra")})
            .put("reported_model_present",x?.reportedModel!=null).put("alias_equals_requested",x?.reportedModel==MODEL)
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
        override fun write(b:Int){out.write(b);t.bytes++}
        override fun write(b:ByteArray,off:Int,len:Int){out.write(b,off,len);t.bytes+=len}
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
private fun runTask(row:Row,key:String,make:(URL)->HttpURLConnection,logs:Logs,budget:Budget,worker:File?){
    val begin=now();val startWall=wall();var modelRounds=0;var known=0L;var reported=0
    var budgetStop=false;val timeout=AtomicBoolean(false);var toolError=false;var highRounds=0
    val tools=mutableListOf<String>()
    val successfulTools=mutableSetOf<String>()
    val calculatorValues=mutableListOf<CalculatorOutcome.Value>()
    var finalVisible=""
    fun <T> local(name:String,source:String,ok:(T)->Boolean,block:()->T):T {
        val started=now();var done=false
        try{return block().also{done=ok(it);if(!done)toolError=true else successfulTools+=name;tools+=name}}
        catch(e:Exception){toolError=true;tools+=name;throw e}
        finally{logs.tool(JSONObject().put("id",row.id).put("category",row.category).put("round",modelRounds).put("tool",name)
            .put("source",source).put("duration_ms",duration(started)).put("ok",done))}
    }
    var committed=false;var checkAnswer:Boolean?=null;var exactFormat:Boolean?=null
    var calculatorCorrect:Boolean?=null;var answerChars=0;var status="runner_error"
    try{SmokeHost(quickJsWorker=worker).use{h->
        val config=ApiConfig(ENDPOINT,key)
        val settings=ChatSettings(baseUrl=ENDPOINT,model=MODEL,memoryEnabled=false,contextTokens=32768,temperature=0.3)
        val thread=if(row.mode=="agent")ChatThread(id=AGENT_CHAT_ID,projectId="00000000-0000-4000-8000-000000000001",title="Synthetic",draft=row.prompt) else ChatThread(title="Synthetic",draft=row.prompt)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",row.prompt)),thread.title,true,settings,config,EFFORT,false,"",
            projectScope=thread.projectId,memoryEndpoint=if(row.mode=="agent")ENDPOINT else null,
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val alarm=timer.schedule({timeout.set(true);job.call.cancel()},TASK_SECONDS,TimeUnit.SECONDS)
        fun invoke(r:GenerationRequest,m:List<RequestMessage>,effort:String?,call:ApiCall,phase:String,info:(ApiResponseInfo)->Unit,delta:(String)->Unit):ApiUsage? {
            check(r.settings.model==MODEL&&effort==EFFORT)
            if(!budget.allow()){budgetStop=true;throw StopTest()}
            if(modelRounds>=MAX_ROUNDS)throw StopTest()
            val trace=Round(row,++modelRounds,phase,m.filter{it.role=="system"}.sumOf{it.text.toByteArray().size},m.sumOf{it.text.toByteArray().size})
            val visible=StringBuilder()
            val api=OpenAiTransport{url->
                check(trace.opened==null);trace.opened=now();Metered(url,make(url),trace)
            }
            return try{
                api.streamWithInfo(r.config,MODEL,m,effort,r.settings.temperature,call,{v->trace.info=v;info(v)},{s->
                    trace.text(s)
                    if(visible.length<8192)visible.append(s.take(8192-visible.length))
                    delta(s)
                }).also{trace.usage=it;trace.outcome=if(trace.info?.outputTruncated==true)"truncated" else "ok";finalVisible=visible.toString()}
            }catch(e:Exception){
                trace.outcome=when{timeout.get()->"timeout";e is ApiException&&e.statusCode!=null->"http_error";e is ApiException->"transport_error";else->"runner_error"};throw e
            }finally{
                val output=(trace.usage?:trace.info?.usage)?.outputTokens
                if(trace.info?.sentReasoning==EFFORT)highRounds++
                budget.record(output);if(output!=null){known+=output;reported++}
                logs.round(trace.json())
            }
        }
        fun denied(name:String):GenerationToolResult=local(name,"not_authorized",{!it.failed}){GenerationToolResult("Tool not authorized in this synthetic row.",failed=true)}
        try{GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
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
            createArtifact={draft->local("artifact_"+draft.format.extension,"host_real_encoder",{it.sizeBytes>0}){h.create(draft).also(h::materialize)}},
            discardArtifact={ChatArtifact.discard(h.ctx,it)},documentAccess=null))
        }finally{alarm.cancel(false)}
        val s=checkNotNull(ledger.snapshot(thread.id))
        committed=s.committed
        val last=s.thread.messages.lastOrNull{it.role=="assistant"}
        val answer=last?.text.orEmpty()
        val artifacts=last?.generatedChatArtifacts().orEmpty()
        if(row.tools=="widget"){
            val t=now()
            val valid=runCatching{WidgetProtocol.responseBlocks(answer,true).isNotEmpty()}.getOrDefault(false)
            tools+="widget";if(valid)successfulTools+="widget" else toolError=true
            logs.tool(JSONObject().put("id",row.id).put("category",row.category).put("round",modelRounds).put("tool","widget")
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
            toolError||!expectedPresent->"tool_failed"
            !answerValid->"answer_mismatch"
            else->"ok"
        }
    }}catch(_:Exception){status=if(budgetStop)"budget_stop"else if(timeout.get())"timeout"else "runner_error"}
    val record=JSONObject().put("id",row.id).put("category",row.category).put("mode",row.mode).put("tools",row.tools)
        .put("started_ms",startWall).put("end_ms",wall()).put("total_ms",duration(begin)).put("round_count",modelRounds)
        .put("tool_count",tools.size).put("committed",committed).put("status",status).nullable("answer_check",checkAnswer)
        .put("answer_chars",answerChars).put("expected_tool_present",row.expectedTool==null||row.expectedTool in successfulTools)
        .nullable("answer_exact_format",exactFormat).nullable("calculator_value_correct",calculatorCorrect)
        .put("known_output_tokens",known).put("reported_usage_rounds",reported)
    logs.task(record);println("TASK id=${row.id} category=${row.category} mode=${row.mode} status=$status duration_ms=${record.getDouble("total_ms").toLong()} rounds=$modelRounds known_output=$known")
}
private fun readRecords(file:File)=if(file.isFile)file.readLines().filter{it.isNotBlank()}.map(::JSONObject)else emptyList()
fun main(args:Array<String>){
    require(args.size in 2..4){"Usage: High100RunnerKt <dataset.jsonl> <new-or-resumable-output-dir> [workers=2] [host-qjs-worker]"}
    val rows=dataset(File(args[0]))
    val output=File(args[1]).canonicalFile
    require(output.path.startsWith("/tmp/")||output.path.contains("/spark_micro/qa/"))
    val workers=args.getOrNull(2)?.toInt()?:2;require(workers in 1..2)
    val worker=args.getOrNull(3)?.let(::File);require(worker==null||worker.canExecute())
    output.mkdirs();require(output.isDirectory)
    val tasksFile=File(output,"tasks.jsonl");val roundsFile=File(output,"rounds.jsonl")
    val oldTasks=readRecords(tasksFile);val oldRounds=readRecords(roundsFile)
    val done=oldTasks.map{it.getString("id")}.toSet()
    val previousStarted=oldRounds.map{it.getString("id")}.toSet()-done
    check((done+previousStarted).all{a->rows.any{r->r.id==a}})
    val budget=Budget(oldRounds.sumOf{it.optLong("output_tokens",0).coerceAtLeast(0)})
    // The operator owns the key; read it only after dataset/output preflight.
    val key=readln().trim().also{require(it.isNotBlank())}
    check(rows.none{key in it.prompt})
    val make=configureConnection()
    val pending=rows.filter{it.id !in done&&it.id !in previousStarted}
    val index=AtomicInteger(0)
    val pool=Executors.newFixedThreadPool(workers)
    Logs(output).use{logs->
        // Never silently retry a prior partial/possibly billed row.
        for(id in previousStarted){
            val r=rows.single{it.id==id}
            logs.task(JSONObject().put("id",id).put("category",r.category).put("mode",r.mode).put("tools",r.tools)
                .put("status","interrupted_previous_run").put("round_count",oldRounds.count{it.getString("id")==id})
                .put("committed",false).put("answer_check",JSONObject.NULL).put("tool_count",0))
        }
        val futures=(1..workers).map{pool.submit{
            while(budget.allow()){
                val i=index.getAndIncrement();if(i>=pending.size)break
                runTask(pending[i],key,make,logs,budget,worker)
            }
        }}
        futures.forEach{it.get()}
    }
    pool.shutdown();timer.shutdown()
    val allTasks=readRecords(tasksFile);val allRounds=readRecords(roundsFile)
    val summary=JSONObject().put("dataset_tasks",100).put("recorded_tasks",allTasks.size).put("rounds",allRounds.size)
        .put("known_output_tokens",budget.total()).put("token_cap",MAX_OUTPUT_TOKENS).put("stopped_by_token_guard",!budget.allow())
        .put("unknown_usage_rounds",allRounds.count{it.isNull("output_tokens")})
        .put("workers",workers).put("max_rounds_per_task",MAX_ROUNDS).put("task_timeout_sec",TASK_SECONDS)
        .put("statuses",JSONObject(allTasks.groupingBy{it.optString("status")}.eachCount()))
        .put("not_started",100-allTasks.size)
    File(output,"summary.json").writeText(summary.toString(2))
    println("SUMMARY "+summary)
}
