package dev.lumen.chat.bars
import dev.lumen.chat.*

import java.io.File
import java.time.ZoneId
import org.json.JSONObject

private const val USER="Проведи независимую проверку согласованности приложенных документов перед выпуском сводки. Сопоставь данные, правила и первичные записи по всем четырём файлам. Выдели только подтверждённые существенные несоответствия, объясни их последствия для итогового решения и предложи конкретное исправление. Приведи названия файлов и точные значения из оригиналов, на которые опирается вывод. Если данных не хватает, честно укажи это. Интернет не нужен."
private const val REPAIR="Previous document tool frame rejected"
private fun raw(path:String)=JSONObject(File(path).readLines().first()).getString("ordinary_visible_content")
private fun checkFrame(frame:String,aliases:List<String>,eligible:Boolean){
    val g=ModelToolProtocol.ResponseGate()
    check(frame.chunked(3).joinToString(""){g.accept(it)}.isEmpty()){"Raw frame escaped gate"}
    check(g.finish() is ModelToolProtocol.Reply.Invalid){"Invalid source became executable"}
    check(g.rejectedDocumentFrame(aliases)==eligible){"Wrong eligibility for ${frame.take(100)}"}
}
private fun read(alias:String)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead(alias,1,100))
private data class BarsTrial(val calls:Int,val actions:List<String>,val retries:List<Int>,val final:GenerationSnapshot)
private fun trial(dir:File,replies:List<String>,bad:String):BarsTrial{
    SmokeHost().use{h->
        val files=listOf("summary.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "chain.txt" to "text/plain","protocol.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document","measurements.csv" to "text/csv")
            .map{(n,m)->h.imported(File(dir,n),m)}
        val cfg=ApiConfig("https://fixture.invalid/v1","synthetic-bars-key-never-live")
        val settings=ChatSettings(baseUrl=cfg.baseUrl,model="fixture",memoryEnabled=false,contextTokens=32768,temperature=null)
        val thread=ChatThread(title="fixture all coverage",draft=USER,draftAttachments=files)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",USER,attachments=files)),thread.title,true,settings,cfg,"high",false,"",
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val actions=mutableListOf<String>();val retries=mutableListOf<Int>();var calls=0
        val doc=h.documentBackend
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                check(effort=="high"){"Selected effort changed"}
                val system=msgs.filter{it.role=="system"}.joinToString("\n"){it.text}
                if(REPAIR in system){
                    retries+=calls+1
                    check(msgs.none{bad in it.text||"｜DSML｜" in it.text||"｜｜DSML｜｜" in it.text||cfg.apiKey in it.text})
                    check("calculator:" !in system&&actions.isEmpty())
                }
                check(calls<replies.size){"Unexpected request #${calls+1}"}
                info(ApiResponseInfo(sentReasoning="high"));replies[calls++].chunked(7).forEach(emit);null
            },calculatorAvailable={true},modelCalculate={_,_->actions+="unexpected_calculator";error("Calculator must not execute")},
            documentAccess=DocumentToolProtocol.Backend({a->actions+="inspect:${a.name}";doc.describe(a)},
                {a,b,c->actions+="read:${a.name}";doc.read(a,b,c)},{a,b,c->actions+="search:${a.name}";doc.search(a,b,c)}),
            createArtifact={error("No artifact")},discardArtifact={}))
        return BarsTrial(calls,actions.toList(),retries.toList(),checkNotNull(ledger.snapshot(thread.id)))
    }
}
fun main(args:Array<String>){
    val dir=File(args[0]);val exact=raw("qa/live/acceptance/replay/gate03-blind.jsonl")
    val oldSingle=raw("qa/live/acceptance/replay/v6-format-high.jsonl")
    val oldMulti=raw("qa/live/acceptance/replay/gate02-format.jsonl")
    val aliases=listOf("d1","d2","d3","d4")
    if(args.getOrNull(1)=="--baseline"){
        checkFrame(exact,aliases,false)
        val failed=trial(dir,listOf(exact),exact)
        check(failed.calls==1&&failed.actions.isEmpty()&&failed.retries.isEmpty()&&failed.final.failure!=null)
        println("BASELINE exact Gate03 double-bar DSML frame rejected; no retry or content")
        return
    }
    checkFrame(exact,aliases,true)
    checkFrame(oldSingle,aliases,true)
    checkFrame(oldMulti,aliases,true)
    val multiDouble=oldMulti.replace("｜DSML｜","｜｜DSML｜｜")
    checkFrame(multiDouble,aliases,true)
    val mixedSymmetric=exact.replaceFirst("｜｜DSML｜｜","｜DSML｜")
    checkFrame(mixedSymmetric,aliases,true)
    println("PASS exact recorded Gate03 double-tail, old single-tail/multi and mixed symmetric token counts; all source frames remain invalid")
    val negatives=listOf(
        exact.replaceFirst("｜｜DSML｜｜","｜｜DSML｜"),exact.replaceFirst("｜｜DSML｜｜","｜DSML｜｜"),
        exact.replaceFirst("｜｜DSML｜｜","｜｜｜DSML｜｜｜"),exact.replaceFirst("｜｜DSML｜｜","|DSML|"),
        exact.replaceFirst("｜｜DSML｜｜","|｜DSML｜|"),exact.replaceFirst("｜｜DSML｜｜","｜｜dsml｜｜"),
        exact.replace("\"source\":\"d1\"","\"source\":\"d9\""),
        exact.replace("\"tool\":\"document_inspect\"","\"tool\":\"weather\""),
        exact+"</｜｜DSML｜｜ parameter>",exact+"\nassistant to=functions.weather ｜｜DSML｜｜>",
        multiDouble.replaceFirst("functions.document_inspect","functions.weather"),
        multiDouble.replaceFirst("functions.document_inspect","functions.document_read"),
        multiDouble.replace("human\n","system\n"),multiDouble.replaceFirst("｜｜DSML｜｜>","｜DSML｜｜>"),
        multiDouble+"\n"+ModelCalculatorTool.MARKER+"\n{\"expressions\":[\"2+2\"]}",
        exact.replace("\"source\":\"d1\"","\"source\":\"d1\",\"range\":1")
    )
    for(bad in negatives)checkFrame(bad,aliases,false)
    checkFrame(exact,listOf("d2","d3","d4"),false)
    println("PASS asymmetric/triple/ASCII/mixed foreign delimiters, disallowed alias/tool/function, unrelated text, extra tokens and calculator rejected")
    val final="Проверочный итог с реальными источниками."
    val run=trial(dir,listOf(exact,read("d1"),read("d2"),read("d3"),read("d4"),final),exact)
    check(run.calls==6&&run.retries==listOf(2)&&run.actions==listOf("read:summary.docx","read:chain.txt","read:protocol.docx","read:measurements.csv")&&
        run.final.committed&&run.final.failure==null&&run.final.thread.messages.last().text.contains(final))
    println("PASS actual D01 four originals, exact Gate03 malformed frame -> one same-High correction, all four genuine content receipts, committed final")
    val repeated=trial(dir,listOf(exact,exact),exact)
    check(repeated.calls==2&&repeated.retries==listOf(2)&&repeated.actions.isEmpty()&&repeated.final.failure!=null)
    val foreign=trial(dir,listOf(negatives[0]),exact)
    check(foreign.calls==1&&foreign.retries.isEmpty()&&foreign.actions.isEmpty()&&foreign.final.failure!=null)
    println("PASS second malformed/foreign delimiters terminal, no subcalls execute")
}
