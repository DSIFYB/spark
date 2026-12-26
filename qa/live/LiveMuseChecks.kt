package dev.lumen.chat

import java.net.HttpURLConnection
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.URI
import java.time.ZoneId
import javax.net.ssl.HttpsURLConnection
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.SSLContext
import java.io.File

private const val ENDPOINT="https://lachuga.shop/api/llm/v1"
private const val DEFAULT_MODEL="muse-ember"
private val TEST_MODELS=setOf(DEFAULT_MODEL,"deepseek-v4.1-flash-1214","kimi-k3.2-flash","gpt-6.2-sol","gpt-6.3-astra")
private fun transport():OpenAiTransport {
    val proxyUri=System.getenv("HTTPS_PROXY")?.takeIf{it.isNotBlank()}?.let(URI::create)
    val proxy=proxyUri?.let{Proxy(Proxy.Type.HTTP,InetSocketAddress(it.host,it.port))}?:Proxy.NO_PROXY
    val cert=System.getenv("CODEX_PROXY_CERT")?.let(::File)?.takeIf{it.isFile}
    val factory=cert?.let {
        val store=KeyStore.getInstance(KeyStore.getDefaultType());store.load(null,null)
        it.inputStream().use{input->CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed{i,c->store.setCertificateEntry("proxy-$i",c)}}
        val manager=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());manager.init(store)
        SSLContext.getInstance("TLS").apply{init(null,manager.trustManagers,null)}.socketFactory
    }
    if(proxyUri!=null){System.setProperty("https.proxyHost",proxyUri.host);System.setProperty("https.proxyPort",proxyUri.port.toString())}
    if(factory!=null)HttpsURLConnection.setDefaultSSLSocketFactory(factory)
    return OpenAiTransport{url->
        check(url.protocol=="https"&&url.host=="lachuga.shop"&&url.path in listOf("/api/llm/v1/models","/api/llm/v1/chat/completions"))
        (url.openConnection(proxy) as HttpsURLConnection).apply{if(factory!=null)sslSocketFactory=factory}
    }
}
private fun seconds(start:Long)=((System.nanoTime()-start)/1_000_000)/1000.0
fun main(args:Array<String>){
    // Read credential from stdin, never args, environment, disk, or test output.
    val MODEL=args.firstOrNull{it.startsWith("--model=")}?.substringAfter("=")?:DEFAULT_MODEL
    require(MODEL in TEST_MODELS)
    val config=ApiConfig(ENDPOINT,readln().trim())
    val api=transport()
    // Explicit QA-only use of the already verified Muse model when the catalog is intermittently unavailable.
    val known="--known-muse-fallback" in args||"--known-fallback" in args
    require("--known-muse-fallback" !in args||MODEL==DEFAULT_MODEL)
    val model=if(known){println("CATALOG skipped=true model=$MODEL source=prior_verified_fallback");null}else{
        val catalog=try{api.listModels(config)}catch(e:Exception){println("CATALOG failed type=${e.javaClass.simpleName} status=${(e as? ApiException)?.statusCode}");return}
        catalog.singleOrNull{it.id==MODEL}?:error("Selected test model missing from catalog")
    }
    if(model!=null)println("CATALOG model=$MODEL declared_native=${model.supportsTools} declared_efforts=${model.reasoningEfforts} context=${model.contextWindow}")
    val useNative=model?.supportsTools==true
    val scenario=args.firstOrNull()?:"plain"
    val user=when(scenario){
        "plain"->"Ответь ровно одной короткой фразой: почему небо голубое?"
        "calc"->"Используй калькулятор для 987654321 * 123456789. Ответь только вычисленным целым числом."
        "native"->"Используй калькулятор для 987654321 * 123456789. Ответь только вычисленным целым числом."
        "weather"->"Какая сейчас погода в Москве, Россия? Используй реальный инструмент прогноза и покажи карточку."
        "route"->"Построй автомобильный маршрут из Москвы, Россия, в Тулу, Россия; укажи расстояние и время."
        "search"->"Найди свежую информацию об обновлении проекта Android Developers в декабре 2026 года; используй веб-поиск и укажи источники."
        "page","page-proxy"->"Прочитай публичную страницу https://example.com/ и кратко объясни её содержание."
        "widget-table"->"Кратко объясни площадь круга. Дай LaTeX формулу и Markdown-таблицу для радиусов 1, 2, 3, затем один компактный интерактивный HTML-виджет с ползунком, который меняет SVG-окружность. После виджета одно предложение. HTML до 1000 символов."
        "widget"->"Создай маленький интерактивный HTML-виджет: ползунок радиуса изменяет SVG-окружность. До виджета одна строка с формулой площади LaTeX, после виджета две строки вывода. Код HTML до 1000 символов."
        "agent-plain"->"Объясни одной фразой, почему небо голубое."
        "agent-calc"->"Используй калькулятор для 987654321 * 123456789. Ответь вычисленным целым числом."
        "agent-weather"->"Какая сейчас погода в Москве, Россия? Используй реальный прогноз и покажи карточку."
        "agent-search"->"Найди свежую информацию о проекте Android Developers в декабре 2026 года; используй веб-поиск и укажи источники."
        else->error("Unknown scenario")
    }
    val native=if(scenario=="native")true else useNative
    val settings=ChatSettings(baseUrl=ENDPOINT,model=MODEL,memoryEnabled=false,contextTokens=32768,temperature=0.3)
    val agent=scenario.startsWith("agent-")||scenario in setOf("page","page-proxy")
    val thread=if(agent)ChatThread(id=AGENT_CHAT_ID,title="Agent QA",projectId="00000000-0000-4000-8000-000000000001",draft=user) else ChatThread(title="Synthetic live test",draft=user)
    val request=GenerationRequest(thread,listOf(ChatMessage("user",user)),thread.title,true,settings,config,null,false,"",projectScope=thread.projectId,memoryEndpoint=if(agent)ENDPOINT else null,modelDirectedTools=true,supportsNativeTools=native)
    val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(request));check(ledger.claim(job.id)===job)
    var tools=0;var calcSuccess=0;var calls=0;var errors=0;var weatherAttempts=0;var routeAttempts=0;var searches=0;var pages=0;var saved:ChatThread?=null
    fun round(m:List<RequestMessage>,body:(onInfo:(ApiResponseInfo)->Unit,onDelta:(String)->Unit)->ApiUsage?,info:(ApiResponseInfo)->Unit,delta:(String)->Unit):ApiUsage?{
        val round=++calls;check(round<=3);val start=System.nanoTime();var first:Double?=null;var chunks=0;var chars=0;var finalInfo=ApiResponseInfo();val raw=StringBuilder()
        println("ROUND_START scenario=$scenario round=$round native=$native message_count=${m.size} system_bytes=${m.filter{it.role=="system"}.sumOf{it.text.toByteArray().size}}")
        try{
            val usage=body({v->finalInfo=v;info(v)},{v->if(first==null)first=seconds(start);chunks++;chars+=v.length;if(raw.length<64000)raw.append(v);delta(v)})
            println("ROUND_END scenario=$scenario round=$round seconds=${seconds(start)} first_text_s=$first chunks=$chunks chars=$chars input=${usage?.inputTokens} output=${usage?.outputTokens} reasoning_observed=${finalInfo.reasoningObserved} model_conflict=${finalInfo.modelConflict} truncated=${finalInfo.outputTruncated}")
            if(scenario!="plain"&&scenario!="agent-plain")File("/tmp/spark-live-${scenario}-round-${round}.txt").writeText(raw.toString().replace(config.apiKey,"<redacted>"))
            return usage
        }catch(e:Exception){errors++;println("ROUND_ERROR scenario=$scenario round=$round seconds=${seconds(start)} type=${e.javaClass.simpleName} status=${(e as? ApiException)?.statusCode} first_text_s=$first");throw e}
    }
    GenerationRunner.run(ledger,job,GenerationBackend(save={saved=it},readImage={error("No image")},committed={},stream={_,_,_,_->error("Unexpected adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
        streamInfo={r,m,effort,call,info,emit->round(m,{a,b->api.streamWithInfo(r.config,MODEL,m,effort,r.settings.temperature,call,a,b)},info,emit)},
        nativeStream={r,m,effort,call,mode,info,onTools,emit->round(m,{a,b->api.streamNative(r.config,MODEL,m,effort,r.settings.temperature,call,mode,a,onTools,b)},info,emit)},
        tool={intent,call,progress->when(intent){
            is DirectToolIntent.Weather->{weatherAttempts++;val result=WeatherChatTool.lookup(intent.intent,null,call,progress);GenerationToolResult(result.text,result.card,failed=result is WeatherChatResult.Unavailable)}
            is DirectToolIntent.Route->{routeAttempts++;val result=RouteChatTool.resolve(intent.intent,{city->AgentWeather.parseCities(WeatherChatTool.get(AgentWeather.searchUrl(city,20),call))},{a,b->
                val url=java.net.URL(AgentRoute.url(a,b));check(url.host=="routing.openstreetmap.de")
                val conn=url.openConnection() as HttpURLConnection;conn.instanceFollowRedirects=false;conn.connectTimeout=12000;conn.readTimeout=20000
                try{check(conn.responseCode==200);val bytes=conn.inputStream.use{it.readNBytes(1_500_001)};check(bytes.size<=1_500_000);AgentRoute.parse(org.json.JSONObject(bytes.toString(Charsets.UTF_8)))}finally{conn.disconnect()}
            });GenerationToolResult(result.text,failed=result.unavailable,routeCard=result.card)}
            else->GenerationToolResult("Host direct calculator unavailable",failed=true)
        }},search={q,n,call->searches++;try{WebSearchClient.search(q,n,call,WebSearchProvider.PARALLEL).also{println("SEARCH_RESULT count=${it.size}")}}catch(e:Exception){println("SEARCH_ERROR type=${e.javaClass.simpleName}");throw e}},
        readPage={url,key,call->pages++;if(scenario=="page-proxy"){
            // Fixed public test fixture only, NOT a change to production DNS/SSRF policy.
            check(url=="https://example.com/");val conn=java.net.URL(url).openConnection() as HttpURLConnection;conn.instanceFollowRedirects=false;conn.connectTimeout=10000;conn.readTimeout=10000
            try{check(conn.responseCode==200);val bytes=conn.inputStream.use{it.readNBytes(500_001)};check(bytes.size<=500_000);PublicPageReader.parse(url,conn.contentType,bytes,key,call::check).also{println("PAGE_PROOF bytes=${bytes.size} text_chars=${it.text.length}")}}finally{conn.disconnect()}
        }else PublicPageReader.read(url,key,call)},
        calculatorAvailable={true},modelCalculate={expression,_->
            tools++;val clean=expression.replace(" ","").replace("×","*");if(clean=="987654321*123456789"||clean=="123456789*987654321"){val v=clean.split("*").map{it.toBigInteger()}.reduce{a,b->a*b}.toString();calcSuccess++;CalculatorOutcome.Value(v,"1",v,true)} else CalculatorOutcome.Error("test_expression","Unexpected expression in synthetic test")
        }))
    val s=checkNotNull(ledger.snapshot(thread.id));if(s.failure!=null)println("FAILURE "+s.failure!!.replace(config.apiKey,"<redacted>").take(200));val answer=s.thread.messages.lastOrNull{it.role=="assistant"}?.text.orEmpty()
    val assistant=s.thread.messages.lastOrNull{it.role=="assistant"}
    if(scenario in setOf("widget","widget-table")&&answer.isNotBlank())File("/tmp/spark-live-${scenario}-answer.txt").writeText(answer.replace(config.apiKey,"<redacted>"))
    val exact=answer.replace(" ","").replace("\u00a0","").contains("121932631112635269")
    val proof=when(scenario){
        "calc","native","agent-calc"->calcSuccess>0&&exact
        "weather","agent-weather"->weatherAttempts>0&&assistant?.weatherCard!=null
        "route"->routeAttempts>0&&assistant?.routeCard!=null
        "search","agent-search"->searches>0&&!assistant?.webSources.isNullOrEmpty()
        "page","page-proxy"->pages>0&&answer.contains("example",ignoreCase=true)
        "widget","widget-table"->WidgetProtocol.responseBlocks(answer,true).isNotEmpty()
        else->answer.isNotBlank()
    }
    println("RESULT scenario=$scenario calls=$calls calc_attempts=$tools calc_success_host=$calcSuccess weather_calls=$weatherAttempts weather_card=${assistant?.weatherCard!=null} route_calls=$routeAttempts route_card=${assistant?.routeCard!=null} search_calls=$searches sources=${assistant?.webSources?.size?:0} page_calls=$pages errors=$errors committed=${s.committed} stored_snapshot=${saved?.messages?.lastOrNull()?.text==answer} failure=${s.failure!=null} assistant_chars=${answer.length} exact_calc=$exact success=${s.committed&&s.failure==null&&answer.isNotBlank()&&proof}")
}
