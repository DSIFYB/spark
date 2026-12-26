package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

private object NoResolverCandidate302:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Unexpected content resolver access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("Unexpected content resolver access")
    override fun openInputStream(uri:Uri):InputStream?=error("Unexpected content resolver access")
}
private const val KEY="SYNTHETIC_302_CREDENTIAL_NEVER_EXPORT"
private const val ENDPOINT="https://synthetic-302.invalid/v1"
private const val MODEL="deepseek-synthetic-302-model-raw"
private const val PRIV="PRIVATE_HISTORY_302_NEVER_PUBLIC_SEARCH"
private const val THINK="SYNTHETIC_REASONING_BODY_302"
private const val OUTPUT="Условные значения контрольного ряда, НЕ климатические наблюдения. SYNTHETIC_FINAL_BODY_302"
private const val TEMP=.31
private val SEARCH=listOf("Бузулук осадки температура 2015–2025","Оренбург Самара осадки температура 2015–2025")
private val SOURCES=listOf(
    WebSource("Условная станция А","https://example.org/station-a","Контрольный синтетический ряд Бузулук: 10, 12, 14. Не климатические наблюдения."),
    WebSource("Условная станция Б","https://example.org/station-b","Контрольный синтетический ряд Самара: 3, 4, 5; Оренбург: 20, 22, 24. Не климатические наблюдения.")
)
private val EXPRESSIONS=listOf("(10+12+14)/3","(14-10)/10*100","(14-10)/(2017-2015)","(3+4+5)/3","(5-3)/3*100","(5-3)/(2017-2015)","(20+22+24)/3","(24-20)/20*100","(24-20)/(2017-2015)")
private val NUMERATORS=listOf("12","40","2","4","200","1","22","20","2")
private val DENOMINATORS=listOf("1","1","1","1","3","1","1","1","1")
private val batchRequest="Сделай DOCX и CSV о климате Бузулука, поищи в интернете."

/** Drives the shipped OpenAiTransport, never opens a socket or contacts a live API. */
private class Scripted302(private val bodies:List<String>){
    val requests=ArrayList<JSONObject>()
    private var opened=0
    val transport=OpenAiTransport{url->
        check(url.host=="synthetic-302.invalid"&&url.path=="/v1/chat/completions")
        val response=bodies.getOrNull(opened++)?:error("Unexpected extra model round")
        object:HttpURLConnection(url){
            private val wire=ByteArrayOutputStream()
            override fun connect(){}
            override fun disconnect(){}
            override fun usingProxy()=false
            override fun getOutputStream()=wire
            override fun getContentType()="application/json"
            override fun getResponseCode():Int{
                check(requestMethod=="POST"&&getRequestProperty("Authorization")=="Bearer $KEY")
                requests.add(JSONObject(wire.toString(Charsets.UTF_8)))
                return 200
            }
            override fun getInputStream():InputStream=ByteArrayInputStream(response.toByteArray(Charsets.UTF_8))
        }
    }
    fun count(expected:Int){check(opened==expected&&requests.size==expected){"HTTP round count: opened=$opened committed=${requests.size}"}}
}
private fun answer(text:String,tool:Pair<String,String>?=null):String{
    val m=JSONObject().put("role","assistant").put("reasoning_content",THINK)
    if(tool==null)m.put("content",text) else m.put("tool_calls",JSONArray().put(JSONObject()
        .put("id","call_synthetic_fixture_302").put("type","function")
        .put("function",JSONObject().put("name",tool.first).put("arguments",tool.second))))
    return JSONObject().put("choices",JSONArray().put(JSONObject().put("message",m)
        .put("finish_reason",if(tool==null)"stop" else "tool_calls")))
        .put("usage",JSONObject().put("prompt_tokens",70).put("completion_tokens",12)).toString()
}
private fun calcArgs(expressions:List<String>)=JSONObject().put("expressions",JSONArray(expressions)).toString()
private fun fallbackCalc(expressions:List<String>)=ModelCalculatorTool.MARKER+"\n"+calcArgs(expressions)
private fun searchArgs(queries:List<String>)=JSONObject().put("queries",JSONArray(queries)).toString()
private fun nativeSearch()=answer("", "search" to searchArgs(SEARCH))
private fun fallbackSearch()=answer(ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(SEARCH)))

