package dev.lumen.chat.wrapper
import dev.lumen.chat.*

import java.io.File
import java.time.ZoneId
import org.json.JSONObject

private const val REPAIR="Previous document tool frame rejected"
private const val USER="Оформи приложенный исходный текст строго по требованиям из приложенного документа с правилами оформления. Создай один готовый файл DOCX."
private val marker=ModelToolProtocol.MARKER
private fun read(alias:String,start:Int=1,end:Int=100)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead(alias,start,end))
private fun inspect(alias:String)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentInspect(alias))
private fun search(alias:String,q:String)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentSearch(alias,q,1))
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
private data class WrapperTrial(val calls:Int,val actions:List<String>,val retries:List<Int>,val saved:Int,val final:GenerationSnapshot)
private fun trial(dir:File,replies:List<String>,malformed:List<String>):WrapperTrial{
    SmokeHost().use{h->
        val files=listOf("source.txt" to "text/plain","format-rules.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
            .map{(n,m)->h.imported(File(dir,n),m)}
        val cfg=ApiConfig("https://fixture.invalid/v1","synthetic-wrapper-key-never-live")
        val settings=ChatSettings(baseUrl=cfg.baseUrl,model="fixture",memoryEnabled=false,contextTokens=32768,temperature=null)
        val thread=ChatThread(title="fixture format",draft=USER,draftAttachments=files)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",USER,attachments=files)),thread.title,true,settings,cfg,"high",false,"",
            modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger(); val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        val actions=mutableListOf<String>();val retry=mutableListOf<Int>();var calls=0;var created=0
        val doc=h.documentBackend
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("No image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                check(effort=="high"){"Selected effort changed"}
                val system=msgs.filter{it.role=="system"}.joinToString("\n"){it.text}
                if(REPAIR in system){
                    retry+=calls+1
                    check(msgs.none{m->malformed.any{it in m.text}||cfg.apiKey in m.text}){"Rejected raw frame echoed"}
                    check("calculator:" !in system)
                }
                check(calls<replies.size){"Unexpected request #${calls+1}"}
                info(ApiResponseInfo(sentReasoning="high"));replies[calls++].chunked(7).forEach(emit);null
            },calculatorAvailable={true},modelCalculate={_,_->actions+="unexpected_calculator";error("Calculator must not execute")},
            documentAccess=DocumentToolProtocol.Backend({a->actions+="inspect:${a.name}";doc.describe(a)},
                {a,b,c->actions+="read:${a.name}";doc.read(a,b,c)},{a,b,c->actions+="search:${a.name}";doc.search(a,b,c)}),
            createArtifact={draft->created++;h.create(draft)},discardArtifact={ChatArtifact.discard(h.ctx,it)}))
        val s=checkNotNull(ledger.snapshot(thread.id))
        if(s.failure==null&&created>0)check(h.materialize(s.thread.messages.last().generatedChatArtifacts().single()).isFile)
        return WrapperTrial(calls,actions.toList(),retry.toList(),created,s)
    }
}
private fun gate(text:String,chunk:Int=3):Pair<ModelToolProtocol.ResponseGate,String>{
    val g=ModelToolProtocol.ResponseGate()
    val shown=text.chunked(chunk).joinToString(""){g.accept(it)}
    return g to shown
}
fun main(args:Array<String>){
    val dir=File(args[0]);val mode=args[1]
    val observed=File("qa/live/acceptance/replay/gate05-format.jsonl").readLines().map{JSONObject(it).getString("ordinary_visible_content")}
    check(observed.size==5)
    val multi=observed[0];val wrapper=observed[4];val malformed=listOf(multi,wrapper)
    val selected=listOf("d1","d2")
    if(mode=="--baseline"){
        val (g,shown)=gate(wrapper)
        check(g.finish() is ModelToolProtocol.Reply.Invalid&&!g.rejectedDocumentFrame(selected))
        val x=trial(dir,observed,malformed)
        check(x.calls==5&&x.actions==listOf("inspect:source.txt","read:source.txt","inspect:format-rules.docx")&&x.retries==listOf(2)&&x.saved==0&&x.final.failure!=null)
        println("BASELINE actual Gate05 full transcript: first repair consumed, angle wrapper invalid calculator label, no D02 second read or artifact; shown prefix chars=${shown.length}")
        return
    }
    for(chunk in 1..wrapper.length){
        val (g,shown)=gate(wrapper,chunk)
        check(shown.isEmpty()&&g.finish() is ModelToolProtocol.Reply.Invalid&&g.rejectedDocumentFrame(selected))
    }
    check(!gate(wrapper).first.rejectedDocumentFrame(listOf("d1")))
    println("PASS exact recorded angle wrapper held across every SSE chunk split, INVALID, only selected-doc retry eligible")
    val foreign=listOf(
        wrapper.replace("d2","d9"),wrapper.replace("document_read","weather"),
        wrapper.replace("\"end\":7","\"end\":0"),wrapper.replace("\"end\":7","\"end\":7,\"path\":\"file\""),
        wrapper.replace("\"tool\":\"document_read\"","\"tool\":\"calculator\""),
        "<$marker>\n{\"tool\":\"calculator\",\"expressions\":[\"2+2\"]}",
        "<$marker>\n{\"source\":\"d2\",\"start\":1,\"end\":7}",
        wrapper+"\n"+read("d1"),wrapper+"</｜DSML｜>",wrapper.replace("<$marker>","<<$marker>>"),
        wrapper.replace("<$marker>","<$marker >"),wrapper.replace("<$marker>","<$marker>>"),wrapper.replace("<$marker>","<$marker"),
        "Пример: "+wrapper,wrapper.replace("<$marker>","<$marker/>")
    )
    for(bad in foreign){
        val (g,shown)=gate(bad,1);check(g.finish() !is ModelToolProtocol.Reply.Call&&!g.rejectedDocumentFrame(selected))
        check(marker !in shown)
    }
    for(text in listOf("<html>body</html>","< 7","<[[ordinary brackets]]>","  <tag> content","<","Обычный текст <x> и результат.")){
        val (g,shown)=gate(text,1);val reply=g.finish() as ModelToolProtocol.Reply.Answer
        check(reply.text==text&&text.startsWith(shown)&&!g.rejectedDocumentFrame(selected))
    }
    val normal=gate(read("d2"))
    check(normal.second.isEmpty()&&normal.first.finish()==ModelToolProtocol.Reply.Call(ModelToolProtocol.Tool.DocumentRead("d2",1,100)))
    println("PASS arbitrary ordinary prose/HTML streaming preserved, malformed wrong wrapper/foreign/calc/mixed bodies do not retry/execute, standard valid frame still strict")
    val isolated=trial(dir,listOf(wrapper,read("d2"),read("d1"),artifact(dir)),malformed)
    check(isolated.calls==4&&isolated.retries==listOf(2)&&isolated.actions==listOf("read:format-rules.docx","read:source.txt")&&isolated.saved==1&&isolated.final.failure==null)
    println("PASS isolated actual wrapper with unused retry: one same-High doc-only repair, both genuine reads and actual DOCX")
    if(mode=="--one-shot"){
        val x=trial(dir,observed,malformed)
        check(x.calls==5&&x.retries==listOf(2)&&x.actions==listOf("inspect:source.txt","read:source.txt","inspect:format-rules.docx")&&x.saved==0&&x.final.failure!=null)
        check(x.final.failure?.contains("калькулятор")==false)
        println("PASS exact full Gate05 sequence under one-shot policy honestly terminates second malformed frame, correct document diagnostic, no unintended second retry")
        return
    }
    val complete=trial(dir,observed+listOf(read("d2",1,7),artifact(dir)),malformed)
    check(complete.calls==7&&complete.retries==listOf(2,6)&&complete.actions==listOf("inspect:source.txt","read:source.txt","inspect:format-rules.docx","read:format-rules.docx")&&complete.saved==1&&complete.final.committed&&complete.final.failure==null)
    println("PASS exact FULL Gate05 D02 sequence: progress after first repair unlocks one second, same High, actual d2 read and committed real DOCX")
    val noProgress=trial(dir,listOf(multi,inspect("d1"),wrapper),malformed)
    check(noProgress.calls==3&&noProgress.retries==listOf(2)&&noProgress.actions==listOf("inspect:source.txt")&&noProgress.saved==0&&noProgress.final.failure!=null)
    val noMatch=trial(dir,listOf(multi,search("d1","missing_fixture_value_990"),wrapper),malformed)
    check(noMatch.calls==3&&noMatch.retries==listOf(2)&&noMatch.actions==listOf("search:source.txt")&&noMatch.saved==0&&noMatch.final.failure!=null)
    val repeat=trial(dir,listOf(read("d1",1,1),multi,read("d1",1,100),wrapper),malformed)
    check(repeat.calls==4&&repeat.retries==listOf(3)&&repeat.actions==listOf("read:source.txt","read:source.txt")&&repeat.saved==0&&repeat.final.failure!=null)
    val consecutive=trial(dir,listOf(multi,wrapper),malformed)
    check(consecutive.calls==2&&consecutive.retries==listOf(2)&&consecutive.actions.isEmpty()&&consecutive.saved==0&&consecutive.final.failure!=null)
    println("PASS inspect-only, empty search, repeated same logical content via new range, consecutive malformed frames cannot unlock second retry")
    val third=trial(dir,listOf(multi,read("d1"),wrapper,read("d2"),multi),malformed)
    check(third.calls==5&&third.retries==listOf(2,4)&&third.actions==listOf("read:source.txt","read:format-rules.docx")&&third.saved==0&&third.final.failure!=null)
    val alias=trial(dir,listOf(multi,read("d1"),wrapper,read("d3")),malformed)
    check(alias.calls==4&&alias.retries==listOf(2,4)&&alias.actions==listOf("read:source.txt")&&alias.saved==0&&alias.final.failure!=null)
    val calc=trial(dir,listOf(multi,read("d1"),wrapper,ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.Calculator(listOf("2+2")))),malformed)
    check(calc.calls==4&&calc.retries==listOf(2,4)&&calc.actions==listOf("read:source.txt")&&calc.saved==0&&calc.final.failure!=null)
    println("PASS hard max2 total, corrected unauthorized alias/other tool denied before execution")
}
