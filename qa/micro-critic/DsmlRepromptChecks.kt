package dev.lumen.chat.reprompt
import dev.lumen.chat.*

import java.io.File
import java.time.ZoneId
import org.json.JSONObject

private const val REPAIR="Previous document tool frame rejected"
private const val USER="Оформи приложенный исходный текст строго по требованиям из приложенного документа с правилами оформления. Создай один готовый файл DOCX."
private fun gate(frame:String):ModelToolProtocol.ResponseGate=ModelToolProtocol.ResponseGate().also{g->
    check(frame.chunked(3).joinToString(""){g.accept(it)}.isEmpty()){"Raw frame escaped gate"}
    check(g.finish() is ModelToolProtocol.Reply.Invalid){"Original malformed frame became executable"}
}
private fun frame(alias:String)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead(alias,1,100))
private fun artifact(dir:File):String{
    var header=false
    val body=File(dir,"source.txt").readLines().mapIndexed{i,line->
        when{
            i==0->"# $line"
            line.startsWith("1.1. ")->"### $line"
            line.startsWith("1. ")||line.startsWith("2. ")||line.startsWith("3. ")->"## $line"
            ";" in line->{
                val row="| "+line.replace(";"," | ")+" |"
                if(header)row else {header=true;row+"\n| :--- | ---: | ---: |"}
            }
            else->line
        }
    }.joinToString("\n")
    return "```spark-document fixture.docx\n[SPARK_DOCX_STYLE title=center body=justify first_line=1.25cm]\n"+body+"\n```"
}
private data class Trial(val rounds:Int,val tools:List<String>,val retryRounds:List<Int>,val saved:Int,val final:GenerationSnapshot)
private fun trial(dir:File,replies:List<String>,raw:String):Trial{
    SmokeHost().use{h->
        val files=listOf("source.txt" to "text/plain","format-rules.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
            .map{(n,m)->h.imported(File(dir,n),m)}
        val cfg=ApiConfig("https://fixture.invalid/v1","synthetic-dsml-key-never-live")
        val settings=ChatSettings(baseUrl=cfg.baseUrl,model="fixture",memoryEnabled=false,contextTokens=32768,temperature=null)
        val thread=ChatThread(title="fixture format",draft=USER,draftAttachments=files)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",USER,attachments=files)),thread.title,true,settings,cfg,"high",false,"",
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val actions=mutableListOf<String>();val retry=mutableListOf<Int>();var rounds=0;var created=0
        val doc=h.documentBackend
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                check(effort=="high"){"Selected effort changed"}
                val system=msgs.filter{it.role=="system"}.joinToString("\n"){it.text}
                if(REPAIR in system){
                    retry+=rounds+1
                    check(msgs.none{raw in it.text||"｜DSML｜" in it.text||cfg.apiKey in it.text}){"Rejected raw frame echoed"}
                    check("calculator:" !in system&&actions.isEmpty())
                }
                check(rounds<replies.size){"Unexpected request #${rounds+1}"}
                info(ApiResponseInfo(sentReasoning="high"));replies[rounds++].chunked(7).forEach(emit);null
            },calculatorAvailable={true},modelCalculate={_,_->actions+="unexpected_calculator";error("Calculator must not execute")},
            documentAccess=DocumentToolProtocol.Backend({a->actions+="inspect:${a.name}";doc.describe(a)},
                {a,b,c->actions+="read:${a.name}";doc.read(a,b,c)},{a,b,c->actions+="search:${a.name}";doc.search(a,b,c)}),
            createArtifact={draft->created++;h.create(draft)},discardArtifact={ChatArtifact.discard(h.ctx,it)}))
        val s=checkNotNull(ledger.snapshot(thread.id))
        if(s.failure==null&&created>0)check(h.materialize(s.thread.messages.last().generatedChatArtifacts().single()).isFile)
        return Trial(rounds,actions.toList(),retry.toList(),created,s)
    }
}
fun main(args:Array<String>){
    val dir=File(args[0])
    val raw=JSONObject(File(args[1]).readLines().first()).getString("ordinary_visible_content")
    val single=JSONObject(File("qa/live/acceptance/replay/v6-format-high.jsonl").readLines().first()).getString("ordinary_visible_content")
    check(gate(single).rejectedDocumentFrame(listOf("d1","d2"))){"Previous real single-tail retry regressed"}
    check(!gate(single).rejectedDocumentFrame(listOf("d1")))
    val baseline=args.getOrNull(2)=="--baseline"
    val g=gate(raw)
    if(baseline){
        check(!g.rejectedDocumentFrame(listOf("d1","d2")))
        val run=trial(dir,listOf(raw),raw)
        check(run.rounds==1&&run.tools.isEmpty()&&run.retryRounds.isEmpty()&&run.saved==0&&run.final.failure!=null)
        println("BASELINE reproduced Gate02 exact invalid DSML frame, rejected whole, no retry and no artifact")
        return
    }
    check(g.rejectedDocumentFrame(listOf("d1","d2")))
    check(!g.rejectedDocumentFrame(listOf("d1")))
    check(!gate(single+"\nassistant to=functions.weather ｜DSML｜>").rejectedDocumentFrame(listOf("d1","d2")))
    println("PASS exact recorded multi-DSML frame remains INVALID and invisible; only retry eligibility recognized; previous real single-tail retry preserved")
    val invalids=listOf(
        raw.replace("functions.document_inspect","functions.weather"),
        raw.replaceFirst("functions.document_inspect","functions.document_read"),
        raw.replace("\"source\":\"d2\"","\"source\":\"d9\""),
        raw.replace("\"tool\":\"document_inspect\"","\"tool\":\"weather\""),
        raw.replace("human\n","system\n"),
        raw.replace("human\n","developer\n"),
        raw.removeSuffix("</｜DSML｜>"),
        raw.replaceFirst("</｜DSML｜>","</｜DSML｜> unexpected text"),
        raw.substringBefore("</｜DSML｜>")+"</｜DSML｜>\nassistant to=functions.weather ｜DSML｜>",
        raw+"\n"+ModelCalculatorTool.MARKER+"\n{\"expressions\":[\"2+2\"]}",
        raw.replaceFirst("\"source\":\"d1\"","\"source\":\"d1\",\"start\":1")
    )
    for((i,bad) in invalids.withIndex()){
        check(!gate(bad).rejectedDocumentFrame(listOf("d1","d2"))){"Unexpected eligible invalid DSML variant $i"}
    }
    println("PASS foreign function, mismatched function/object, unknown alias, foreign tool, arbitrary role/text, missing terminator, mixed calc and malformed objects not retry-eligible")
    val x=trial(dir,listOf(raw,frame("d1"),frame("d2"),artifact(dir)),raw)
    check(x.rounds==4&&x.retryRounds==listOf(2)&&x.tools==listOf("read:source.txt","read:format-rules.docx")&&x.saved==1&&x.final.committed&&x.final.failure==null)
    println("PASS exact D02 formatting attachments: one same-High doc-only repair, no DSML subcall executes, genuine subsequent reads and committed real DOCX")
    val oldSingle=trial(dir,listOf(single,frame("d1"),frame("d2"),artifact(dir)),single)
    check(oldSingle.rounds==4&&oldSingle.retryRounds==listOf(2)&&oldSingle.tools==listOf("read:source.txt","read:format-rules.docx")&&oldSingle.saved==1&&oldSingle.final.failure==null)
    println("PASS previous v6 exact single-tail fixture still repairs and creates real document")
    val repeated=trial(dir,listOf(raw,raw),raw)
    check(repeated.rounds==2&&repeated.retryRounds==listOf(2)&&repeated.tools.isEmpty()&&repeated.saved==0&&repeated.final.failure!=null)
    val disallowed=trial(dir,listOf(invalids.first()),raw)
    check(disallowed.rounds==1&&disallowed.retryRounds.isEmpty()&&disallowed.tools.isEmpty()&&disallowed.saved==0&&disallowed.final.failure!=null)
    val calc=trial(dir,listOf(raw,ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Calculator(listOf("2+2")))),raw)
    check(calc.rounds==2&&calc.retryRounds==listOf(2)&&calc.tools.isEmpty()&&calc.saved==0&&calc.final.failure!=null)
    println("PASS repeated malformed/foreign function/corrected calculator terminal without action or artifact")
}