private data class Capture302(val snap:GenerationSnapshot,val logs:List<JSONObject>,val wires:List<JSONObject>)
private fun run(
    ctx:Context,prompt:String,bodies:List<String>,native:Boolean=false,
    search:(String)->List<WebSource> = {error("Unexpected search")},
    evaluate:(String)->CalculatorOutcome = {error("Unexpected calculation")},
    create:(ChatArtifactReply.Draft)->ChatArtifactDescriptor = {error("Unexpected artifact creation")}
):Capture302{
    val settings=ChatSettings(baseUrl=ENDPOINT,model=MODEL,memoryEnabled=false,contextTokens=65536,temperature=TEMP)
    val store=ChatStore(ctx)
    store.saveSettings(settings)
    val thread=store.newChat().copy(title="Max stress test",draft=prompt,
        messages=listOf(ChatMessage("user",PRIV),ChatMessage("assistant","Prior text.")))
    store.saveChat(thread)
    val req=GenerationRequest(thread,thread.messages+ChatMessage("user",prompt),thread.title,true,
        settings,ApiConfig(ENDPOINT,KEY),"max",false,"",memoryEndpoint=ENDPOINT,modelDirectedTools=true,
        supportsNativeTools=native)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val scripted=Scripted302(bodies)
    val d=SparkApiDiagnostics
    d.discard();check(d.start())
    var unexpected:Throwable?=null
    fun <T> guarded(block:()->T):T=try{block()}catch(e:Throwable){unexpected=e;throw e}
    GenerationWorkerExecution.run(ledger,job,{GenerationWorkerStorage(store)}){storage->
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("No image expected")},committed={},
            stream={_,_,_,_->error("Unexpected generic adapter")},elapsedMillis=System::currentTimeMillis,
            streamInfo={r,m,effort,call,info,emit-> guarded{
                scripted.transport.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,emit)
            }},
            planInfo={r,m,effort,call,info,emit-> guarded{
                scripted.transport.streamWithInfo(r.config,r.settings.model,m,effort,r.settings.temperature,call,info,emit)
            }},
            nativeStream={r,m,effort,call,mode,info,tools,emit->guarded{
                scripted.transport.streamNative(r.config,r.settings.model,m,effort,r.settings.temperature,call,mode,info,tools,emit)
            }},
            search={q,_,_->guarded{SparkApiDiagnostics.measureLocal("search"){search(q)}}},
            calculatorAvailable={true},
            modelCalculate={expression,_->guarded{evaluate(expression)}},
            createArtifact={draft->guarded{create(draft)}},
            discardArtifact={ChatArtifact.discard(ctx,it)},
            partialSink=ChatGenerationCheckpoint(store,req,job.assistantId)))
    }
    val raw=checkNotNull(d.stopSnapshot())
    unexpected?.let{throw it}
    scripted.count(bodies.size)
    val terminal=checkNotNull(ledger.snapshot(thread.id))
    check(!terminal.busy&&terminal.committed)
    val persisted=checkNotNull(store.getChat(thread.id))
    check(persisted.messages.map{it.id to it.text}==terminal.thread.messages.map{it.id to it.text})
    check(persisted.messages.drop(2).first().text==prompt)
    check(persisted.draft.isEmpty()&&store.partialChatIds().isEmpty())
    check(scripted.requests.all{it.getString("model")==MODEL&&it.getString("reasoning_effort")=="max"&&it.getDouble("temperature")==TEMP})
    val row=JSONObject(raw).getJSONArray("records")
    val rows=(0 until row.length()).map(row::getJSONObject)
    check(rows.all{it.getLong("duration_ms")>=0&&it.getString("outcome")=="ok"})
    val protected=listOf(KEY,MODEL,PRIV,THINK,OUTPUT,"synthetic-302.invalid","call_synthetic_fixture_302","example.org","Контрольный синтетический ряд","отчёт-302.docx","данные-302.csv")+EXPRESSIONS+SEARCH
    check(protected.none{it in raw}){"Raw private/provider/source/argument data escaped"}
    return Capture302(terminal,rows,scripted.requests.toList())
}

