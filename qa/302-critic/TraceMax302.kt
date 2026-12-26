package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.InputStream
import java.io.File
import java.nio.file.Files

private object NoResolver302:ContentResolver(){
    override fun getType(uri:Uri):String?=error("Unexpected content resolver access")
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,selectionArgs:Array<String>?,sortOrder:String?):Cursor?=error("Unexpected content resolver access")
    override fun openInputStream(uri:Uri):InputStream?=error("Unexpected content resolver access")
}
private const val KEY302="SYNTHETIC_302_SECRET_NOT_A_REAL_KEY"
private const val ENDPOINT302="https://synthetic-302.invalid/v1"
private const val TOPIC_PRIVATE="PRIVATE_HISTORY_302_NEVER_PUBLIC_SEARCH"
private const val TEMP302=.31
private val queries302=listOf("Бузулук осадки температура 2015–2025", "Оренбург Самара осадки температура 2015–2025")
private val sources302=listOf(
    WebSource("Условная станция А","https://example.org/station-a","Контрольный синтетический ряд Бузулук, 2015: 10, 2016: 12, 2017: 14. Не климатические наблюдения."),
    WebSource("Условная станция Б","https://example.org/station-b","Контрольный синтетический ряд Самара, 2015: 3, 2016: 4, 2017: 5. Не климатические наблюдения.")
)
private val expressions302=listOf("(10+12+14)/3","(14-10)/10*100","(14-10)/(2017-2015)")
private val exact302=listOf("12","40","2")
private val calc302=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Calculator(expressions302))
private val search302=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Search(queries302))
private const val final302="Условные значения контрольного ряда: среднее 12; изменение 40%; наклон 2. Не климатические наблюдения."

fun baselineTrace302(ctx:Context){
    check(ChatArtifactIntent.parse(CLIMATE_PROMPT_302)==null){"Released literal route unexpectedly parsed artifacts"}
    val store=ChatStore(ctx)
    store.saveSettings(ChatSettings(baseUrl=ENDPOINT302,model="deepseek-fixture",memoryEnabled=false,contextTokens=65536,temperature=TEMP302))
    val thread=store.newChat().copy(title="Max 302",draft=CLIMATE_PROMPT_302,
        messages=listOf(ChatMessage("user",TOPIC_PRIVATE),ChatMessage("assistant","Prior text.")))
    store.saveChat(thread)
    val user=ChatMessage("user",CLIMATE_PROMPT_302)
    val req=GenerationRequest(thread,thread.messages+user,thread.title,true,
        ChatSettings(baseUrl=ENDPOINT302,model="deepseek-fixture",memoryEnabled=false,contextTokens=65536,temperature=TEMP302),
        ApiConfig(ENDPOINT302,KEY302),"max",false,"",memoryEndpoint=ENDPOINT302,modelDirectedTools=true)
    val ledger=GenerationLedger()
    val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
    val events=ArrayList<String>()
    var calls=0
    var emittedErrors:Throwable?=null
    fun <T> guarded(block:()->T):T = try{block()}catch(e:Throwable){emittedErrors=e;throw e}
    GenerationWorkerExecution.run(ledger,job,{GenerationWorkerStorage(store)}){storage->
        GenerationRunner.run(ledger,job,GenerationBackend(
            save=storage::save,scopeCheck=storage::scopeCheck,readImage={error("No image expected")},committed={},
            stream={_,_,_,_->error("Unexpected generic adapter")},elapsedMillis=System::currentTimeMillis,
            streamInfo={r,m,effort,_,info,emit-> guarded{
                events.add("model");calls++
                check(effort=="max"&&r.settings.temperature==TEMP302&&r.settings.model=="deepseek-fixture")
                val wire=m.joinToString("\n"){it.text}
                check(CLIMATE_PROMPT_302 in wire&&TOPIC_PRIVATE in wire&&KEY302 !in wire)
                if(calls>1)check(sources302.all{it.snippet in wire})
                if(calls==3)check(wire.contains("Actual local calculator results")&&exact302.all{it in wire})
                info(ApiResponseInfo(sentReasoning=effort,sentTemperature=TEMP302))
                val reply=when(calls){1->search302;2->calc302;3->final302;else->error("Unexpected additional model call")}
                reply.chunked(13).forEach(emit);null
            }},
            search={q,_,_->guarded{
                val index=queries302.indexOf(q);check(index>=0&&TOPIC_PRIVATE !in q&&KEY302 !in q)
                events.add("search-$index");listOf(sources302[index])
            }},
            planInfo={_,_,_,_,_,_->error("Unexpected planner in baseline literal route")},
            calculatorAvailable={true},
            modelCalculate={expression,_->guarded{
                val index=expressions302.indexOf(expression);check(index>=0)
                events.add("calc-$index");CalculatorOutcome.Value(exact302[index],"1",exact302[index],true)
            }},
            createArtifact={error("Baseline literal route must not reach file writer")},
            partialSink=ChatGenerationCheckpoint(store,req,job.assistantId)))
    }
    emittedErrors?.let{throw it}
    val terminal=checkNotNull(ledger.snapshot(thread.id))
    check(!terminal.busy&&terminal.committed&&terminal.failure==null){terminal.failure.orEmpty()}
    check(events==listOf("model","search-0","search-1","model","calc-0","calc-1","calc-2","model")){events}
    val last=checkNotNull(store.getChat(thread.id)).messages.last()
    check(final302 in last.text&&last.generatedChatArtifacts().isEmpty())
    check(last.answerPassport?.requestedReasoning=="max"&&last.webSources.size==2)
    println("PASS exact released literal: artifact parser misses explicit trailing Word+CSV. A valid synthetic path has 3 model calls and 2 searches, with 1 model-selected batch of 3 actual calculator operations between calls 2 and 3. It does not enter the real file writer. This matches the API/search shape, NOT proof of the phone's tool selection or file origin.")
}

fun main(){
    val temp=Files.createTempDirectory("spark-302-critic").toFile()
    val ctx=Context(File(temp,"nb").apply{mkdirs()},File(temp,"cache").apply{mkdirs()},NoResolver302)
    try{baselineTrace302(ctx)}finally{temp.deleteRecursively()}
}
