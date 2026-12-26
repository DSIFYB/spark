package dev.lumen.chat

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream

private fun gate(text:String):Pair<String,ModelToolProtocol.Reply> {
    val g=ModelToolProtocol.ResponseGate()
    val shown=buildString { text.chunked(3).forEach{append(g.accept(it))} }
    return shown to g.finish()
}
private fun frame(body:String)=ModelToolProtocol.MARKER+"\n"+body
private fun wrapped(name:String,args:String)="""{"tool":"$name","arguments":$args}"""
private fun parseTests(){
    val candidates=listOf(
        Triple("weather","""{"city":"Moscow, Russia","finish":true}""",ModelToolProtocol.Tool.Weather("Moscow, Russia",true)),
        Triple("route","""{"from":"Москва","to":"Тула","finish":false}""",ModelToolProtocol.Tool.Route("Москва","Тула",false)),
        Triple("search","""{"queries":["public search","second phrase"]}""",ModelToolProtocol.Tool.Search(listOf("public search","second phrase"))),
        Triple("read_page","""{"source":"user"}""",ModelToolProtocol.Tool.ReadPage("user")),
        Triple("document_inspect","""{"source":"d1"}""",ModelToolProtocol.Tool.DocumentInspect("d1")),
        Triple("document_read","""{"source":"d1","start":1,"end":2}""",ModelToolProtocol.Tool.DocumentRead("d1",1,2)),
        Triple("document_search","""{"source":"d1","query":"literal","start":1}""",ModelToolProtocol.Tool.DocumentSearch("d1","literal",1)),
        Triple("workspace_task","{}",ModelToolProtocol.Tool.WorkspaceTask),
        Triple("agent_action","""{"action":"profile_fact"}""",ModelToolProtocol.Tool.Local("profile_fact")),
        Triple("calculator","""{"expressions":["2+2","3^2"]}""",ModelToolProtocol.Tool.Calculator(listOf("2+2","3^2")))
    )
    for((name,args,expected) in candidates){
        val body=wrapped(name,args)
        check(ModelToolProtocol.parseFrame(body)==expected)
        check(gate(frame(body))==("" to ModelToolProtocol.Reply.Call(expected)))
        check(gate(frame("""{"arguments":$args,"tool":"$name"}"""))==("" to ModelToolProtocol.Reply.Call(expected)))
        check(ModelToolProtocol.native(name,args)==expected)
        check(ModelToolProtocol.native(name,body)==null)
        val nativeNested="""{"arguments":$args}"""
        check(ModelToolProtocol.native(name,nativeNested)==null)
        val raw=gate(body)
        check(raw.second==ModelToolProtocol.Reply.Answer(body)){"Raw JSON without the leading marker must be ordinary text"}
    }
    val cityArgs="""{"city":"Moscow, Russia","finish":true}"""
    val invalids=listOf(
        """{"tool":"weather","tool":"route","arguments":$cityArgs}""",
        """{"tool":"weather","arguments":$cityArgs,"arguments":$cityArgs}""",
        """{"tool":"weather","arguments":{"city":"Москва","city":"Тула","finish":true}}""",
        """{"tool":"weather","arguments":{"city":"Москва","ci\u0074y":"Тула","finish":true}}""",
        """{"tool":"weather","arguments":{"city":"Москва","finish":true,"tool":"weather"}}""",
        """{"tool":"weather","arguments":{"city":"Москва","finish":true,"unknown":1}}""",
        """{"tool":"weather","city":"Москва","arguments":$cityArgs}""",
        """{"tool":"weather","finish":true,"arguments":$cityArgs}""",
        """{"tool":"weather","arguments":{"arguments":$cityArgs}}""",
        """{"tool":"weather","arguments":{"city":{"name":"Moscow"},"finish":true}}""",
        """{"tool":"weather","arguments":{"city":"Moscow","finish":"true"}}""",
        """{"tool":"weather","arguments":{"city":["Moscow"],"finish":true}}""",
        """{"tool":"weather","arguments":{"city":null,"finish":true}}""",
        """{"tool":"weather","arguments":{"city":"Moscow","finish":1}}""",
        """{"tool":"weather","arguments":{"city":"Moscow","finish":true,}}""",
        """{"tool":"weather","arguments":$cityArgs,}""",
        """{"tool":"weather","arguments":$cityArgs} {"tool":"workspace_task"}""",
        """{"tool":"weather","arguments":[$cityArgs]}""",
        """{"tool":"weather","arguments":"$cityArgs"}""",
        """{"tool":"not_allowed","arguments":{}}""",
        """{"tool":"workspace_task","arguments":{"action":"launch"}}""",
        """{"tool":"document_read","arguments":{"source":"d1","start":"1","end":2}}""",
        """{"tool":"document_read","arguments":{"source":"d1","start":3,"end":2}}""",
        """{"tool":"document_read","arguments":{"source":"d1","start":1.0,"end":2}}""",
        """{"tool":"search","arguments":{"queries":[["nested"]]}}""",
        """{"tool":"search","arguments":{"queries":["1","2","3","4"]}}""",
        """{"tool":"calculator","arguments":{"expressions":["2+2",{}]}}""",
        """{"tool":"calculator","arguments":{"expressions":["2+2", "not maths"]}}""",
        """{"tool":"weather","arguments":{"city":"\u0000Moscow","finish":true}}""",
        """{"tool":"weather","payload":$cityArgs}"""
    )
    for(body in invalids){
        check(ModelToolProtocol.parseFrame(body)==null){body}
        check(gate(frame(body)).let{it.first.isEmpty()&&it.second is ModelToolProtocol.Reply.Invalid}){body}
    }
    check(gate("Here is a result: "+frame(wrapped("weather",cityArgs))).let{
        "SPARK_TOOL" !in it.first && it.second is ModelToolProtocol.Reply.Invalid
    })
    println("PASS: 10 exact wrapped tools, split leading marker only, native flat unchanged, no native wrapping, 30 malformed wrapper payloads fail closed.")
}
private fun actualWeatherWire(invalid:Boolean) {
    val config=ApiConfig("https://weather-wrapper-fixture.invalid/v1","synthetic-weather-wrapper")
    val prompt="Посоветуй одежду с учётом текущей погоды в Москве, Россия, и объясни свой выбор."
    val latest=ChatMessage("user",prompt)
    check(DirectToolIntent.parse(listOf(latest))==null)
    val thread=ChatThread(title="fixture",draft=prompt)
    val settings=ChatSettings(baseUrl=config.baseUrl,model="synthetic-muse",contextTokens=8192,temperature=.37,memoryEnabled=false)
    val req=GenerationRequest(thread,listOf(latest),thread.title,true,settings,config,
        "max",false,"",modelDirectedTools=true,supportsNativeTools=false)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val validBody="""{"tool":"weather","arguments":{"city":"Москва, Россия","finish":true}}"""
    val badBody="""{"tool":"weather","arguments":{"city":"Москва, Россия","finish":true,"finish":false}}"""
    val modelResponse=JSONObject().put("choices",JSONArray().put(JSONObject()
        .put("message",JSONObject().put("role","assistant").put("content",frame(if(invalid)badBody else validBody)))
        .put("finish_reason","stop"))).toString()
    var apiCalls=0;var weatherCalls=0;var transportFailure:Throwable?=null
    fun <T> guarded(fn:()->T):T=try{fn()}catch(t:Throwable){transportFailure=t;throw t}
    val transport=OpenAiTransport{url->
        check(url.host=="weather-wrapper-fixture.invalid"&&url.path=="/v1/chat/completions")
        apiCalls++
        object:HttpURLConnection(url){
            private val wire=ByteArrayOutputStream()
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getOutputStream()=wire
            override fun getContentType()="application/json"
            override fun getResponseCode():Int{
                check(requestMethod=="POST"&&getRequestProperty("Authorization")=="Bearer "+config.apiKey)
                val sent=JSONObject(wire.toString(Charsets.UTF_8))
                check(!sent.has("tools")&&sent.getString("reasoning_effort")=="max"&&sent.getString("model")==settings.model)
                check(config.apiKey !in sent.toString())
                return 200
            }
            override fun getInputStream()=ByteArrayInputStream(modelResponse.toByteArray(Charsets.UTF_8))
        }
    }
    val confirmed="Подтверждённая локальная погода теста."
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,_,_,_->error("Unexpected fallback adapter")},elapsedMillis=System::currentTimeMillis,
        streamInfo={r,m,effort,call,info,emit->guarded {
            transport.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,emit)
        }},
        tool={intent,_,_->guarded {
            check(intent is DirectToolIntent.Weather&&!invalid)
            check(intent.intent.cityQuery=="Москва"&&intent.intent.qualifiers==listOf("Россия"))
            weatherCalls++
            GenerationToolResult(confirmed)
        }}
    ))
    transportFailure?.let{throw it}
    val snap=checkNotNull(ledger.snapshot(thread.id))
    check(!snap.busy&&snap.committed&&apiCalls==1)
    if(invalid)check(weatherCalls==0&&snap.failure!=null)
    else check(weatherCalls==1&&snap.failure==null&&snap.text==confirmed){snap.failure.orEmpty()}
    println("PASS: real mock HTTP GenerationRunner fallback ${if(invalid)"duplicate typed field rejects before weather callback" else "wrapped weather dispatch exactly once"}, no extra rounds")
}
private fun rejectTrailingCalculatorWire(){
    val expression="987654321 * 123456789"
    val claimed="121932631112635269"
    val body="""{"tool":"calculator","expressions":["$expression"]}"""
    check(ModelToolProtocol.parseFrame(body)==ModelToolProtocol.Tool.Calculator(listOf(expression)))
    for(suffix in listOf(claimed,"\n$claimed"," $claimed")){
        check(gate(frame(body+suffix)).let{it.first.isEmpty()&&it.second is ModelToolProtocol.Reply.Invalid})
        check(ModelToolProtocol.parseFrame(body+suffix)==null)
    }
    val prompt="Объясни, как проверить точность умножения больших чисел: например, $expression, и разбери несколько способов."
    val latest=ChatMessage("user",prompt)
    check(DirectToolIntent.parse(listOf(latest))==null)
    val thread=ChatThread(title="fixture",draft=prompt)
    val config=ApiConfig("https://calculator-suffix-fixture.invalid/v1","synthetic-calc-wrapper")
    val settings=ChatSettings(baseUrl=config.baseUrl,model="synthetic-fallback",contextTokens=8192,temperature=.37,memoryEnabled=false)
    val req=GenerationRequest(thread,listOf(latest),thread.title,true,settings,config,
        "max",false,"",modelDirectedTools=true,supportsNativeTools=false)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val modelResponse=JSONObject().put("choices",JSONArray().put(JSONObject()
        .put("message",JSONObject().put("role","assistant").put("content",frame(body+claimed)))
        .put("finish_reason","stop"))).toString()
    var apiCalls=0;var calculatorCalls=0;var transportFailure:Throwable?=null
    val transport=OpenAiTransport{url->
        check(url.host=="calculator-suffix-fixture.invalid"&&url.path=="/v1/chat/completions")
        apiCalls++
        object:HttpURLConnection(url){
            private val wire=ByteArrayOutputStream()
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getOutputStream()=wire
            override fun getContentType()="application/json"
            override fun getResponseCode():Int{
                val sent=JSONObject(wire.toString(Charsets.UTF_8))
                val messages=sent.getJSONArray("messages")
                val system=(0 until messages.length()).map(messages::getJSONObject).filter{it.getString("role")=="system"}
                    .joinToString("\n"){it.getString("content")}
                check(!sent.has("tools")&&"Stop at }; wait for the actual result. No answer yet." in system)
                check(sent.getString("reasoning_effort")=="max"&&config.apiKey !in sent.toString())
                return 200
            }
            override fun getInputStream()=ByteArrayInputStream(modelResponse.toByteArray(Charsets.UTF_8))
        }
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("No image")},committed={},
        stream={_,_,_,_->error("Unexpected fallback adapter")},elapsedMillis=System::currentTimeMillis,
        streamInfo={r,m,effort,call,info,emit->try{
            transport.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,emit)
        }catch(t:Throwable){transportFailure=t;throw t}},
        calculatorAvailable={true},
        modelCalculate={_,_->calculatorCalls++;error("Unverified frame must not invoke calculator")}
    ))
    transportFailure?.let{throw it}
    val snap=checkNotNull(ledger.snapshot(thread.id))
    check(apiCalls==1&&calculatorCalls==0&&snap.failure!=null&&!snap.busy&&snap.committed)
    check(claimed !in snap.text&&claimed !in snap.thread.messages.joinToString{it.text})
    val native=ModelToolProtocol.instruction(false,false,true,false,native=true)
    check("Stop at }" !in native)
    println("PASS: exact live-style trailing numeric result rejected before calculator invocation, invisible protocol, no retries; fallback stop/wait guidance appears on actual HTTP wire only.")
}
fun main(){
    parseTests()
    actualWeatherWire(false)
    actualWeatherWire(true)
    rejectTrailingCalculatorWire()
}
