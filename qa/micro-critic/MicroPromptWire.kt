package dev.lumen.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

private const val KEY_MICRO="FAKE_KEY_MICRO_PROBE_NOT_PUBLIC"
private const val API_MICRO="https://synthetic-microprompt.invalid/v1"
private const val MODEL_MICRO="deepseek-synthetic-latest-raw"
private const val OLD_PRIVATE_MICRO="absolutefixtureopal"
private const val SAVED_PRIVATE_MICRO="storedfixtureagate"
private const val GLOBAL_MICRO="GLOBAL_PREFERENCE_MP: Use readable paragraphs."
private const val PROJECT_MICRO="PROJECT_PREFERENCE_MP: Be precise."
private const val SELECTED_MICRO="SELECTED_MODE_MP: Explain the source."
private const val USER_MICRO="Какие свежие новости о космической станции? Укажи источник."
private const val GOOD_QUERY="новости космической станции"
private const val BAD_QUERY="новости космической станции absolutefixtureopal"
private const val ANSWER_MICRO="Проверяемый вывод по условному источнику."
private val SOURCE_MICRO=WebSource("Тестовый источник","https://example.org/station","RECEIPT: synthetic only.")
private val CALC_MICRO=ModelToolProtocol.Tool.Calculator(listOf("2+2"))

