package dev.lumen.chat

import org.json.JSONObject
import java.io.File
import java.time.ZoneId

private const val REPAIR="Previous document tool frame rejected"
private val marker=ModelToolProtocol.MARKER
private fun inspect(a:String)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentInspect(a))
private fun read(a:String,end:Int,start:Int=1)=ModelToolProtocol.fallbackText(ModelToolProtocol.Tool.DocumentRead(a,start,end))
private val defaultExample=read("d1",1)
private fun count(s:String,n:String)=Regex(Regex.escape(n)).findAll(s).count()
private data class ReadExampleTrial(val calls:Int,val actions:List<String>,val retries:List<Int>,val systems:List<String>,val final:GenerationSnapshot)
private fun trial(fixture:File,cfg:JSONObject,prompt:String,replies:List<String>,bad:List<String> = emptyList()):ReadExampleTrial {
    SmokeHost().use{h->
        val files=cfg.getJSONArray("attachments").let{a->(0 until a.length()).map{i->
            val row=a.getJSONObject(i);val n=row.getString("file")
            val mime=when(n.substringAfterLast('.')){"docx"->"application/vnd.openxmlformats-officedocument.wordprocessingml.document";"csv"->"text/csv";else->"text/plain"}
            h.imported(File(fixture,n),mime)
        }}
        val config=ApiConfig("https://fixture.invalid/v1","synthetic-read-example-key")
        val settings=ChatSettings(baseUrl=config.baseUrl,model="fixture-test",memoryEnabled=false,contextTokens=32768,temperature=null)
        val thread=ChatThread(title="fixture all-source audit",draft=prompt,draftAttachments=files)
        val req=GenerationRequest(thread,listOf(ChatMessage("user",prompt,attachments=files)),thread.title,true,settings,config,
            "high",false,"",modelDirectedTools=true,supportsNativeTools=false)
        val ledger=GenerationLedger();val job=checkNotNull(ledger.begin(req));check(ledger.claim(job.id)===job)
        var calls=0;val actions=mutableListOf<String>();val retry=mutableListOf<Int>();val systems=mutableListOf<String>()
        val doc=h.documentBackend
        GenerationRunner.run(ledger,job,GenerationBackend(save={},committed={},readImage={error("no image")},
            stream={_,_,_,_->error("Unexpected transport adapter")},elapsedMillis=System::currentTimeMillis,
            localZone={ZoneId.of("Asia/Yekaterinburg")},
            streamInfo={_,msgs,effort,_,info,emit->
                check(effort=="high")
                val system=msgs.filter{it.role=="system"}.joinToString("\n"){it.text};systems+=system
                if(REPAIR in system){
                    retry+=calls+1
                    check(msgs.none{m->bad.any{it in m.text}||config.apiKey in m.text})
                    check("calculator:" !in system)
                }
                check(calls<replies.size){"Unexpected request #${calls+1}"}
                info(ApiResponseInfo(sentReasoning="high"));replies[calls++].chunked(7).forEach(emit);null
            },calculatorAvailable={true},modelCalculate={_,_->actions+="unexpected_calculator";error("Calculator must not execute")},
            documentAccess=DocumentToolProtocol.Backend({a->actions+="inspect:${a.name}";doc.describe(a)},
                {a,b,c->actions+="read:${a.name}:${b}-${c}";doc.read(a,b,c)},{a,b,c->actions+="search:${a.name}";doc.search(a,b,c)})))
        return ReadExampleTrial(calls,actions.toList(),retry.toList(),systems.toList(),checkNotNull(ledger.snapshot(thread.id)))
    }
}
fun main(args:Array<String>){
    val root=File(args[0]);val result=File(root,"results/candidate/D01-solo")
    val cfg=JSONObject(File(result,"config.json").readText());val user=cfg.getString("prompt")
    val fixture=File(root,"fixtures/D01")
    val captured=File(result,"visible-frames.jsonl").readLines().map{JSONObject(it).getString("ordinary_visible_content")}
    check(captured.size==3&&DocumentTurnScope.asksAllSelectedContent(user))
    check(cfg.getJSONArray("attachments").getJSONObject(0).getString("file")=="summary.docx")
    val bad=listOf(captured.first(),captured.last())
    // This is the actual failed 3.5 sequence. We deliberately do not allow
    // a second repair for the inspect-only receipt, even with improved prompt.
    val actual=trial(fixture,cfg,user,captured,bad)
    check(actual.calls==3&&actual.retries==listOf(2)&&actual.actions==listOf("inspect:summary.docx")&&actual.final.failure!=null)
    check(count(actual.systems[0],defaultExample)==1&&count(actual.systems[1],defaultExample)==1)
    if(args.getOrNull(1)=="--baseline"){
        check(count(actual.systems[2],defaultExample)==1&&read("d1",9) !in actual.systems[2])
        println("BASELINE exact recorded sequence: stale sample d1 1..1 after verified extent9, one correction, metadata only, fails at 3 requests.")
        return
    }
    check(count(actual.systems[2],read("d1",9))==1&&defaultExample !in actual.systems[2]&&REPAIR !in actual.systems[2])
    println("PASS 1: actual failed D01 sequence still fails safely after 3 calls, no second repair; next normal request now contains exact canonical inspected example once.")

    // A model that follows the ordinary third-round prompt makes a real
    // canonical read; this is a fixture of the desired call, not a live claim.
    val valid=trial(fixture,cfg,user,captured.take(2)+listOf(read("d1",9),read("d2",1),read("d3",7),read("d4",1),
        "Четыре подтверждённых файла сопоставлены."),bad)
    check(valid.calls==7&&valid.retries==listOf(2)&&valid.actions==listOf("inspect:summary.docx","read:summary.docx:1-9",
        "read:chain.txt:1-1","read:protocol.docx:1-7","read:measurements.csv:1-1")&&valid.final.failure==null&&valid.final.committed)
    check(count(valid.systems[2],read("d1",9))==1&&valid.systems.drop(3).none{read("d1",9) in it})
    val other=trial(fixture,cfg,user,listOf(inspect("d3"),read("d3",7),read("d1",9),read("d2",1),read("d4",1),"Четыре источника подтверждены."))
    check(other.calls==6&&other.retries.isEmpty()&&other.actions.first()=="inspect:protocol.docx"&&other.final.failure==null)
    check(count(other.systems[1],read("d3",7))==1&&other.systems.drop(2).none{read("d3",7) in it})
    val single=trial(fixture,cfg,"Найди в приложенном документе точное значение. Интернет не нужен.",captured,bad)
    check(single.calls==3&&single.retries==listOf(2)&&single.actions==listOf("inspect:summary.docx")&&single.final.failure!=null)
    check(count(single.systems[2],defaultExample)==1)
    val metadata=trial(fixture,cfg,"Сколько страниц в приложенном файле? Интернет не нужен.",listOf(inspect("d1"),"Получены только сведения о типе и количестве логических единиц."))
    check(metadata.actions==listOf("inspect:summary.docx"))
    check(metadata.systems.size==2&&count(metadata.systems[1],defaultExample)==1)
    // Native/disabled/sample-invalid paths cannot be widened by the example.
    val example=ModelToolProtocol.Tool.DocumentRead("d3",1,7)
    for(native in listOf(false,true))for(document in listOf(false,true)){
        val original=ModelToolProtocol.instruction(false,false,false,false,native=native,document=document)
        val scoped=ModelToolProtocol.instruction(false,false,false,false,native=native,document=document,documentReadExample=example)
        if(native||!document)check(original==scoped)else check(count(scoped,read("d3",7))==1&&defaultExample !in scoped)
    }
    for(invalid in listOf(ModelToolProtocol.Tool.DocumentRead("outside",1,7),ModelToolProtocol.Tool.DocumentRead("d3",2,7),
        ModelToolProtocol.Tool.DocumentRead("d3",1,65))){
        val a=ModelToolProtocol.instruction(false,false,false,false,document=true)
        val b=ModelToolProtocol.instruction(false,false,false,false,document=true,documentReadExample=invalid)
        check(a==b)
    }
    println("PASS 2: correct ordinary next read, all four verified actual originals, one repair only; generic different alias/range works once; single lookup, metadata, native, disabled and invalid example keep previous wire.")
}