private fun verifyMaxToolRounds(ctx:Context){
    for(native in listOf(false,true)){
        val searches=ArrayList<String>()
        val computed=ArrayList<String>()
        val run=run(ctx,CLIMATE_PROMPT_302,listOf(
            if(native)nativeSearch() else fallbackSearch(),
            if(native)answer("", "calculator" to calcArgs(EXPRESSIONS)) else answer(fallbackCalc(EXPRESSIONS)),
            answer(OUTPUT)),
            native=native,
            search={q-> searches.add(q);listOf(SOURCES[SEARCH.indexOf(q)])},
            evaluate={expression->
                val index=EXPRESSIONS.indexOf(expression);check(index>=0)
                computed.add(expression)
                CalculatorOutcome.Value(NUMERATORS[index],DENOMINATORS[index],if(index==4)"66."+"6".repeat(24) else NUMERATORS[index],index!=4)
            })
        check(run.snap.failure==null&&run.snap.text.startsWith(OUTPUT)){run.snap.failure.orEmpty()}
        check(searches==SEARCH&&computed==EXPRESSIONS)
        check(run.snap.thread.messages.last().webSources.size==2&&run.snap.thread.messages.last().answerPassport?.requestedReasoning=="max")
        check(run.wires.drop(1).all{w->SOURCES.all{it.snippet in w.getJSONArray("messages").toString()}})
        val final=run.wires.last().getJSONArray("messages")
        val calculatorResult=(0 until final.length()).asSequence().map(final::getJSONObject)
            .map{it.optString("content")}.single{it.startsWith("[Actual local calculator results")}
        val records=JSONObject(calculatorResult.lineSequence().elementAt(1)).getJSONArray("results")
        check(records.length()==9)
        for(i in EXPRESSIONS.indices){
            val result=records.getJSONObject(i)
            check(result.getBoolean("ok")&&result.getString("expression")==EXPRESSIONS[i]&&
                result.getString("numerator")==NUMERATORS[i]&&result.getString("denominator")==DENOMINATORS[i])
        }
        val api=run.logs.filter{it.getString("operation")!="local_action"}
        check(api.map{it.getString("model_phase")}==listOf("initial_answer","tool_follow_up","tool_follow_up"))
        check(api.all{it.getString("sent_reasoning_effort")=="max"})
        check(run.logs.filter{it.getString("operation")=="local_action"}.map{it.getString("local_action")}==List(2){"search"}+List(9){"calculator"})
    }
    val tooMany=(1..13).map{"$it+1"}
    val tooLarge=(1..6).map{"$it+"+"1+".repeat(1499)+"1"}
    check(tooLarge.all{it.length<NativeCalculator.MAX_INPUT_BYTES}&&tooLarge.sumOf{it.length}>16_384)
    check(ModelToolProtocol.native("calculator",calcArgs(tooMany))==null)
    check(ModelToolProtocol.native("calculator",calcArgs(tooLarge))==null)
    for(bad in listOf(tooMany,tooLarge)){
        val gate=ModelToolProtocol.ResponseGate()
        fallbackCalc(bad).chunked(17).forEach{check(gate.accept(it).isEmpty())}
        check(gate.finish() is ModelToolProtocol.Reply.Invalid)
    }
    var evaluated=0
    val validLarge=tooLarge.take(3)
    val confirm=run(ctx,"Проверь данные статистики и объясни получившиеся значения.",listOf(
        answer(fallbackCalc(validLarge)),answer(fallbackCalc(tooLarge.drop(3)))),
        evaluate={
            check(it in validLarge);evaluated++
            val v=(it.take(1).toInt()+1500).toString()
            CalculatorOutcome.Value(v,"1",v,true)
        })
    check(evaluated==3&&confirm.snap.failure.orEmpty().contains("предел локальных расчётов",ignoreCase=true)){"Unexpected oversized follow-up: ${confirm.snap.failure}"}
    check(confirm.logs.count{it.optString("local_action")=="calculator"}==3)
    println("PASS 302/1: literal Max search → 9 dependent expressions in one verified batch → answer, 3 exact transport calls on fallback/native; limits, evidence and redacted phase/effort/action records verified.")
}

private fun verifyResearchArtifacts(ctx:Context){
    check(ChatArtifactIntent.parse(batchRequest)?.formats==listOf(ArtifactFormat.DOCX,ArtifactFormat.CSV))
    val q="Бузулук климат данные"
    val csv="year,temp\n2015,10\n2016,12\n2017,14"
    val content="# Контрольный отчёт\n\nУсловный ряд, не климатические наблюдения. "+WebCitationEvidence.marker(SOURCES.first())
    val payload=JSONObject().put("kind","files").put("files",JSONArray(listOf(
        JSONObject().put("name","отчёт-302.docx").put("content",content),
        JSONObject().put("name","данные-302.csv").put("content",csv)))).toString()
    val queries=ArrayList<String>()
    var written=0
    val run=run(ctx,batchRequest,listOf(answer(JSONObject().put("queries",JSONArray(listOf(q))).toString()),answer(payload)),
        search={actual-> queries.add(actual);check(actual==q);listOf(SOURCES.first())},
        create={written++;ChatArtifact.create(ctx,it)})
    check(run.snap.failure==null&&queries==listOf(q)&&written==2){run.snap.failure.orEmpty()}
    val planner=run.wires.first().getJSONArray("messages").toString()
    check(batchRequest in planner&&PRIV !in planner&&KEY !in planner)
    check(run.logs.map{it.optString("model_phase",it.optString("local_action"))}
        ==listOf("search_planning","search","artifact_synthesis","document","document"))
    check(run.logs.filter{it.has("model_phase")}.all{it.getString("sent_reasoning_effort")=="max"})
    val last=run.snap.thread.messages.last()
    val files=last.generatedChatArtifacts().associateBy{it.format}
    check(files.keys==setOf("docx","csv")&&last.webSources.single().url==SOURCES.first().url)
    val doc=ChatArtifact.materialize(ctx,files.getValue("docx")).file
    val csvFile=ChatArtifact.materialize(ctx,files.getValue("csv")).file
    ZipFile(doc).use{zip->
        val xml=zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().use{it.readText()}
        check("Контрольный отчёт" in xml&&SOURCES.first().url in xml&&"[[src:" !in xml)
    }
    check(csvFile.readText().trim()==csv)
    println("PASS 302/2: explicitly supported DOCX+CSV path, one Max plan and one Max synthesis, exact retained sources/bytes; private history absent from public plan and phase export contains no raw payload.")
}
fun main(){
    val temp=Files.createTempDirectory("spark-302-critic-candidate").toFile()
    val ctx=Context(File(temp,"nb").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},NoResolverCandidate302)
    try{
        verifyMaxToolRounds(ctx)
        verifyResearchArtifacts(ctx)
    }finally{temp.deleteRecursively()}
}