private data class Capture(val wires:List<JSONObject>,val snapshot:GenerationSnapshot,val searches:List<String>,val calculations:List<String>) {
    fun systems()=wires.map { w ->
        val m=w.getJSONArray("messages")
        (0 until m.length()).map(m::getJSONObject).filter{it.getString("role")=="system"}
            .joinToString("\n"){it.getString("content")}
    }
}
private fun answer(text:String="",name:String?=null,arguments:String=""):String {
    val m=JSONObject().put("role","assistant").put("reasoning_content","SYNTHETIC_PROVIDER_REASONING_NOT_PROSE")
    if(name==null) m.put("content",text) else m.put("tool_calls",JSONArray().put(JSONObject()
        .put("id","call_micro_fixture").put("type","function")
        .put("function",JSONObject().put("name",name).put("arguments",arguments))))
    return JSONObject().put("choices",JSONArray().put(JSONObject().put("message",m)
        .put("finish_reason",if(name==null)"stop" else "tool_calls")))
        .put("usage",JSONObject().put("completion_tokens",12).put("prompt_tokens",91)).toString()
}
private fun fixture(
    prompt:String, responses:List<String>,native:Boolean=false,temporary:Boolean=false,
    context:Int=65_536,history:Boolean=true,calc:Boolean=true,
    tools:Boolean=true
):Capture {
    val parts=if(history) listOf(ChatMessage("user","Старый приватный контекст: $OLD_PRIVATE_MICRO."),ChatMessage("assistant","Предыдущий ответ."))else emptyList()
    val selection=if(history && !temporary)ChatModeSelection("study","EXPLAIN") else null
    val settings=ChatSettings(baseUrl=API_MICRO,model=MODEL_MICRO,systemPrompt=if(temporary)"" else GLOBAL_MICRO,memoryEnabled=false,contextTokens=context,temperature=.37)
    val project=if(temporary)null else "00000000-0000-4000-8000-000000000033"
    val thread=ChatThread(title="Micro fixture",messages=parts,draft=prompt,temporary=temporary,modeSelection=selection,projectId=project)
    val request=GenerationRequest(thread,parts+ChatMessage("user",prompt),thread.title,true,settings,ApiConfig(API_MICRO,KEY_MICRO),
        "max",false,if(temporary)"" else SAVED_PRIVATE_MICRO,projectInstructions=if(temporary)"" else PROJECT_MICRO,
        projectScope=project,memoryEndpoint=API_MICRO,modeInstruction=selection?.let{FrozenChatMode(it,SELECTED_MICRO)},
        modelDirectedTools=tools,supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(request))
    check(ledger.claim(job.id)===job)
    val wires=ArrayList<JSONObject>()
    val searches=ArrayList<String>()
    val calculations=ArrayList<String>()
    var opened=0
    var callbackFailure:Throwable?=null
    fun <T> guarded(block:()->T):T=try{block()}catch(t:Throwable){callbackFailure=t;throw t}
    val transport=OpenAiTransport{url->
        check(url.host=="synthetic-microprompt.invalid"&&url.path=="/v1/chat/completions")
        val response=responses.getOrNull(opened++)?:error("Unexpected provider round $opened")
        object:HttpURLConnection(url){
            private val wire=ByteArrayOutputStream()
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getOutputStream()=wire
            override fun getContentType()="application/json"
            override fun getResponseCode():Int{
                check(requestMethod=="POST"&&getRequestProperty("Authorization")=="Bearer $KEY_MICRO")
                wires.add(JSONObject(wire.toString(Charsets.UTF_8)))
                return 200
            }
            override fun getInputStream()=ByteArrayInputStream(response.toByteArray(Charsets.UTF_8))
        }
    }
    GenerationRunner.run(ledger,job,GenerationBackend(
        save={},readImage={error("Unexpected image")},committed={},
        stream={_,_,_,_->error("Unexpected generic adapter")},elapsedMillis=System::currentTimeMillis,
        nowMillis={1_767_225_600_000L}, localZone={ZoneId.of("Asia/Yekaterinburg")},
        streamInfo={r,m,effort,call,info,emit-> guarded{
            transport.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,emit)
        }},
        nativeStream={r,m,effort,call,mode,info,onTools,emit-> guarded{
            transport.streamNative(r.config,r.settings.model,m,effort,r.settings.temperature,call,mode,info,onTools,emit)
        }},
        search={q,_,_->guarded{searches.add(q);listOf(SOURCE_MICRO)}},
        calculatorAvailable={calc},
        modelCalculate={expression,_->guarded{calculations.add(expression);check(expression=="2+2");CalculatorOutcome.Value("4","1","4",true)}}
    ))
    callbackFailure?.let{throw it}
    val snap=checkNotNull(ledger.snapshot(thread.id))
    check(opened==responses.size&&wires.size==responses.size){"local responses expected ${responses.size}, opened=$opened, committed=${wires.size}; failure=${snap.failure}"}
    check(!snap.busy&&snap.committed&&(snap.failure==null||snap.failure=="Часть запросов исключена локальной проверкой приватности.")){"Unsuccessful synthesis: ${snap.failure}"}
    check(snap.thread.messages.last().answerPassport?.requestedReasoning=="max"){"Reasoning metadata changed"}
    check(wires.all{it.getString("model")==MODEL_MICRO&&it.getString("reasoning_effort")=="max"&&it.getDouble("temperature")==.37&&KEY_MICRO !in it.toString()})
    return Capture(wires,snap,searches,calculations)
}
private fun shape(wire:JSONObject):String {
    val clean=JSONObject(wire.toString())
    val arr=clean.getJSONArray("messages")
    for(i in 0 until arr.length())if(arr.getJSONObject(i).getString("role")=="system")arr.getJSONObject(i).put("content","__SYSTEM__")
    return MessageDigest.getInstance("SHA-256").digest(clean.toString().toByteArray()).joinToString(""){"%02x".format(it)}
}
private fun metrics(name:String,test:Capture){
    val sizes=test.systems().joinToString(","){it.toByteArray().size.toString()}
    val hashes=test.wires.joinToString(",",transform=::shape)
    println("WIRE $name system_utf8=$sizes nonsystem_sha256=$hashes")
}
private fun fallbackTool(tool:ModelToolProtocol.Tool)=answer(ModelToolProtocol.fallbackText(tool))
private fun fallback(name:String,args:String)=answer("${ModelToolProtocol.MARKER}\n"+JSONObject(args).put("tool",name).toString())
private fun dataArray(w:JSONObject,key:String)=w.optJSONArray(key)?.let{0 until it.length()}?.map{w.getJSONArray(key).getJSONObject(it)}.orEmpty()
private fun firstTest(candidate:Boolean){
    for(native in listOf(false,true)){
        val search=ModelToolProtocol.Tool.Search(listOf(GOOD_QUERY,BAD_QUERY))
        val req=JSONArray(search.queries)
        val output=fixture(USER_MICRO,listOf(
            if(native)answer(name="search",arguments=JSONObject().put("queries",req).toString())else fallbackTool(search),
            if(native)answer(name="calculator",arguments="""{"expressions":["2+2"]}""")else fallback("calculator","""{"expressions":["2+2"]}"""),
            answer(ANSWER_MICRO)
        ),native=native)
        check(output.searches==listOf(GOOD_QUERY)){"History leaked onto public search: ${output.searches}"}
        check(output.calculations==CALC_MICRO.expressions&&output.snapshot.text.startsWith(ANSWER_MICRO))
        check(output.snapshot.thread.messages.last().webSources.single().url==SOURCE_MICRO.url)
        val toolData=output.wires.map{dataArray(it,"tools")}
        if(native){
            check(toolData.all{list->list.map{it.getJSONObject("function").getString("name")}.toSet()==setOf("search","calculator","route","weather")})
            check(output.systems().none{ModelToolProtocol.MARKER in it})
        }else check(toolData.all{it.isEmpty()})
        for((i,sys) in output.systems().withIndex()){
            check(sys.indexOf(SELECTED_MICRO)>=0&&sys.indexOf(SELECTED_MICRO)<sys.indexOf(GLOBAL_MICRO)&&
                sys.indexOf(GLOBAL_MICRO)<sys.indexOf(PROJECT_MICRO)){"Existing selected/global/project order changed"}
            val first = output.wires[i].getJSONArray("messages")
            val users=(0 until first.length()).map(first::getJSONObject).filter{it.getString("role")=="user"}.map{it.getString("content")}
            check(users.count{it==USER_MICRO}==1&&users.any{OLD_PRIVATE_MICRO in it}){"History/user request missing or duplicated"}
        }
        check(SOURCE_MICRO.snippet !in output.wires[0].toString()&&output.wires.drop(1).all{SOURCE_MICRO.snippet in it.toString()})
        check(output.wires.last().toString().contains("Actual local calculator results"))
        val systems=output.systems()
        fun offers(system:String,tool:String)=system.lineSequence().any{it.startsWith(tool+":")}
        val spentAdvertised=offers(systems[1],"search")
        println("ROUND "+(if(native)"native" else "fallback")+" spent_search_advertised=$spentAdvertised")
        if(candidate){
            check(offers(systems[0],"search")&&!spentAdvertised&&offers(systems[1],"calculator"))
            check("Unavailable now: search." in systems[1]==native)
            check("No further tool calls are available" in systems.last())
            check(!offers(systems.last(),"calculator")&&!offers(systems.last(),"search"))
        }
        metrics(if(native)"native" else "fallback",output)
    }
    println("PASS 1: actual fallback/native wire, public query only, scoped receipts, one latest request, preserved selected/global/project order and model settings.")
}
private data class Example(val label:String,val text:String,val isOffered:(ModelToolProtocol.Tool)->Boolean)
private fun secondTest(candidate:Boolean) {
    val temp=fixture("Объясни, как работает фотосинтез.",listOf(answer(ANSWER_MICRO)),temporary=true,history=false)
    val prohibited=fixture("Без инструментов, объясни фотосинтез.",listOf(answer(ANSWER_MICRO)),history=false)
    for((label,run) in listOf("temporary" to temp,"tools_forbidden" to prohibited)){
        check(run.searches.isEmpty()&&run.calculations.isEmpty()&&dataArray(run.wires.single(),"tools").isEmpty())
        val s=run.systems().single()
        val advertisesWeb=Regex("(?i)(?:search (?:the public web )?automatically|search:|auto-use for changing facts)").containsMatchIn(s)
        println("CLOCK $label advertises_web=$advertisesWeb")
        if(candidate)check(!advertisesWeb){"Unavailable public capability advertised in $label"}
        metrics(label,run)
    }

    val catalog=ModelToolProtocol
    val examples=listOf(
        Example("weather",catalog.instruction(true,false,false,false)){it is ModelToolProtocol.Tool.Weather},
        Example("route",catalog.instruction(false,false,false,true)){it is ModelToolProtocol.Tool.Route},
        Example("search",catalog.instruction(false,true,false,false)){it is ModelToolProtocol.Tool.Search},
        Example("calculator",catalog.instruction(false,false,true,false)){it is ModelToolProtocol.Tool.Calculator},
        Example("document",catalog.instruction(false,false,false,false,document=true)){it is ModelToolProtocol.Tool.DocumentRead||it is ModelToolProtocol.Tool.DocumentInspect||it is ModelToolProtocol.Tool.DocumentSearch},
        Example("workspace",catalog.instruction(false,false,false,false,workspace=true)){it is ModelToolProtocol.Tool.WorkspaceTask},
        Example("local",catalog.instruction(false,false,false,false,localAction="profile_fact")){it is ModelToolProtocol.Tool.Local&&it.action=="profile_fact"},
        Example("explicit_page",catalog.instruction(false,false,false,false,pageRead=true,explicitPage=true)){it is ModelToolProtocol.Tool.ReadPage&&it.source=="user"},
        Example("evidence_page",catalog.instruction(false,false,false,false,pageRead=true)){false}
    )
    val incorrect=examples.mapNotNull{(label,text,offered)->
        val payload=text.lineSequence().firstOrNull{it.startsWith("{\"tool\":")}?.let{line->line.substringBefore("}.").let{if(!it.endsWith("}")) it+"}" else it}}
        val parsed=payload?.let(catalog::parseFrame)
        label.takeIf{payload!=null&&(parsed==null||!offered(parsed))}
    }
    println("EXAMPLE unexpected_or_invalid=$incorrect")
    if(candidate)check(incorrect.isEmpty())
    check(catalog.native("search","""{"queries":["новости"],"queries":["ложь"]}""")==null)
    check(catalog.parseFrame("""{"tool":"workspace_task","side":"extra"}""")==null)
    check(catalog.parseFrame("""{"tool":"document_read","source":"d1","start":2,"end":1}""")==null)
    println("PASS 2: restricted actual wire, fallback examples by offered tool only (candidate), native/fallback invalid arguments rejected.")
}
fun main(args:Array<String>){
    firstTest(args.single()=="candidate")
    secondTest(args.single()=="candidate")
}
