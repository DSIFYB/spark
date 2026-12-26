package dev.lumen.chat

import org.json.JSONObject
import java.io.File
import java.time.ZoneId

private const val REPAIR="Previous document tool frame rejected"
private val marker=ModelToolProtocol.MARKER
private const val OPEN="<tool calls>\n"
private const val CLOSE="\n</tool calls>"
private val aliases=listOf("d1","d2","d3","d4")
private fun checkFrame(text:String,eligible:Boolean,selected:List<String> = aliases) {
    // All possible two-delta splits, including empty prefix/suffix, and all
    // fixed chunk lengths ensure exact SSE fragmentation invariance.
    for(split in 0..text.length){
        val g=ModelToolProtocol.ResponseGate()
        val shown=g.accept(text.take(split))+g.accept(text.drop(split))
        val r=g.finish()
        check(r !is ModelToolProtocol.Reply.Call){"Unexpected executable rejected frame: "+text.take(180)}
        check(g.rejectedDocumentFrame(selected)==eligible){"Incorrect repair classification at $split: "+text.take(180)}
        if(eligible)check(shown.isEmpty()&&r is ModelToolProtocol.Reply.Invalid&&!r.message.contains("калькулятор",true))
    }
}
private fun canonical(alias:String,start:Int=1,end:Int=40)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead(alias,start,end))
private data class Trial(val calls:Int,val actions:List<String>,val retries:List<Int>,val final:GenerationSnapshot)
private fun trial(dir:File,user:String,replies:List<String>,malformed:String):Trial {
    SmokeHost().use{h->
        val files=listOf("chain.txt" to "text/plain","measurements.csv" to "text/csv",
            "protocol.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "summary.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
            .map{(n,m)->h.imported(File(dir,n),m)}
        val cfg=ApiConfig("https://fixture.invalid/v1","synthetic-wrapper-key-never-live")
        val settings=ChatSettings(baseUrl=cfg.baseUrl,model="fixture",memoryEnabled=false,contextTokens=32768,temperature=null)
        val thread=ChatThread(title="fixture audit",draft=user,draftAttachments=files)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",user,attachments=files)),thread.title,true,settings,cfg,
            "high",false,"",modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var calls=0
        val actions=mutableListOf<String>();val retry=mutableListOf<Int>()
        val doc=h.documentBackend
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,
            localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                check(effort=="high")
                val system=msgs.filter{it.role=="system"}.joinToString("\n"){it.text}
                if(REPAIR in system){
                    retry+=calls+1
                    check(msgs.none{malformed in it.text||cfg.apiKey in it.text}){"Rejected raw frame or key echoed"}
                    check("calculator:" !in system)
                    // Two real document receipts remain available in the
                    // corrective turn, but no receipt from rejected d3 exists.
                    check(msgs.any{"chain.txt" in it.text}&&msgs.any{"measurements.csv" in it.text})
                }
                check(calls<replies.size){"Unexpected request #${calls+1}"}
                info(ApiResponseInfo(sentReasoning="high"));replies[calls++].chunked(7).forEach(emit);null
            },calculatorAvailable={true},modelCalculate={_,_->actions+="unexpected_calculator";error("Calculator must not execute")},
            documentAccess=DocumentToolProtocol.Backend({a->actions+="inspect:${a.name}";doc.describe(a)},
                {a,b,c->actions+="read:${a.name}";doc.read(a,b,c)},{a,b,c->actions+="search:${a.name}";doc.search(a,b,c)})))
        return Trial(calls,actions.toList(),retry.toList(),checkNotNull(ledger.snapshot(thread.id)))
    }
}
fun main(args:Array<String>){
    val fixture=File(args[0]);val transcript=File(args[1]).readLines().map{JSONObject(it).getString("ordinary_visible_content")}
    val cases=org.json.JSONArray(File(args[2]).readText())
    val prompt=(0 until cases.length()).map{cases.getJSONObject(it)}.single{it.getString("id")=="D01"}.getString("prompt")
    check(transcript.size==3)
    val raw=transcript[2]
    check(raw==OPEN+marker+"\n{\"start\":1,\"end\":40,\"source\":\"d3\",\"tool\":\"document_read\"}"+CLOSE)
    checkFrame(raw,true)
    for(chunk in 1..raw.length){
        val g=ModelToolProtocol.ResponseGate()
        check(raw.chunked(chunk).joinToString(""){g.accept(it)}.isEmpty())
        check(g.finish() is ModelToolProtocol.Reply.Invalid&&g.rejectedDocumentFrame(aliases))
    }
    // Truncation before completion is never repairable.
    for(n in 0 until raw.length){
        val g=ModelToolProtocol.ResponseGate();val part=raw.take(n);g.accept(part)
        check(g.finish() !is ModelToolProtocol.Reply.Call&&!g.rejectedDocumentFrame(aliases))
    }
    checkFrame(raw,false,listOf("d1","d2"))
    val negatives=listOf(
        raw.replace("d3","d9"),raw.replace("\"end\":40","\"end\":0"),
        raw.replace("\"end\":40","\"end\":40,\"end\":40"),
        raw.replace("\"tool\":\"document_read\"","\"tool\":\"document_read\",\"path\":\"/private\""),
        raw.replace("\"tool\":\"document_read\"","\"tool\":\"calculator\""),
        raw.replace("\"tool\":\"document_read\"","\"tool\":\"weather\""),
        raw.replace("\"tool\":\"document_read\"","\"tool\":\"document_read\",\"arguments\":{}"),
        OPEN+marker+"\n{\"tool\":\"calculator\",\"expressions\":[\"2+2\"]}"+CLOSE,
        OPEN+marker+"\n{\"source\":\"d3\",\"start\":1,\"end\":40}"+CLOSE,
        OPEN+marker+CLOSE,OPEN+marker+"\n"+CLOSE,
        raw.replace(CLOSE,""),raw.replace("</tool calls>","</tool_call>"),
        raw+"\nThe requested value is 1.",raw+"\n"+canonical("d1"),
        raw.replace(CLOSE,"\n"+canonical("d1")+CLOSE),raw.replace(CLOSE,"\n{}"+CLOSE),
        raw.replace(CLOSE,"\n</｜DSML｜>"+CLOSE),
        raw.replace(OPEN,"<tool calls attr=\"x\">\n"),raw.replace(OPEN,"<tool calls>\r\n"),
        raw.replace("tool_read_not_present","unused").replace("\"start\":1","\"start\":1\n"),
        "Пример:\n"+raw,raw+"\n</tool calls>"
    )
    negatives.forEach{checkFrame(it,false)}
    for(text in listOf("<tool calls> literal example","<tool calls>\nNot a reserved marker.","<html>body</html>","<tool calls>","<tool","Ordinary text.")){
        val g=ModelToolProtocol.ResponseGate();val shown=text.chunked(1).joinToString(""){g.accept(it)}
        val r=g.finish() as ModelToolProtocol.Reply.Answer
        check(r.text==text&&text.startsWith(shown)&&!g.rejectedDocumentFrame(aliases))
    }
    val valid=canonical("d3")
    val validGate=ModelToolProtocol.ResponseGate();check(validGate.accept(valid).isEmpty())
    check(validGate.finish()==ModelToolProtocol.Reply.Call(ModelToolProtocol.Tool.DocumentRead("d3",1,40)))
    println("PASS 1: recorded frame and every SSE split held and invalid; exact doc-only repair eligibility, strict negative/partial/prose/valid-frame cases")

    val corrected=canonical("d3")+""
    val x=trial(fixture,prompt,transcript+listOf(corrected,canonical("d4"),"Файлы проверены по подтверждённым фрагментам."),raw)
    check(x.calls==6&&x.retries==listOf(4)&&x.actions==listOf("read:chain.txt","read:measurements.csv","read:protocol.docx","read:summary.docx")&&x.final.failure==null&&x.final.committed){x.toString()}
    // If the corrective response changes tool or access scope: no action.
    val reject=trial(fixture,prompt,transcript+listOf(canonical("d9")),raw)
    check(reject.calls==4&&reject.retries==listOf(4)&&reject.actions==listOf("read:chain.txt","read:measurements.csv")&&reject.final.failure!=null)
    val mixed=trial(fixture,prompt,transcript.take(2)+listOf(raw.replace(CLOSE,"\n"+canonical("d1")+CLOSE)),raw)
    check(mixed.calls==3&&mixed.retries.isEmpty()&&mixed.actions==listOf("read:chain.txt","read:measurements.csv")&&mixed.final.failure?.contains("калькулятор",true)==false)
    val repeat=trial(fixture,prompt,transcript+listOf(raw),raw)
    check(repeat.calls==4&&repeat.retries==listOf(4)&&repeat.actions==listOf("read:chain.txt","read:measurements.csv")&&repeat.final.failure!=null)
    println("PASS 2: actual GenerationRunner two prior receipts, same High one doc-only correction then genuine third/fourth reads; unauthorized/mixed/repeated wrapper fail closed")
}
