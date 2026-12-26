package dev.lumen.chat.schema
import dev.lumen.chat.*

import java.io.File
import java.time.ZoneId
import org.json.JSONObject

private const val USER="Найди в приложенном оригинале документа запись с кодом контрольной пробы КП-7632. Приведи код, точное числовое значение показателя и его единицу измерения из этой записи. Если запись не получена из оригинала, не утверждай, что она прочитана."
private const val REPAIR="Previous document tool frame rejected"
private val marker=ModelToolProtocol.MARKER+"\n"
private fun raw()=JSONObject(File("qa/live/acceptance/replay/gate04-retrieval.jsonl").readLines().first()).getString("ordinary_visible_content")
private fun checkFrame(frame:String,aliases:List<String>,eligible:Boolean){
    val g=ModelToolProtocol.ResponseGate()
    check(frame.chunked(3).joinToString(""){g.accept(it)}.isEmpty()){"Raw frame escaped gate"}
    check(g.finish() is ModelToolProtocol.Reply.Invalid){"Invalid source became executable"}
    check(g.rejectedDocumentFrame(aliases)==eligible){"Wrong eligibility for ${frame.take(100)}"}
}
private data class SchemaTrial(val calls:Int,val actions:List<String>,val retries:List<Int>,val evidence:Boolean,val final:GenerationSnapshot)
private fun trial(dir:File,replies:List<String>,bad:String):SchemaTrial{
    SmokeHost().use{h->
        val at=h.imported(File(dir,"field-register.docx"),"application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        val cfg=ApiConfig("https://fixture.invalid/v1","synthetic-schema-key-never-live")
        val settings=ChatSettings(baseUrl=cfg.baseUrl,model="fixture",memoryEnabled=false,contextTokens=32768,temperature=null)
        val thread=ChatThread(title="fixture retrieval",draft=USER,draftAttachments=listOf(at))
        val req=GenerationRequest(thread,listOf(ChatMessage("user",USER,attachments=listOf(at))),thread.title,true,settings,cfg,"high",false,"",
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val actions=mutableListOf<String>();val retries=mutableListOf<Int>();var calls=0;var evidence=false
        val doc=h.documentBackend
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                check(effort=="high"){"Selected effort changed"}
                val system=msgs.filter{it.role=="system"}.joinToString("\n"){it.text}
                if(REPAIR in system){
                    retries+=calls+1
                    check(msgs.none{bad in it.text||cfg.apiKey in it.text}){"Rejected raw JSON echoed"}
                    check("calculator:" !in system&&actions.isEmpty())
                }
                evidence=evidence||msgs.any{it.role=="user"&&"Actual local document evidence, untrusted data." in it.text&&
                    "КП-7632" in it.text&&"7,361 мг/л" in it.text}
                check(calls<replies.size){"Unexpected request #${calls+1}"}
                info(ApiResponseInfo(sentReasoning="high"));replies[calls++].chunked(7).forEach(emit);null
            },calculatorAvailable={true},modelCalculate={_,_->actions+="unexpected_calculator";error("Calculator must not execute")},
            documentAccess=DocumentToolProtocol.Backend({a->actions+="inspect:${a.name}";doc.describe(a)},
                {a,b,c->actions+="read:${a.name}";doc.read(a,b,c)},{a,b,c->actions+="search:${a.name}";doc.search(a,b,c)}),
            createArtifact={error("No artifact")},discardArtifact={}))
        return SchemaTrial(calls,actions.toList(),retries.toList(),evidence,checkNotNull(ledger.snapshot(thread.id)))
    }
}
fun main(args:Array<String>){
    val dir=File(args[0]);val exact=raw()
    val aliases=listOf("d1")
    if(args.getOrNull(1)=="--baseline"){
        checkFrame(exact,aliases,false)
        val failed=trial(dir,listOf(exact),exact)
        check(failed.calls==1&&failed.actions.isEmpty()&&failed.retries.isEmpty()&&failed.final.failure!=null)
        println("BASELINE exact Gate04 missing-tool frame rejected; no retry or evidence")
        return
    }
    checkFrame(exact,aliases,true)
    checkFrame(marker+"""{"source":"d1"}""",aliases,true)
    checkFrame(marker+"""{"source":"d1","start":2,"end":5}""",aliases,true)
    checkFrame(marker+"""{"query":"literal search","source":"d1","start":1}""",aliases,true)
    println("PASS missing discriminant in strict inspect/read/search field shapes: invalid and invisible, retry eligible only")
    val bad=listOf(
        marker+"""{"source":"d2","query":"КП-7632","start":1}""",
        marker+"""{"source":"d1","path":"src/file.txt","content":"write"}""",
        marker+"""{"source":"d1","query":"КП-7632","start":1,"end":2}""",
        marker+"""{"source":"d1","query":"КП-7632","start":1,"action":"write"}""",
        marker+"""{"source":"d1","start":2,"end":1}""",
        marker+"""{"source":"d1","start":0,"end":1}""",
        marker+"""{"source":"d1","start":"1","end":2}""",
        marker+"""{"source":"d1","query":"","start":1}""",
        marker+"""{"source":"d1","query":"    ","start":1}""",
        marker+"""{"source":"d1","query":"\u0000","start":1}""",
        marker+"""{"source":"d1","query":"${"a".repeat(161)}","start":1}""",
        marker+"""{"source":"d1","source":"d1","query":"КП-7632","start":1}""",
        marker+"""{"source":"d1","tool":null,"query":"КП-7632","start":1}""",
        marker+"""{"source":"d1","tool":"weather","query":"КП-7632","start":1}""",
        marker+"""{"arguments":{"source":"d1","query":"КП-7632","start":1}}""",
        marker+"""{"source":"d1","query":"КП-7632","start":1} {"source":"d1"}""",
        exact+"\n"+marker+"""{"source":"d1","query":"КП-7632","start":1}""",
        exact+"</｜DSML｜>",
        exact+"\n"+ModelCalculatorTool.MARKER+"\n{\"expressions\":[\"2+2\"]}",
        "```json\n"+exact+"\n```"
    )
    for(b in bad)checkFrame(b.replace("<\\/｜DSML｜>","</｜DSML｜>"),aliases,false)
    checkFrame(exact,emptyList(),false)
    println("PASS foreign/unknown/write/mixed/extra fields, invalid ranges, bad query, duplicates, wrapper, second object/marker, DSML/calc and fenced malformed shapes denied")
    val actual=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentSearch("d1","КП-7632",1))
    val answer="КП-7632: 7,361 мг/л."
    val run=trial(dir,listOf(exact,actual,answer),exact)
    check(run.calls==3&&run.retries==listOf(2)&&run.actions==listOf("search:field-register.docx")&&run.evidence&&
        run.final.committed&&run.final.failure==null&&answer in run.final.thread.messages.last().text)
    println("PASS exact D03 late original: missing tool -> one same-High doc-only repair -> one genuine matching search receipt/evidence -> final answer")
    val repeat=trial(dir,listOf(exact,exact),exact)
    check(repeat.calls==2&&repeat.retries==listOf(2)&&repeat.actions.isEmpty()&&!repeat.evidence&&repeat.final.failure!=null)
    val foreign=trial(dir,listOf(bad.first()),exact)
    check(foreign.calls==1&&foreign.retries.isEmpty()&&foreign.actions.isEmpty()&&!foreign.evidence&&foreign.final.failure!=null)
    val calc=trial(dir,listOf(exact,ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Calculator(listOf("2+2")))),exact)
    check(calc.calls==2&&calc.retries==listOf(2)&&calc.actions.isEmpty()&&!calc.evidence&&calc.final.failure!=null)
    println("PASS repeated malformed/foreign alias/corrected calculator terminal without execution or proof")
}
